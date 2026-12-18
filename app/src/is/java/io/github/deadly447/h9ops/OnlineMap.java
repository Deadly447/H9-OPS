package io.github.deadly447.h9ops;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;

import java.io.File;

import io.github.deadly447.h9ops.is.TileCache;

/**
 * H9 OPS IS: the online map (OpenStreetMap by default) as the main map. The map page never
 * goes online itself: it asks the app for /online/z/x/y and this fetches and caches the tile.
 * The offline map file stays underneath, so wherever there's no online tile it shows through.
 */
final class OnlineMap {
    private static OnlineMap instance;

    static synchronized OnlineMap get(Context c) {
        if (instance == null) instance = new OnlineMap(c.getApplicationContext());
        return instance;
    }

    static final int DEFAULT_CACHE_MB = 200;
    private final Context ctx;
    final SharedPreferences prefs;
    final TileCache cache;

    private OnlineMap(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences("online_map", Context.MODE_PRIVATE);
        // files, not the cache folder: Android may empty that, and these are what keep working offline
        cache = new TileCache(new File(c.getFilesDir(), "online-tiles"), cacheMb() * 1024L * 1024L,
                "H9OPSIS/" + BuildConfig.VERSION_NAME + " (+https://github.com/Deadly447/H9-OPS)");
    }

    boolean on() { return prefs.getBoolean("on", true); }
    void setOn(boolean on) { prefs.edit().putBoolean("on", on).apply(); }
    String sourceId() { return prefs.getString("source", "osm"); }
    String custom() { return prefs.getString("custom", ""); }
    int cacheMb() { return prefs.getInt("cache_mb", DEFAULT_CACHE_MB); }
    boolean dark() { return prefs.getBoolean("dark", true); }

    TileCache.Source source() {
        switch (sourceId()) {
            case "usgs": return TileCache.USGS;
            case "custom":
                String t = custom();
                if (validTemplate(t)) return new TileCache.Source("custom-" + Integer.toHexString(t.hashCode()), t, "", 19);
                return TileCache.OSM;
            default: return TileCache.OSM;
        }
    }

    static boolean validTemplate(String t) {
        return t != null && t.matches("https?://[^\\s]+") && t.contains("{z}") && t.contains("{x}") && t.contains("{y}");
    }

    /** One tile for the map page, or null. Called on the WebView's request threads. */
    byte[] tile(int z, int x, int y) {
        ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        cache.online = cm == null || cm.getActiveNetwork() != null;
        return cache.get(source(), z, x, y);
    }

    /** The map page's "online" settings (JSON). */
    String json() {
        TileCache.Source s = source();
        return "{\"id\":" + q(s.id) + ",\"attr\":" + q(s.attribution) + ",\"max\":" + s.maxZoom
                + ",\"on\":" + on() + ",\"dark\":" + dark() + "}";
    }

    private static String q(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
