package io.github.deadly447.h9ops.is;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Against a fake tile server on localhost. */
public class TileCacheTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private ServerSocket server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> agents = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private final AtomicInteger busy = new AtomicInteger(), mostAtOnce = new AtomicInteger();
    private TileCache.Source src;

    static byte[] png(int n) {
        byte[] b = new byte[n];
        b[0] = (byte) 0x89; b[1] = 'P'; b[2] = 'N'; b[3] = 'G';
        for (int i = 4; i < n; i++) b[i] = (byte) i;
        return b;
    }

    @Before public void setUp() throws Exception {
        TileCache.BACKOFF_MS = 30_000;
        // a tiny HTTP server (the JDK's com.sun.net.httpserver isn't on Android's test classpath)
        server = new ServerSocket(0);
        Thread acceptor = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    Socket sock = server.accept();
                    new Thread(() -> serve(sock)).start();
                } catch (Exception e) {
                    return;
                }
            }
        });
        acceptor.setDaemon(true);
        acceptor.start();
        src = new TileCache.Source("test", "http://127.0.0.1:" + server.getLocalPort() + "/{z}/{x}/{y}.png", "test", 19);
    }

    private void serve(Socket sock) {
        try (Socket s = sock) {
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
            String path = in.readLine().split(" ")[1];
            String agent = null, h;
            while ((h = in.readLine()) != null && !h.isEmpty())
                if (h.toLowerCase(java.util.Locale.US).startsWith("user-agent:")) agent = h.substring(11).trim();
            int now = busy.incrementAndGet();
            mostAtOnce.accumulateAndGet(now, Math::max);
            requests.add(path);
            agents.add(agent);
            Thread.sleep(30);
            busy.decrementAndGet();                        // before the reply: once it's in, the app may start the next
            byte[] body = path.contains("/html/") ? "<html>blocked</html>".getBytes(StandardCharsets.US_ASCII) : png(1000);
            OutputStream o = s.getOutputStream();
            if (status == 200) {
                o.write(("HTTP/1.1 200 OK\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                o.write(body);
            } else {
                o.write(("HTTP/1.1 " + status + " X\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
            }
            o.flush();
        } catch (Exception ignored) { }
    }

    @After public void tearDown() throws Exception { server.close(); }

    @Test public void downloadsOnceThenFromTheCache() throws Exception {
        TileCache c = new TileCache(tmp.getRoot(), 10_000_000, "H9OPSIS/1.3.0 (+https://github.com/Deadly447/H9-OPS)");
        byte[] a = c.get(src, 12, 800, 1500);
        assertArrayEquals(png(1000), a);
        assertArrayEquals(a, c.get(src, 12, 800, 1500));
        assertEquals(List.of("/12/800/1500.png"), requests);
        assertEquals("H9OPSIS/1.3.0 (+https://github.com/Deadly447/H9-OPS)", agents.get(0));
        assertEquals(1000, c.size());
    }

    @Test public void staleTilesStillShowWhenOffline() throws Exception {
        TileCache c = new TileCache(tmp.getRoot(), 10_000_000, "t");
        c.get(src, 5, 1, 1);
        File f = new File(tmp.getRoot(), "test/5/1/1");
        assertTrue(f.setLastModified(System.currentTimeMillis() - TileCache.FRESH_MS - 1000));
        status = 500;                                      // server failing: the old copy is used
        assertArrayEquals(png(1000), c.get(src, 5, 1, 1));
        c.online = false;
        assertArrayEquals(png(1000), c.get(src, 5, 1, 1));
        assertNull(c.get(src, 5, 2, 2));                   // never seen, no network: none
    }

    @Test public void afterAFailureItWaitsBeforeTryingAgain() throws Exception {
        TileCache c = new TileCache(tmp.getRoot(), 10_000_000, "t");
        status = 503;
        assertNull(c.get(src, 6, 1, 1));
        int n = requests.size();
        assertNull(c.get(src, 6, 1, 2));                   // backing off: no request
        assertEquals(n, requests.size());
        TileCache.BACKOFF_MS = 0;
        status = 200;
        assertNull(c.get(src, 6, 1, 3));                   // still inside the earlier back-off window
    }

    @Test public void missingTilesAndNonPicturesAreNotKept() throws Exception {
        TileCache c = new TileCache(tmp.getRoot(), 10_000_000, "t");
        status = 404;
        assertNull(c.get(src, 7, 1, 1));
        status = 200;
        TileCache.Source html = new TileCache.Source("h", src.template.replace("/{z}", "/html/{z}"), "", 19);
        assertNull(c.get(html, 7, 1, 1));
        assertEquals(0, c.size());
        assertNull(c.get(src, 3, 8, 0));                   // outside the world at zoom 3
        assertNull(c.get(src, 20, 0, 0));                  // past the source's max zoom
    }

    @Test public void atMostTwoDownloadsAtOnce() throws Exception {
        TileCache c = new TileCache(tmp.getRoot(), 10_000_000, "t");
        Thread[] t = new Thread[10];
        for (int i = 0; i < t.length; i++) {
            final int k = i;
            t[i] = new Thread(() -> c.get(src, 10, k, k));
            t[i].start();
        }
        for (Thread th : t) th.join();
        assertEquals(10, requests.size());
        assertTrue("at most 2 at once, was " + mostAtOnce.get(), mostAtOnce.get() <= 2);
    }

    @Test public void keepsUnderItsLimitDroppingTheOldestFirst() throws Exception {
        TileCache c = new TileCache(tmp.getRoot(), 5_500, "t");
        for (int i = 0; i < 5; i++) {
            c.get(src, 8, i, 0);
            assertTrue(new File(tmp.getRoot(), "test/8/" + i + "/0").setLastModified(1_000_000L * (i + 1)));
        }
        c.get(src, 8, 9, 0);                               // 6000 bytes > 5500: trim to 4950
        assertTrue(c.size() <= 4950);
        assertTrue(!new File(tmp.getRoot(), "test/8/0/0").exists());   // oldest gone
        assertTrue(new File(tmp.getRoot(), "test/8/9/0").exists());    // newest kept
        c.clear();
        assertEquals(0, c.size());
        assertEquals(0, Files.walk(tmp.getRoot().toPath()).filter(Files::isRegularFile).count());
    }

    @Test public void pictureCheck() {
        assertTrue(TileCache.isPicture(png(20)));
        assertEquals("image/png", TileCache.mime(png(20)));
        byte[] jpg = new byte[20]; jpg[0] = (byte) 0xFF; jpg[1] = (byte) 0xD8;
        assertTrue(TileCache.isPicture(jpg));
        assertEquals("image/jpeg", TileCache.mime(jpg));
    }
}
