package io.github.deadly447.h9ops.is;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * A connection to an APRS-IS server (plain Java, one background thread).
 *
 * <p>Logs in with "user CALL pass N vers H9OPSIS x filter ..." and hands every packet line
 * to the listener. With passcode -1 it logs in receive-only: the server sends packets but
 * ignores anything sent. With the callsign's passcode the server answers "verified" and
 * packets can be sent. The server sends a "#" comment line about every 20 s; if nothing
 * arrives for {@link #SILENT_MS} the connection is dropped and made again. Reconnects back
 * off from 5 s to 2 min.
 */
public final class AprsIsClient {
    public static final String DEFAULT_HOST = "rotate.aprs2.net";
    public static final int DEFAULT_PORT = 14580;
    public static final int RECEIVE_ONLY = -1;
    static long SILENT_MS = 90_000;
    static long CONNECT_TIMEOUT_MS = 15_000;
    static long FIRST_RETRY_MS = 5_000, MAX_RETRY_MS = 120_000;

    public enum State { OFF, CONNECTING, CONNECTED, WAITING }

    public interface Listener {
        /** A packet line from the server (not a # comment). Called on the client's thread. */
        void onLine(String line);

        /** Connection state changes; text says what happened. Called on the client's thread. */
        void onState(State state, String text);
    }

    /** What to log in with. */
    public static final class Config {
        public final String host;
        public final int port;
        public final String call;
        public final int passcode;
        public final String filter;
        public final String version;

        public Config(String host, int port, String call, int passcode, String filter, String version) {
            this.host = host;
            this.port = port;
            this.call = call.trim().toUpperCase(Locale.US);
            this.passcode = passcode;
            this.filter = filter;
            this.version = version;
        }

        String login() {
            return "user " + call + " pass " + passcode + " vers H9OPSIS " + version
                    + (filter == null || filter.isEmpty() ? "" : " filter " + filter);
        }
    }

    private final Config cfg;
    private final Listener listener;
    private volatile boolean running;
    private volatile boolean verified;
    private volatile String server = "";
    private volatile Socket socket;
    private volatile OutputStream out;
    private Thread thread;
    private volatile State state = State.OFF;
    /** Sends happen here, never on the caller's thread: Android stops the app for network use on the main thread. */
    private final java.util.concurrent.ExecutorService writer = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "aprs-is-send");
        t.setDaemon(true);
        return t;
    });

    public AprsIsClient(Config cfg, Listener listener) {
        this.cfg = cfg;
        this.listener = listener;
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        thread = new Thread(this::run, "aprs-is");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        closeSocket();
        Thread t = thread;
        if (t != null) t.interrupt();
        writer.shutdown();
        setState(State.OFF, "off");
    }

    public State state() { return state; }

    /** Logged in with a passcode the server accepted: what we send is passed on. */
    public boolean verified() { return verified && state == State.CONNECTED; }

    /** The server's name (from its login reply), or "". */
    public String server() { return server; }

    /** Sends one packet line. False if not connected and verified, or the line isn't sendable. */
    public boolean send(String line) {
        return sendable(line) && writeLater(line);
    }

    /**
     * Sends a packet the radio just heard, now or never: if the line is stuck behind a dead
     * connection for longer than {@link #FRESH_MS}, or the connection it was meant for is gone, it's
     * dropped, not sent late. done (on the send thread) says whether it went out. False: not queued,
     * done isn't called.
     */
    public boolean sendFresh(String line, java.util.function.Consumer<Boolean> done) {
        if (!sendable(line)) return false;
        final OutputStream to = out;
        final long queued = System.nanoTime();
        if (to == null) return false;
        try {
            writer.execute(() -> done.accept(verified() && out == to
                    && System.nanoTime() - queued <= FRESH_MS * 1_000_000L && write(line)));
            return true;
        } catch (java.util.concurrent.RejectedExecutionException e) {     // stopped
            return false;
        }
    }

    static long FRESH_MS = 10_000;

    private boolean sendable(String line) {
        return verified() && line != null && !line.isEmpty() && !line.startsWith("#")
                && line.indexOf('\r') < 0 && line.indexOf('\n') < 0;
    }

    /** Changes the server-side filter on the open connection (#filter command). */
    public boolean setFilter(String filter) {
        if (state != State.CONNECTED || filter == null) return false;
        return writeLater("#filter " + filter);
    }

    /** Queues a line for the send thread; true if it was queued on an open connection. */
    private boolean writeLater(String line) {
        if (out == null) return false;
        try {
            writer.execute(() -> write(line));
            return true;
        } catch (java.util.concurrent.RejectedExecutionException e) {     // stopped
            return false;
        }
    }

    private boolean write(String line) {
        OutputStream o = out;
        if (o == null) return false;
        try {
            synchronized (this) {
                o.write((line + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
                o.flush();
            }
            return true;
        } catch (IOException e) {
            closeSocket();
            return false;
        }
    }

    private void run() {
        long wait = FIRST_RETRY_MS;
        while (running) {
            loggedInThisSession = false;
            String why = session();
            if (!running) break;
            if (loggedInThisSession) wait = FIRST_RETRY_MS;       // it worked until now: retry soon
            setState(State.WAITING, why + "; trying again in " + Math.max(1, wait / 1000) + " s");
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                break;
            }
            wait = Math.min(wait * 2, MAX_RETRY_MS);
        }
        if (state != State.OFF) setState(State.OFF, "off");
    }

    private volatile boolean loggedInThisSession;

    /** One connection, from connect to drop. Returns why it ended. */
    private String session() {
        verified = false;
        server = "";
        setState(State.CONNECTING, "connecting to " + cfg.host + ":" + cfg.port);
        Socket s = new Socket();
        socket = s;
        try {
            s.connect(new InetSocketAddress(cfg.host, cfg.port), (int) CONNECT_TIMEOUT_MS);
            s.setSoTimeout(5_000);
            s.setKeepAlive(true);
            out = s.getOutputStream();
            LineReader in = new LineReader(s.getInputStream());
            write(cfg.login());
            boolean loggedIn = false;
            long lastRx = System.currentTimeMillis();
            while (running) {
                String line;
                try {
                    line = in.read();
                } catch (SocketTimeoutException e) {
                    if (System.currentTimeMillis() - lastRx > SILENT_MS) return "connection lost (server silent)";
                    continue;
                }
                if (line == null) return "connection lost (server closed it)";
                lastRx = System.currentTimeMillis();
                if (line.isEmpty()) continue;
                if (line.startsWith("#")) {
                    String l = line.toLowerCase(Locale.US);
                    int i = l.indexOf("logresp");
                    if (i >= 0) {
                        loggedIn = true;
                        loggedInThisSession = true;
                        verified = l.contains(" verified") && !l.contains("unverified");
                        int sv = line.indexOf("server ");
                        server = sv >= 0 ? line.substring(sv + 7).trim() : "";
                        setState(State.CONNECTED, (verified ? "connected, sending allowed" : "connected, receive only")
                                + (server.isEmpty() ? "" : " (" + server + ")"));
                    }
                    continue;
                }
                if (!loggedIn) continue;
                if (line.length() > 512) continue;
                listener.onLine(line);
            }
            return "stopped";
        } catch (IOException e) {
            return running ? "connection lost (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ")" : "stopped";
        } finally {
            closeSocket();
        }
    }

    private void closeSocket() {
        verified = false;
        out = null;
        Socket s = socket;
        socket = null;
        if (s != null) try { s.close(); } catch (IOException ignored) { }
    }

    private void setState(State st, String text) {
        state = st;
        listener.onState(st, text);
    }

    /**
     * The whole filter: everything within km of the phone (r/), everything within km of where the
     * server last saw our own position (m/, works once we've beaconed), and the user's own filter
     * (b/ buddies, p/ prefixes, t/ types, g/ groups, a/ areas, o/ objects ...).
     */
    public static String filter(double lat, double lon, boolean haveHere, int km, String extra) {
        StringBuilder b = new StringBuilder();
        if (haveHere) b.append(rangeFilter(lat, lon, km));
        b.append(b.length() > 0 ? " " : "").append("m/").append(km);
        String x = extra == null ? "" : extra.trim().replaceAll("\\s+", " ");
        if (!x.isEmpty()) b.append(' ').append(x);
        return b.toString();
    }

    /**
     * Checks a user filter: space-separated parts like b/N0CALL* p/K7 t/w -t/n a/38/-110/37/-109.
     * Null if it's fine, otherwise what's wrong. (The server ignores parts it doesn't understand,
     * but a typo would silently show nothing, so catch the obvious ones here.)
     */
    public static String checkFilter(String extra) {
        if (extra == null || extra.trim().isEmpty()) return null;
        if (extra.length() > 200) return "too long (200 characters at most)";
        for (String part : extra.trim().split("\\s+")) {
            if (!part.matches("-?[abdefgmopqrstu]/[A-Za-z0-9/*.,+#_-]+"))
                return "\"" + part + "\" isn't a filter part (like b/N0CALL* or t/w)";
        }
        return null;
    }

    /** "r/lat/lon/km": everything within km of a point (the server's range filter). */
    public static String rangeFilter(double lat, double lon, int km) {
        return String.format(Locale.US, "r/%.2f/%.2f/%d", lat, lon, km);
    }
}
