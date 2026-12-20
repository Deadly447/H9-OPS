package io.github.deadly447.h9prog.core;

import static org.junit.Assert.*;

import java.util.Arrays;
import org.junit.Test;

/**
 * The whole read-edit-write cycle against a simulated radio holding the mock image
 * (tools/make_mock.py: 19 route GMRS channels, realistic settings, a P2.4 settings window).
 */
public class MockRadioTest {
    static Image mock() throws Exception { return Image.fromImg(Golden.res("mock_route_gmrs.bin")); }

    static SimRadio radio(Image img) {
        SimRadio r = new SimRadio(img.bytes());
        r.p2Window = Arrays.copyOfRange(img.bytes(), Image.IDENT_LEN + Image.MEMSIZE, img.bytes().length);
        return r;
    }

    @Test public void opensTheMock() throws Exception {
        Image img = mock();
        assertEquals(Image.Model.NORMAL, img.model());
        assertTrue(img.hasP2());
        Channel c = Channel.read(img, 1);
        assertEquals("HASTINGS", c.name);
        assertEquals(462_550_000L, c.rxHz);
        assertEquals("+", c.duplex());
        assertEquals(Tone.ctcss(1413), c.txTone);
        assertEquals(Tone.NONE, c.rxTone);
        Channel t = Channel.read(img, 2);                      // TSQL 141.3
        assertEquals(Tone.ctcss(1413), t.txTone);
        assertEquals(Tone.ctcss(1413), t.rxTone);
        Channel d = Channel.read(img, 17);                     // DTCS 023
        assertEquals(Tone.Kind.DCS, d.txTone.kind);
        int n = 0;
        for (int i = 1; i <= Image.CHANNELS; i++) {
            Channel x = Channel.read(img, i);
            if (!x.empty) { n++; assertTrue(x.problems(img.model()).isEmpty()); }
        }
        assertEquals(19, n);
    }

    @Test public void readEditWriteReadBack() throws Exception {
        Image original = mock();
        SimRadio r = radio(original);
        Image read = new Clone(r).download(null);
        assertArrayEquals("read gives every byte, P2 window included", original.bytes(), read.bytes());

        Channel c5 = Channel.read(read, 5);
        c5.name = "LINC725";
        c5.txTone = Tone.ctcss(1318);
        c5.rxTone = Tone.ctcss(1318);
        c5.write(read);
        Channel c18 = Channel.read(read, 18);
        c18.empty = true;
        c18.write(read);
        Channel c20 = new Channel(20);
        c20.empty = false; c20.rxHz = 462_562_500L; c20.txHz = 462_562_500L; c20.narrow = true;
        c20.name = "FRS 1"; c20.power = 0;
        c20.write(read);

        BleStressTest.writeJob(r, read, true);                 // the app's write job, over USB
        assertNull("P2 window not written", r.writes.get(0x3F00));
        for (int a = 0x2000; a < 0x3000; a += 0x20) assertNull(r.writes.get(a));

        Image back = new Clone(r).download(null);
        assertArrayEquals("the radio now holds the edited image", read.bytes(), back.bytes());
        assertEquals("LINC725", Channel.read(back, 5).name);
        assertEquals(Tone.ctcss(1318), Channel.read(back, 5).rxTone);
        assertTrue(Channel.read(back, 18).empty);
        assertEquals("FRS 1", Channel.read(back, 20).name);
        assertEquals("NFM", Channel.read(back, 20).mode());

        // only the edited channels' bytes (records, names, used/scan bits) changed
        byte[] a = original.bytes(), b = back.bytes();
        for (int i = 0; i < a.length; i++) {
            if (a[i] == b[i]) continue;
            int addr = i - Image.IDENT_LEN;
            boolean rec = (addr >= 16 * 5 && addr < 16 * 6) || (addr >= 16 * 18 && addr < 16 * 19)
                    || (addr >= 16 * 20 && addr < 16 * 21);
            boolean name = (i >= Channel.NAMES + 8 * 4 && i < Channel.NAMES + 8 * 5)
                    || (i >= Channel.NAMES + 8 * 19 && i < Channel.NAMES + 8 * 20);
            boolean bits = i == Channel.USED + 2 || i == Channel.SCAN + 2;   // channels 17-24
            assertTrue(String.format("unexpected change at image offset 0x%04X", i), rec || name || bits);
        }
    }

    @Test public void survivesALossyLink() throws Exception {
        Image original = mock();
        SimRadio r = radio(original);
        r.corruptOnce.add(0x0800); r.corruptOnce.add(0x2000);
        r.dropReads.add(0x0000); r.dropReads.add(0x1000); r.dropReads.add(0x3100);
        Image read = new Clone(r).timeout(20).download(null);
        assertArrayEquals(original.bytes(), read.bytes());
        r.refuseWrites.add(0x0020); r.refuseWrites.add(0x3120);
        new Clone(r).upload(read, null);
        assertEquals(2, (int) r.writes.get(0x0020));
        assertEquals(2, (int) r.writes.get(0x3120));
    }

    /** USB: stock only programs below 0x2000 and erases on block 0, so a single block can't be
     *  rewritten there; the plan rewrites the whole range from block 0. */
    @Test public void usbSingleBlockRewriteCantWorkButThePlanDoes() throws Exception {
        Image original = mock();
        SimRadio r = radio(original);
        Image e = original.copy();
        Channel c = Channel.read(e, 9);
        c.rxHz = 462_562_500L; c.txHz = 467_562_500L;   // needs bits set to 1 in its record
        c.write(e);
        new Clone(r).writeBlocks(e, java.util.Collections.singletonList(0x0090), null);
        assertFalse("one block alone, no erase: can only clear bits",
                Clone.differences(e, new Clone(r).download(null)).isEmpty());

        r = radio(original);
        java.util.List<Integer> plan = Clone.plan(e, original, true);
        assertEquals(0, (int) plan.get(0));
        assertEquals(0x2000 / 0x20, plan.size());
        new Clone(r).writeBlocks(Clone.withEraseTail(e, original), plan, null);
        assertArrayEquals(e.bytes(), new Clone(r).download(null).bytes());
        assertEquals(1, r.erases);
    }

    /** What CHIRP's upload does over USB: block 0 erases 0x0000-0x1FFF, and 0x1F80-0x1FFF is
     *  not in its write ranges, so whatever was there is left erased. */
    @Test public void chirpStyleUploadLosesTheEraseTailOverUsb() throws Exception {
        Image original = mock();
        SimRadio r = radio(original);
        new Clone(r).upload(original, null);
        byte[] after = new Clone(r).download(null).bytes();
        for (int i = 0x1F80; i < 0x2000; i++) assertEquals((byte) 0xFF, after[Image.IDENT_LEN + i]);
        assertNotEquals((byte) 0xFF, original.bytes()[Image.IDENT_LEN + 0x1F80]);
    }

    @Test public void usbEraseTailIsKept() throws Exception {
        Image original = mock();
        byte[] withTail = original.bytes().clone();
        for (int i = 0x1F80; i < 0x2000; i++) withTail[Image.IDENT_LEN + i] = (byte) (i * 7);
        Image radioNow = new Image(withTail);
        SimRadio r = radio(radioNow);
        Image e = radioNow.copy();
        Channel c = Channel.read(e, 1);
        c.name = "HASTNGS";
        c.write(e);
        BleStressTest.writeJob(r, e, true);
        byte[] after = new Clone(r).download(null).bytes();
        assertArrayEquals("0x1F80-0x1FFF as it was",
                Arrays.copyOfRange(withTail, 8 + 0x1F80, 8 + 0x2000), Arrays.copyOfRange(after, 8 + 0x1F80, 8 + 0x2000));
    }

    @Test public void usbFlashFailureIsRewrittenFromBlockZero() throws Exception {
        Image original = mock();
        SimRadio r = radio(original);
        Image e = original.copy();
        Channel c = Channel.read(e, 12);
        c.name = "DSM700X";
        c.write(e);
        r.failFlashOnce.add(Channel.NAMES - Image.IDENT_LEN + 8 * 11 & ~0x1F);
        BleStressTest.writeJob(r, e, true);
        assertArrayEquals(e.bytes(), new Clone(r).download(null).bytes());
        assertEquals("erased again for the rewrite", 2, r.erases);
    }

    @Test public void nothingChangedNothingWritten() throws Exception {
        Image original = mock();
        assertTrue(Clone.plan(original, original, true).isEmpty());
        assertTrue(Clone.plan(original, original, false).isEmpty());
    }

    @Test public void savedFileReopens() throws Exception {
        Image img = mock();
        byte[] file = img.toImg("test");
        assertArrayEquals(img.bytes(), Image.fromImg(file).bytes());
        assertTrue(Image.fromImg(file).hasP2());
    }
}
