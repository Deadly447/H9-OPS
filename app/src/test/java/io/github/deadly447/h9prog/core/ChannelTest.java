package io.github.deadly447.h9prog.core;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;

/** Golden vectors made by tools/gen_golden.py with the tested CHIRP driver. */
public class ChannelTest {
    /** One channel from golden.json (just the fields the tests need; no JSON library). */
    static final class G {
        int n; String raw, name, duplex, tmode, cross, mode, skip, pol;
        long rx, offset; double rtone, ctone; int dtcs, rxDtcs, power;
        String pttid, bcl, freqhop, scramble;
    }

    static List<G> golden() throws Exception {
        String s = new String(Golden.res("golden.json"), StandardCharsets.UTF_8);
        List<G> out = new ArrayList<>();
        Matcher m = Pattern.compile("\\{\\s*\"n\"(.*?)\"extra\":\\s*\\{(.*?)\\}\\s*\\}", Pattern.DOTALL).matcher(s);
        while (m.find()) {
            String body = "\"n\"" + m.group(1), ex = m.group(2);
            G g = new G();
            g.n = (int) num(body, "n"); g.raw = str(body, "raw"); g.name = str(body, "name");
            g.rx = num(body, "rx"); g.duplex = str(body, "duplex"); g.offset = num(body, "offset");
            g.tmode = str(body, "tmode"); g.cross = str(body, "cross");
            g.rtone = dbl(body, "rtone"); g.ctone = dbl(body, "ctone");
            g.dtcs = (int) num(body, "dtcs"); g.rxDtcs = (int) num(body, "rx_dtcs");
            g.pol = str(body, "pol"); g.mode = str(body, "mode"); g.power = (int) num(body, "power");
            g.skip = str(body, "skip");
            g.pttid = str(ex, "pttid"); g.bcl = str(ex, "bcl"); g.freqhop = str(ex, "freqhop");
            g.scramble = str(ex, "scramble");
            out.add(g);
        }
        assertEquals(10, out.size());
        return out;
    }

    static String str(String s, String k) {
        Matcher m = Pattern.compile("\"" + k + "\":\\s*\"(.*?)\"").matcher(s);
        assertTrue(k, m.find());
        return m.group(1);
    }
    static long num(String s, String k) {
        Matcher m = Pattern.compile("\"" + k + "\":\\s*(-?\\d+)").matcher(s);
        assertTrue(k, m.find());
        return Long.parseLong(m.group(1));
    }
    static double dbl(String s, String k) {
        Matcher m = Pattern.compile("\"" + k + "\":\\s*(-?[\\d.]+)").matcher(s);
        assertTrue(k, m.find());
        return Double.parseDouble(m.group(1));
    }

    /** What CHIRP's tone mode means for each direction (chirp_common.split_tone_encode). */
    static Tone[] tones(G g) {
        Tone t = Tone.ctcss((int) Math.round(g.rtone * 10)), c = Tone.ctcss((int) Math.round(g.ctone * 10));
        Tone dt = Tone.dcs(g.dtcs, g.pol.charAt(0) == 'R'), dr = Tone.dcs(g.rxDtcs, g.pol.charAt(1) == 'R');
        switch (g.tmode) {
            case "": return new Tone[]{Tone.NONE, Tone.NONE};
            case "Tone": return new Tone[]{t, Tone.NONE};
            case "TSQL": return new Tone[]{c, c};
            case "DTCS": return new Tone[]{Tone.dcs(g.dtcs, g.pol.charAt(0) == 'R'), Tone.dcs(g.dtcs, g.pol.charAt(1) == 'R')};
            default:
                String[] p = g.cross.split("->", -1);
                Tone tx = p[0].equals("Tone") ? t : p[0].equals("DTCS") ? dt : Tone.NONE;
                Tone rx = p[1].equals("Tone") ? c : p[1].equals("DTCS") ? dr : Tone.NONE;
                return new Tone[]{tx, rx};
        }
    }

    @Test public void readsLikeTheDriver() throws Exception {
        Image img = Image.fromImg(Golden.res("golden_edited.bin"));
        int seen = 0;
        for (int n = 1; n <= Image.CHANNELS; n++) if (!Channel.read(img, n).empty) seen++;
        assertEquals(10, seen);
        for (G g : golden()) {
            Channel c = Channel.read(img, g.n);
            String at = "channel " + g.n;
            assertFalse(at, c.empty);
            assertEquals(at, g.rx, c.rxHz);
            assertEquals(at, g.duplex, c.duplex());
            if (g.duplex.equals("split")) assertEquals(at, g.offset, (long) c.txHz);
            else if (g.duplex.equals("+")) assertEquals(at, g.rx + g.offset, (long) c.txHz);
            else if (g.duplex.equals("-")) assertEquals(at, g.rx - g.offset, (long) c.txHz);
            else if (g.duplex.equals("off")) assertNull(at, c.txHz);
            assertEquals(at, g.name, c.name);
            assertEquals(at, g.mode, c.mode());
            assertEquals(at, g.power, c.power);
            assertEquals(at, g.skip.isEmpty(), c.scan);
            Tone[] t = tones(g);
            assertEquals(at + " tx tone", t[0], c.txTone);
            assertEquals(at + " rx tone", t[1], c.rxTone);
            assertEquals(at, Arrays.asList(Channel.PTT_ID).indexOf(g.pttid.equals("BOTH") ? "Both" : g.pttid), c.pttId);
            assertEquals(at, Boolean.parseBoolean(g.bcl.toLowerCase()), c.busyLock);
            assertEquals(at, Boolean.parseBoolean(g.freqhop.toLowerCase()), c.hopping);
            assertEquals(at, Arrays.asList(Channel.SCRAMBLE).indexOf(g.scramble), c.scramble);
        }
    }

    @Test public void writesTheSameBytesAsTheDriver() throws Exception {
        // Each channel read from the driver's image and written into the blank base image
        // must give the driver's bytes exactly: channel, name, used and scan bits.
        Image edited = Image.fromImg(Golden.res("golden_edited.bin"));
        Image mine = Image.fromImg(Golden.res("golden_base.bin"));
        for (G g : golden()) Channel.read(edited, g.n).write(mine);
        assertArrayEquals(edited.bytes(), mine.bytes());
        for (G g : golden())
            assertArrayEquals("channel " + g.n, Golden.hex(g.raw),
                    Arrays.copyOfRange(mine.bytes(), Channel.memOff(g.n), Channel.memOff(g.n) + 16));
    }

    @Test public void editingKeepsBitsTheDriverDoesntKnow() throws Exception {
        Image img = Image.fromImg(Golden.res("golden_edited.bin"));
        byte[] b = img.bytes();
        int o = Channel.memOff(1);
        b[o + 13] |= 0x10;                   // deccode
        b[o + 14] |= (byte) 0x80;            // unknown4
        b[o + 15] |= 0x02;                   // unknown7
        Channel c = Channel.read(img, 1);
        c.name = "NEW";
        c.write(img);
        assertEquals(0x10, b[o + 13] & 0x10);
        assertEquals(0x80, b[o + 14] & 0x80);
        assertEquals(0x02, b[o + 15] & 0x02);
        assertEquals("NEW", Channel.read(img, 1).name);
    }

    @Test public void deletingAChannel() throws Exception {
        Image img = Image.fromImg(Golden.res("golden_edited.bin"));
        Channel c = Channel.read(img, 2);
        c.empty = true;
        c.write(img);
        assertTrue(Channel.read(img, 2).empty);
        assertFalse(Channel.bit(img.bytes(), Channel.USED, 1));
    }

    @Test public void receiveOnlyBandForcesTxOff() throws Exception {
        Image img = Image.fromImg(Golden.res("golden_base.bin"));
        Channel c = new Channel(10);
        c.empty = false;
        c.rxHz = 121_500_000L;
        c.txHz = 121_500_000L;
        c.am = true;
        c.write(img);
        assertNull(Channel.read(img, 10).txHz);
    }

    @Test public void gmrsRulesOnGmrsRadio() {
        Channel c = new Channel(5);
        c.empty = false;
        c.rxHz = 146_520_000L;
        c.txHz = 146_520_000L;
        assertFalse(c.problems(Image.Model.GMRS).isEmpty());
        assertTrue(c.problems(Image.Model.NORMAL).isEmpty());
        c.rxHz = 462_550_000L;
        c.txHz = 467_550_000L;
        assertTrue(c.problems(Image.Model.GMRS).isEmpty());
    }

    @Test public void toneLabels() {
        assertEquals(Tone.ctcss(885), Tone.parse("88.5"));
        assertEquals(Tone.dcs(23, true), Tone.parse("D023R"));
        assertEquals(Tone.dcs(754, false), Tone.parse("d754n"));
        assertEquals(Tone.NONE, Tone.parse(""));
        assertNull(Tone.parse("88.6"));
        assertNull(Tone.parse("D024N"));
        assertEquals("D023N", Tone.dcs(23, false).label());
        assertEquals("100.0", Tone.ctcss(1000).label());
    }
}
