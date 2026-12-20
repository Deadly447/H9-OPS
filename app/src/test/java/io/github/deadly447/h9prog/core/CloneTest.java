package io.github.deadly447.h9prog.core;

import static org.junit.Assert.*;

import java.util.Arrays;
import org.junit.Test;

public class CloneTest {
    static byte[] base() throws Exception { return Golden.res("golden_edited.bin"); }

    @Test public void downloadReadsEveryByte() throws Exception {
        SimRadio r = new SimRadio(base());
        Image img = new Clone(r).download(null);
        assertArrayEquals(base(), img.bytes());
        assertFalse(img.hasP2());
        assertEquals("left programming mode", 1, r.exits);
    }

    @Test public void stockRadioWithoutP2WindowIsntKeptWaiting() throws Exception {
        SimRadio r = new SimRadio(base());          // p2Window null: no answer at 0x3F00
        long t0 = System.currentTimeMillis();
        Image img = new Clone(r).timeout(100).download(null);
        long ms = System.currentTimeMillis() - t0;
        assertFalse(img.hasP2());
        assertEquals("two tries at the window", 2, (int) r.reads.get(0x3F00));
        assertTrue("took " + ms + " ms", ms < 2000);
    }

    @Test public void p2WindowLostTwiceOverBluetoothIsStillRead() throws Exception {
        // over Bluetooth only P2.5 answers at all, so the window is there: a lost answer is retried
        SimBle r = new SimBle(base(), 1);
        r.p2Window = p2();
        r.dropWindow = 3;
        Image img = new Clone(r).timeout(40).download(null);
        assertTrue(img.hasP2());
        r.close();
    }

    static byte[] p2() {
        byte[] w = new byte[32];
        Arrays.fill(w, (byte) 0xFF);
        w[0] = 'P'; w[1] = '2'; w[2] = 1; w[3] = 3;
        return w;
    }

    @Test public void downloadKeepsP2Window() throws Exception {
        SimRadio r = new SimRadio(base());
        r.p2Window = new byte[32];
        Arrays.fill(r.p2Window, (byte) 0xFF);
        r.p2Window[0] = 'P'; r.p2Window[1] = '2'; r.p2Window[2] = 1; r.p2Window[3] = 3;
        Image img = new Clone(r).download(null);
        assertTrue(img.hasP2());
        assertEquals(Image.IDENT_LEN + Image.MEMSIZE + 32, img.bytes().length);
    }

    @Test public void lostBlockIsReadAgain() throws Exception {
        SimRadio r = new SimRadio(base());
        r.dropReads.add(0x0100);
        Image img = new Clone(r).download(null);
        assertArrayEquals(base(), img.bytes());
        assertEquals("lost, then two reads that must match", 3, (int) r.reads.get(0x0100));
    }

    @Test public void answerWithoutChecksumIsRefused() throws Exception {
        // the radio always sends one; a missing one is a lost byte, so the block is asked again
        SimRadio r = new SimRadio(base());
        r.dropChecksum = true;
        try {
            new Clone(r).timeout(20).download(null);
            fail();
        } catch (RadioException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("block 0x0000"));
        }
    }

    @Test public void badChecksumIsReadAgain() throws Exception {
        SimRadio r = new SimRadio(base());
        r.corruptOnce.add(0x0200);
        assertArrayEquals(base(), new Clone(r).timeout(20).download(null).bytes());
        assertEquals("bad, then two reads that must match", 3, (int) r.reads.get(0x0200));
    }

    @Test public void wrongBlockWithAGoodChecksumAfterARetryIsCaught() throws Exception {
        // what a late fragment in front of a retry's answer can look like, 1 time in 256
        SimRadio r = new SimRadio(base());
        r.dropReads.add(0x0300);
        r.fakeOnce.add(0x0300);
        assertArrayEquals(base(), new Clone(r).timeout(20).download(null).bytes());
        assertEquals("lost, fake, real, real", 4, (int) r.reads.get(0x0300));
    }

    @Test public void silentRadioFailsCleanly() throws Exception {
        SimRadio r = new SimRadio(base());
        r.silent = true;
        try {
            new Clone(r).download(null);
            fail();
        } catch (RadioException e) {
            assertTrue(e.silent);
            assertEquals("No answer from the radio", e.getMessage());
        }
    }

    @Test public void uploadWritesOnlyTheDriversRanges() throws Exception {
        SimRadio r = new SimRadio(Golden.res("golden_base.bin"));
        Image img = Image.fromImg(base());
        new Clone(r).upload(img, null);
        for (int a = 0; a < 0x1F80; a += 0x20) assertEquals(1, (int) r.writes.get(a));
        for (int a = 0x1F80; a < 0x3000; a += 0x20) assertNull(r.writes.get(a));
        for (int a = 0x3000; a < 0x3140; a += 0x20) assertEquals(1, (int) r.writes.get(a));
        assertNull("P2 window untouched", r.writes.get(0x3F00));
        byte[] want = Arrays.copyOfRange(base(), 8, 8 + 0x1F80);
        assertArrayEquals(want, Arrays.copyOf(r.mem, 0x1F80));
    }

    @Test public void lostAckIsWrittenAgain() throws Exception {
        SimRadio r = new SimRadio(Golden.res("golden_base.bin"));
        r.refuseWrites.add(0x0040);
        new Clone(r).upload(Image.fromImg(base()), null);
        assertEquals(2, (int) r.writes.get(0x0040));
    }

    @Test public void otherModelIsRefused() throws Exception {
        byte[] gmrs = base().clone();
        gmrs[7] = 'G';
        SimRadio r = new SimRadio(gmrs);
        try {
            new Clone(r).upload(Image.fromImg(base()), null);
            fail();
        } catch (RadioException e) {
            assertTrue(e.getMessage().contains("different TD-H9 model"));
        }
        assertTrue(r.writes.isEmpty());
    }
}
