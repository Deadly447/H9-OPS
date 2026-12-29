package io.github.deadly447.h9ops.is;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Against a fake APRS-IS server on localhost. */
public class AprsIsClientTest {
    private ServerSocket server;
    private final LinkedBlockingQueue<String> fromClient = new LinkedBlockingQueue<>();
    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final List<String> states = new CopyOnWriteArrayList<>();
    private volatile OutputStream toClient;
    private volatile boolean verify = true;
    private volatile int sessions;
    private AprsIsClient client;

    @Before public void setUp() throws Exception {
        AprsIsClient.FIRST_RETRY_MS = 200;
        AprsIsClient.SILENT_MS = 90_000;
        server = new ServerSocket(0);
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket s = server.accept()) {
                    sessions++;
                    BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
                    toClient = s.getOutputStream();
                    send("# aprsc 2.1.19 fake");
                    String login = in.readLine();
                    fromClient.add(login);
                    String call = login.split(" ")[1];
                    send("# logresp " + call + (verify && !login.contains("pass -1") ? " verified" : " unverified") + ", server T2FAKE");
                    String l;
                    while ((l = in.readLine()) != null) fromClient.add(l);
                } catch (Exception ignored) { }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    @After public void tearDown() throws Exception {
        if (client != null) client.stop();
        server.close();
    }

    private void send(String line) throws Exception {
        toClient.write((line + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
        toClient.flush();
    }

    private AprsIsClient connect(int passcode) {
        AprsIsClient.Listener l = new AprsIsClient.Listener() {
            @Override public void onLine(String line) { lines.add(line); }
            @Override public void onState(AprsIsClient.State s, String text) { states.add(s + ": " + text); }
        };
        client = new AprsIsClient(new AprsIsClient.Config("127.0.0.1", server.getLocalPort(), "n0call-7",
                passcode, "r/37.87/-109.34/50", "1.3.0"), l);
        client.start();
        return client;
    }

    private static void waitFor(java.util.function.BooleanSupplier ok) throws Exception {
        long end = System.currentTimeMillis() + 12_000;     // the client looks for silence every 5 s
        while (!ok.getAsBoolean()) {
            if (System.currentTimeMillis() > end) throw new AssertionError("timed out");
            Thread.sleep(10);
        }
    }

    @Test public void logsInReceivesAndSends() throws Exception {
        AprsIsClient c = connect(Passcode.of("N0CALL"));
        assertEquals("user N0CALL-7 pass 13023 vers H9OPSIS 1.3.0 filter r/37.87/-109.34/50",
                fromClient.poll(5, TimeUnit.SECONDS));
        waitFor(c::verified);
        assertEquals("T2FAKE", c.server());
        send("# 18 Dec 2026 16:00:00 GMT T2FAKE");                 // keepalive: not a packet
        send("N0CALL-9>APRS,WIDE2-1,qAR,ABAJO:>hi");
        waitFor(() -> lines.size() == 1);
        assertEquals("N0CALL-9>APRS,WIDE2-1,qAR,ABAJO:>hi", lines.get(0));
        assertTrue(c.send("N0CALL-7>APZ123,TCPIP*:>from the app"));
        assertEquals("N0CALL-7>APZ123,TCPIP*:>from the app", fromClient.poll(5, TimeUnit.SECONDS));
        assertTrue(c.setFilter("r/37.00/-109.00/100"));
        assertEquals("#filter r/37.00/-109.00/100", fromClient.poll(5, TimeUnit.SECONDS));
        assertFalse(c.send("bad\r\nline"));
        assertFalse(c.send("#filter m/1"));
    }

    @Test public void receiveOnlyNeverSends() throws Exception {
        AprsIsClient c = connect(AprsIsClient.RECEIVE_ONLY);
        assertTrue(fromClient.poll(5, TimeUnit.SECONDS).contains(" pass -1 "));
        waitFor(() -> c.state() == AprsIsClient.State.CONNECTED);
        assertFalse(c.verified());
        assertFalse(c.send("N0CALL-7>APZ123,TCPIP*:>no"));
        assertTrue(states.stream().anyMatch(s -> s.contains("receive only")));
    }

    @Test public void unverifiedPasscodeCannotSend() throws Exception {
        verify = false;
        AprsIsClient c = connect(12345);
        waitFor(() -> c.state() == AprsIsClient.State.CONNECTED);
        assertFalse(c.verified());
        assertFalse(c.send("N0CALL-7>APZ123,TCPIP*:>no"));
    }

    @Test public void reconnectsWhenTheServerDrops() throws Exception {
        AprsIsClient c = connect(Passcode.of("N0CALL"));
        waitFor(c::verified);
        toClient.close();                                          // server hangs up
        waitFor(() -> sessions >= 2 && c.verified());
        assertTrue(states.stream().anyMatch(s -> s.startsWith("WAITING") && s.contains("connection lost")));
    }

    @Test public void silentServerIsDropped() throws Exception {
        AprsIsClient.SILENT_MS = 300;
        AprsIsClient c = connect(Passcode.of("N0CALL"));
        waitFor(c::verified);
        waitFor(() -> states.stream().anyMatch(s -> s.contains("server silent")));
    }

    @Test public void freshPacketsGoOutInOrderAndSaySo() throws Exception {
        AprsIsClient c = connect(Passcode.of("N0CALL"));
        fromClient.poll(5, TimeUnit.SECONDS);
        waitFor(c::verified);
        List<Boolean> done = new CopyOnWriteArrayList<>();
        for (int i = 0; i < 500; i++) assertTrue(c.sendFresh("T3ST>APRS,qAO,N0CALL-7:>" + i + "\u00ff\u0000", done::add));
        for (int i = 0; i < 500; i++)
            assertEquals("T3ST>APRS,qAO,N0CALL-7:>" + i + "\u00ff\u0000", fromClient.poll(5, TimeUnit.SECONDS));
        waitFor(() -> done.size() == 500);
        assertFalse(done.contains(false));
        assertFalse(c.sendFresh("two\r\nlines", done::add));
    }

    /** Stuck for too long: dropped, never sent late. */
    @Test public void stalePacketsAreDropped() throws Exception {
        long was = AprsIsClient.FRESH_MS;
        AprsIsClient.FRESH_MS = 100;
        try {
            AprsIsClient c = connect(Passcode.of("N0CALL"));
            fromClient.poll(5, TimeUnit.SECONDS);
            waitFor(c::verified);
            List<Boolean> done = new CopyOnWriteArrayList<>();
            // the first one's callback holds up the send thread, like a dead connection would
            assertTrue(c.sendFresh("T3ST>APRS,qAO,N0CALL-7:>first", ok -> {
                done.add(ok);
                try { Thread.sleep(400); } catch (InterruptedException ignored) { }
            }));
            assertTrue(c.sendFresh("T3ST>APRS,qAO,N0CALL-7:>late", done::add));
            waitFor(() -> done.size() == 2);
            assertEquals(java.util.Arrays.asList(true, false), done);
            assertEquals("T3ST>APRS,qAO,N0CALL-7:>first", fromClient.poll(1, TimeUnit.SECONDS));
            assertEquals(null, fromClient.poll(300, TimeUnit.MILLISECONDS));
        } finally {
            AprsIsClient.FRESH_MS = was;
        }
    }

    @Test public void aPacketNeverCrossesToTheNextConnection() throws Exception {
        AprsIsClient c = connect(Passcode.of("N0CALL"));
        fromClient.poll(5, TimeUnit.SECONDS);
        waitFor(c::verified);
        List<Boolean> done = new CopyOnWriteArrayList<>();
        java.util.concurrent.CountDownLatch queued = new java.util.concurrent.CountDownLatch(1);
        assertTrue(c.sendFresh("T3ST>APRS,qAO,N0CALL-7:>first", ok -> {
            done.add(ok);
            try {
                queued.await(5, TimeUnit.SECONDS);
                toClient.close();                                  // server hangs up; wait for the new session
                waitFor(() -> sessions >= 2 && c.verified());
            } catch (Exception ignored) { }
        }));
        assertTrue(c.sendFresh("T3ST>APRS,qAO,N0CALL-7:>old", done::add));
        queued.countDown();
        waitFor(() -> done.size() == 2);
        assertEquals(java.util.Arrays.asList(true, false), done);
        String l;
        while ((l = fromClient.poll(300, TimeUnit.MILLISECONDS)) != null) assertFalse(l.endsWith(">old"));
    }

    @Test public void hugeLineFromTheServerIsSkipped() throws Exception {
        AprsIsClient c = connect(Passcode.of("N0CALL"));
        waitFor(c::verified);
        send("T3ST>APRS:>" + "x".repeat(30_000));
        send("T3ST>APRS,qAR,ABAJO:>ok");
        waitFor(() -> lines.size() == 1);
        assertEquals("T3ST>APRS,qAR,ABAJO:>ok", lines.get(0));
        assertTrue(c.verified());
    }

    @Test public void rangeFilter() {
        assertEquals("r/37.87/-109.34/50", AprsIsClient.rangeFilter(37.8712, -109.3421, 50));
    }

    @Test public void wholeFilter() {
        assertEquals("r/37.87/-109.34/100 m/100 b/N0CALL* t/w",
                AprsIsClient.filter(37.8712, -109.3421, true, 100, "  b/N0CALL*   t/w "));
        assertEquals("m/50", AprsIsClient.filter(0, 0, false, 50, ""));
    }

    @Test public void filterCheck() {
        assertEquals(null, AprsIsClient.checkFilter("b/N0CALL* p/K7/W7 t/poimqstunw -t/n a/38/-110/37/-109 g/BLN*"));
        assertEquals(null, AprsIsClient.checkFilter(""));
        assertTrue(AprsIsClient.checkFilter("buddies N0CALL").contains("buddies"));
        assertTrue(AprsIsClient.checkFilter("z/1").contains("z/1"));
        assertTrue(AprsIsClient.checkFilter("x".repeat(201)).contains("too long"));
    }
}
