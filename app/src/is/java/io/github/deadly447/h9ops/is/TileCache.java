package io.github.deadly447.h9ops.is;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Online map tiles with a cache on the phone (plain Java).
 *
 * <p>Fetches politely, as OpenStreetMap's tile policy asks: an identifying User-Agent, at
 * most two downloads at once, nothing fetched ahead of what the map shows, and every tile
 * kept (a week before it's checked again). Tiles already looked at keep working without
 * the internet, even past a week. After a failed download it stays cache-only for
 * {@link #BACKOFF_MS} so an offline phone isn't stuck waiting on timeouts. The cache is
 * kept under its size limit by dropping the tiles used longest ago.
 */
public final class TileCache {
    public static final long FRESH_MS = 7L * 24 * 3600 * 1000;
    static long BACKOFF_MS = 30_000;
    static int TIMEOUT_MS = 8_000;
    private static final int MAX_TILE = 2 * 1024 * 1024;

    /** A tile source: "{z}/{x}/{y}" URL template, an id for the cache folder, credit line, max zoom. */
    public static final class Source {
        public final String id, template, attribution;
        public final int maxZoom;

        public Source(String id, String template, String attribution, int maxZoom) {
            this.id = id;
            this.template = template;
            this.attribution = attribution;
            this.maxZoom = maxZoom;
        }

        String url(int z, int x, int y) {
            return template.replace("{z}", Integer.toString(z)).replace("{x}", Integer.toString(x))
                    .replace("{y}", Integer.toString(y));
        }
    }

    public static final Source OSM = new Source("osm", "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
            "© OpenStreetMap contributors", 19);
    public static final Source USGS = new Source("usgs",
            "https://basemap.nationalmap.gov/arcgis/rest/services/USGSTopo/MapServer/tile/{z}/{y}/{x}",
            "USGS The National Map", 16);

    private final File dir;
    private final String userAgent;
    private final Semaphore downloads = new Semaphore(2);
    private final AtomicLong size = new AtomicLong(-1);
    private volatile long maxBytes;
    private volatile long offlineUntil;
    /** Set by the app: false when the phone has no network (then cache only). */
    public volatile boolean online = true;

    public TileCache(File dir, long maxBytes, String userAgent) {
        this.dir = dir;
        this.maxBytes = maxBytes;
        this.userAgent = userAgent;
    }

    public void setMaxBytes(long b) {
        maxBytes = b;
        trim();
    }

    /** The tile, from the cache or downloaded; null if there's none (or no way to get it now). */
    public byte[] get(Source s, int z, int x, int y) {
        if (z < 0 || z > s.maxZoom || x < 0 || y < 0 || x >= (1 << z) || y >= (1 << z)) return null;
        File f = new File(dir, s.id + "/" + z + "/" + x + "/" + y);
        long now = System.currentTimeMillis();
        byte[] cached = read(f);
        if (cached != null && now - f.lastModified() < FRESH_MS) {
            touch(f, now);
            return cached;
        }
        if (!online || now < offlineUntil) return cached;            // stale is better than nothing
        byte[] fresh;
        try {
            downloads.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return cached;
        }
        try {
            fresh = download(s.url(z, x, y));
        } catch (IOException e) {
            offlineUntil = System.currentTimeMillis() + BACKOFF_MS;
            return cached;
        } finally {
            downloads.release();
        }
        if (fresh == null) return cached;                              // the server has no such tile
        write(f, fresh, cached == null ? 0 : cached.length);
        return fresh;
    }

    /** Bytes in the cache now. */
    public long size() {
        long s = size.get();
        if (s < 0) {
            s = 0;
            for (File f : files()) s += f.length();
            size.set(s);
        }
        return s;
    }

    public void clear() {
        for (File f : files()) //noinspection ResultOfMethodCallIgnored
            f.delete();
        size.set(0);
    }

    private byte[] download(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setRequestProperty("User-Agent", userAgent);
        c.setInstanceFollowRedirects(true);
        try {
            int code = c.getResponseCode();
            if (code == 404 || code == 204) return null;
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_TILE) throw new IOException("tile too big");
                }
                byte[] b = out.toByteArray();
                if (!isPicture(b)) throw new IOException("not a picture");
                return b;
            }
        } finally {
            c.disconnect();
        }
    }

    /** PNG, JPEG or WebP. */
    public static boolean isPicture(byte[] b) {
        if (b.length < 12) return false;
        if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return true;
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) return true;
        return b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P';
    }

    public static String mime(byte[] b) {
        if ((b[0] & 0xFF) == 0x89) return "image/png";
        if ((b[0] & 0xFF) == 0xFF) return "image/jpeg";
        return "image/webp";
    }

    private static byte[] read(File f) {
        try {
            return f.isFile() ? Files.readAllBytes(f.toPath()) : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static void touch(File f, long now) {
        // "used" time for trimming; only bumped when it's been a while, to spare the storage
        if (now - f.lastModified() > 3600_000L && now - f.lastModified() < FRESH_MS / 2) //noinspection ResultOfMethodCallIgnored
            f.setLastModified(now);
    }

    private void write(File f, byte[] b, long replaced) {
        File parent = f.getParentFile();
        if (parent == null || (!parent.isDirectory() && !parent.mkdirs())) return;
        File tmp = new File(parent, f.getName() + ".tmp" + Thread.currentThread().getId());
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(b);
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(f)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        if (size.get() >= 0) size.addAndGet(b.length - replaced);
        if (size() > maxBytes) trim();
    }

    /** Drops the tiles used longest ago until the cache is at 90% of its limit. */
    synchronized void trim() {
        if (size() <= maxBytes) return;
        List<File> all = files();
        all.sort((a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        long s = size();
        long target = maxBytes * 9 / 10;
        for (File f : all) {
            if (s <= target) break;
            long len = f.length();
            if (f.delete()) s -= len;
        }
        size.set(s);
    }

    private List<File> files() {
        List<File> out = new ArrayList<>();
        walk(dir, out);
        return out;
    }

    private static void walk(File d, List<File> out) {
        File[] l = d.listFiles();
        if (l == null) return;
        for (File f : l) {
            if (f.isDirectory()) walk(f, out);
            else out.add(f);
        }
    }
}
