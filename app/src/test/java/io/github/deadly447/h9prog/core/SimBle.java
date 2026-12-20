package io.github.deadly447.h9prog.core;

import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * A TD-H9 on P2.5 over Bluetooth LE, as the firmware analysis says it behaves:
 * <ul>
 * <li>each GATT write reaches the clone handler as one unit (stock 0x05CF18 is called with
 *     the write's bytes and length): the magic must be exactly 7 bytes, 'R' exactly 4, 'W'
 *     exactly 37, '02', '06' and 'E' 1 byte; anything else is ignored;</li>
 * <li>'W' is acknowledged whether or not the write took (stock never looks at the result);</li>
 * <li>'E' is answered with an ACK;</li>
 * <li>replies are notified after a delay, maybe split into pieces, maybe late or lost.</li>
 * </ul>
 * The app side is like BleLink: writes split at MTU - 3, notifications into an InputBuffer.
 */
class SimBle implements Link {
    final byte[] mem = new byte[0x4000];
    final byte[] ident;
    byte[] p2Window;
    final Random rnd;
    int mtu = 247;
    // faults, as probabilities per event
    double loseWrite, loseReply, lateReply, splitReply, failFlash, strayKiss;
    int minDelayMs = 0, maxDelayMs = 4, lateMs = 150;   // a late packet: 2.5-5 timeouts
    int sectorErases;
    int commands, ignored, flashFailures, lostWrites, lostReplies, lateReplies, eAcks;
    boolean inProgram;
    int dropWindow;                 // answers to the P2 window read to lose
    /** As the real radio (2026-12-20): after 'E' it is busy for a while and answers late. */
    int busyAfterEMs;
    private long busyUntil;

    private final InputBuffer in = new InputBuffer();
    private final ScheduledThreadPoolExecutor air = new ScheduledThreadPoolExecutor(1);
    private long lastDue;

    SimBle(byte[] image, long seed) {
        ident = Arrays.copyOf(image, 8);
        Arrays.fill(mem, (byte) 0xFF);
        System.arraycopy(image, 8, mem, 0, Image.MEMSIZE);
        rnd = new Random(seed);
    }

    // ---- app side (BleLink) ----
    @Override public void write(byte[] d) {
        int chunk = Math.max(20, mtu - 3);
        for (int off = 0; off < d.length; off += chunk)
            onWrite(Arrays.copyOfRange(d, off, Math.min(d.length, off + chunk)));
    }

    @Override public byte[] read(int n, int timeoutMs) throws java.io.IOException { return in.read(n, timeoutMs); }

    @Override public void clearInput() { in.clear(); }

    @Override public String kind() { return "Bluetooth"; }

    @Override public void close() { air.shutdownNow(); }

    // ---- radio side ----
    private synchronized void onWrite(byte[] w) {
        if (rnd.nextDouble() < loseWrite) { lostWrites++; return; }
        commands++;
        int c = w[0] & 0xFF, n = w.length;
        if (n == 7 && Arrays.equals(w, Clone.MAGIC)) { inProgram = true; reply(new byte[]{6}); }
        else if (n == 1 && c == 0x02 && inProgram) reply(ident);
        else if (n == 1 && c == 0x06 && inProgram) reply(new byte[]{6});
        else if (n == 1 && c == 'E') {
            inProgram = false; eAcks++; reply(new byte[]{6});
            busyUntil = System.nanoTime() / 1_000_000 + busyAfterEMs;
        }
        else if (n == 4 && c == 'R' && (w[3] & 0xFF) == 0x20 && inProgram) {
            int a = ((w[1] & 0xFF) << 8) | (w[2] & 0xFF);
            if (a == 0x3F00 && dropWindow > 0) { dropWindow--; return; }
            byte[] data = a == 0x3F00 ? p2Window : Arrays.copyOfRange(mem, a, a + 0x20);
            if (data == null) return;
            byte[] r = new byte[37];
            r[0] = 'W'; r[1] = w[1]; r[2] = w[2]; r[3] = 0x20;
            System.arraycopy(data, 0, r, 4, 32);
            int sum = 0;
            for (byte x : data) sum += x & 0xFF;
            r[36] = (byte) sum;
            reply(r);
        } else if (n == 37 && c == 'W' && (w[3] & 0xFF) == 0x20 && inProgram) {
            int a = ((w[1] & 0xFF) << 8) | (w[2] & 0xFF);
            if (rnd.nextDouble() < failFlash) flashFailures++;     // the flash write didn't take...
            else {
                boolean blank = true;                               // stock 0x05012A: erase the 4 KB
                for (int k = 0; k < 32; k++) if (mem[a + k] != (byte) 0xFF) blank = false;  // sector
                if (!blank) sectorErases++;                         // unless the target is blank
                System.arraycopy(w, 4, mem, a, 32);
            }
            reply(new byte[]{6});                                   // ...and stock ACKs anyway
        } else ignored++;
        if (rnd.nextDouble() < strayKiss) { /* KISS traffic is on another characteristic: never here */ }
    }

    private void reply(byte[] r) {
        if (rnd.nextDouble() < loseReply) { lostReplies++; return; }
        long delay = minDelayMs + rnd.nextInt(Math.max(1, maxDelayMs - minDelayMs + 1));
        long now = System.nanoTime() / 1_000_000;
        if (now < busyUntil) delay += busyUntil - now;   // still busy after 'E': answers late
        if (rnd.nextDouble() < lateReply) { lateReplies++; delay = lateMs + rnd.nextInt(lateMs); }
        // notifications on one connection arrive in order
        long due = Math.max(System.nanoTime() / 1_000_000 + delay, lastDue);
        lastDue = due;
        long wait = due - System.nanoTime() / 1_000_000;
        if (rnd.nextDouble() < splitReply && r.length > 1) {
            int cut = 1 + rnd.nextInt(r.length - 1);
            byte[] a = Arrays.copyOf(r, cut), b = Arrays.copyOfRange(r, cut, r.length);
            air.schedule(() -> in.add(a, 0, a.length), wait, TimeUnit.MILLISECONDS);
            air.schedule(() -> in.add(b, 0, b.length), wait + 1, TimeUnit.MILLISECONDS);
            lastDue = due + 1;
        } else {
            air.schedule(() -> in.add(r, 0, r.length), wait, TimeUnit.MILLISECONDS);
        }
    }

    String stats() {
        return String.format("commands %d, ignored %d, lost writes %d, lost replies %d, late %d, "
                + "flash failures %d, E acks %d", commands, ignored, lostWrites, lostReplies, lateReplies,
                flashFailures, eAcks);
    }
}
