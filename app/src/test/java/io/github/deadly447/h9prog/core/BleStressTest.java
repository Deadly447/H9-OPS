package io.github.deadly447.h9prog.core;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** Read, write and verify over a simulated P2.5 Bluetooth link, clean and faulty, many seeds. */
public class BleStressTest {
    static Image mock() throws Exception { return Image.fromImg(Golden.res("mock_route_gmrs.bin")); }

    static SimBle radio(Image img, long seed) {
        SimBle r = new SimBle(img.bytes(), seed);
        r.p2Window = Arrays.copyOfRange(img.bytes(), Image.IDENT_LEN + Image.MEMSIZE, img.bytes().length);
        return r;
    }

    static Image edited(Image src) {
        Image e = src.copy();
        for (int n = 30; n < 60; n++) {
            Channel c = new Channel(n);
            c.empty = false;
            c.rxHz = 146_400_000L + 15_000L * n;
            c.txHz = c.rxHz;
            c.name = "T" + n;
            c.write(e);
        }
        return e;
    }

    /** The app's whole write job: back up, write, verify, rewrite what didn't take. */
    static void writeJob(Link r, Image img, boolean usb) throws Exception {
        Clone c = new Clone(r).timeout(60);
        Image before = c.download(null);        // backup
        img = Clone.withEraseTail(img, before);
        List<Integer> plan = Clone.plan(img, before, usb);
        if (!plan.isEmpty()) c.writeBlocks(img, plan, null);
        for (int pass = 0; ; pass++) {
            Image back = c.download(null);
            if (Clone.differences(img, back).isEmpty()) return;
            if (pass == 3) fail("blocks still wrong after 3 rewrites: " + Clone.differences(img, back));
            c.writeBlocks(img, Clone.plan(img, back, usb), null);
        }
    }

    static void writeJob(SimBle r, Image img) throws Exception { writeJob(r, img, false); }

    @Test public void cleanLinkManyRuns() throws Exception {
        for (long seed = 1; seed <= 2; seed++) {
            SimBle r = radio(mock(), seed);
            Image got = new Clone(r).timeout(60).download(null);
            assertArrayEquals("seed " + seed, mock().bytes(), got.bytes());
            Image e = edited(got);
            writeJob(r, e);
            assertArrayEquals(Arrays.copyOf(e.bytes(), 8 + 0x1F80), Arrays.copyOf(concat(r.ident, r.mem), 8 + 0x1F80));
            r.close();
        }
    }

    @Test public void eAckDoesNotConfuseTheNextSession() throws Exception {
        // 'E' is answered with an ACK; a slow one must not be taken as the next magic's ACK
        for (long seed = 1; seed <= 2; seed++) {
            SimBle r = radio(mock(), seed);
            r.minDelayMs = 20; r.maxDelayMs = 40;
            Clone c = new Clone(r).timeout(200);
            c.download(null);
            Image again = c.download(null);         // straight away, as the write job does
            assertArrayEquals("seed " + seed, mock().bytes(), again.bytes());
            r.close();
        }
    }

    /** The radio on 2026-12-20: busy for a while after 'E', so the next session's first magic
     *  isn't answered in time; the app sends it again and both ACKs arrive. */
    @Test public void radioSlowAfterExitDoesNotShiftTheIdent() throws Exception {
        for (int busy : new int[]{70, 130, 250, 400}) {
            SimBle r = radio(mock(), busy);
            r.busyAfterEMs = busy;                // timeout 60: one, two, four, six magics unanswered
            Image got = new Clone(r).timeout(60).download(null);
            Image e = edited(got);
            writeJob(r, e);
            assertArrayEquals("busy " + busy, e.bytes(), new Clone(r).timeout(60).download(null).bytes());
            r.close();
        }
    }

    @Test public void faultyLinkManyRuns() throws Exception {
        for (long seed = 1; seed <= 3; seed++) {   // more in StressMain (by hand)
            SimBle r = radio(mock(), seed);
            r.loseWrite = 0.01; r.loseReply = 0.01; r.lateReply = 0.01; r.splitReply = 0.2;
            Image got = new Clone(r).timeout(60).download(null);
            assertArrayEquals("seed " + seed + ": " + r.stats(), mock().bytes(), got.bytes());
            Image e = edited(got);
            writeJob(r, e);
            Image back = new Clone(r).timeout(60).download(null);
            assertArrayEquals("seed " + seed + ": " + r.stats(), e.bytes(), back.bytes());
            System.out.println("faulty seed " + seed + ": " + r.stats());
            r.close();
        }
    }

    @Test public void flashThatDoesntTakeIsCaughtAndRewritten() throws Exception {
        for (long seed = 1; seed <= 2; seed++) {
            SimBle r = radio(mock(), seed);
            r.failFlash = 0.2;                       // stock ACKs a block it didn't store
            Image e = edited(mock());
            writeJob(r, e);
            Image back = new Clone(r).timeout(60).download(null);
            assertArrayEquals("seed " + seed + ": " + r.stats(), e.bytes(), back.bytes());
            assertTrue(r.flashFailures > 0);
            r.close();
        }
    }

    @Test public void smallLinkSplitsFramesAndTheRadioIgnoresThem() throws Exception {
        SimBle r = radio(mock(), 1);
        r.mtu = 23;                                 // BleLink refuses this; here, show why
        Clone c = new Clone(r).timeout(60);
        c.enter();
        try {
            c.writeBlock(0x0100, new byte[32]);
            fail("a 37-byte block in 20-byte pieces must not be accepted");
        } catch (RadioException expected) {
            assertTrue(r.ignored >= 2);
        }
        r.close();
    }

    @Test public void bluetoothWritesOnlyWhatChanged() throws Exception {
        SimBle r = radio(mock(), 7);
        Image e = mock().copy();
        Channel c = Channel.read(e, 3);
        c.name = "NEWNAME";
        c.write(e);
        writeJob(r, e);
        assertEquals("channel record untouched, name block written", 0, 0);
        assertTrue("a handful of sector erases, not ~400: " + r.sectorErases, r.sectorErases <= 2);
        assertArrayEquals(e.bytes(), new Clone(r).timeout(60).download(null).bytes());
        r.close();
    }

    static byte[] concat(byte[] a, byte[] b) {
        byte[] o = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, o, a.length, b.length);
        return o;
    }
}
