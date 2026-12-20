package io.github.deadly447.h9prog.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/** P2 settings against the CHIRP driver (tools/gen_p2.py, p2_golden.txt). */
public class P2SettingsTest {
    static Image withWindow(byte[] win) throws Exception {
        byte[] base = Golden.res("golden_base.bin");
        byte[] d = new byte[Image.IDENT_LEN + Image.MEMSIZE + Image.P2_LEN];
        System.arraycopy(base, 0, d, 0, Image.IDENT_LEN + Image.MEMSIZE);
        System.arraycopy(win, 0, d, Image.IDENT_LEN + Image.MEMSIZE, Image.P2_LEN);
        return new Image(d);
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 0xFF));
        return s.toString();
    }

    @Test public void matchesTheDriver() throws Exception {
        byte[] win = null;
        Image img = null;
        Map<String, String> shown = new HashMap<>();
        int n = 0;
        for (String line : new String(Golden.res("p2_golden.txt"), StandardCharsets.UTF_8).split("\n")) {
            String[] f = line.split("\t", -1);
            switch (f[0]) {
                case "win":
                    win = Golden.hex(f[1]);
                    img = withWindow(win);
                    assertEquals("block of " + f[1], f[2], hex(RadioSettings.p2Block(img)));
                    break;
                case "shows": {
                    RadioSettings.Setting s = find(img, f[1]);
                    String want = f[2].equals("True") ? "On" : f[2].equals("False") ? "Off" : f[2];
                    assertEquals(f[1] + " of " + hex(win), want, s.display(img));
                    n++;
                    break;
                }
                case "set": {
                    Image c = withWindow(win);
                    RadioSettings.Setting s = find(c, f[1]);
                    if (s.kind == RadioSettings.Kind.CHOICE) {
                        int k = f[2].matches("\\d") && s.opts.length == 2 && s.opts[0].equals("Off")
                                ? Integer.parseInt(f[2]) : java.util.Arrays.asList(s.opts).indexOf(f[2]);
                        assertTrue(f[2], k >= 0);
                        s.setChoice(c, k);
                    } else s.setText(c, f[2]);
                    assertEquals(f[1] + "=" + f[2] + " on " + hex(win), f[3], hex(RadioSettings.p2Block(c)));
                    n++;
                    break;
                }
                default: break;
            }
        }
        assertTrue(n > 1000);
    }

    static RadioSettings.Setting find(Image img, String name) {
        List<RadioSettings.Setting> all = RadioSettings.p2(img);
        for (RadioSettings.Setting s : all) if (s.name.equals(name)) return s;
        throw new AssertionError("no " + name);
    }

    @Test public void readBackCheckUsesTheFirmwaresBytes() throws Exception {
        byte[] w = Golden.hex("5032010301010202010203001234ffffffffffffffffffffffffffffffffffff".substring(0, 64));
        byte[] back = w.clone();
        back[3] = 7;                         // the radio's own feature bits
        back[20] = 0x55;                     // bytes it doesn't use
        assertTrue(RadioSettings.p2Took(w, back));
        back[12] = 0x35;                     // MDC ID differs
        assertTrue(!RadioSettings.p2Took(w, back));
        byte[] p21 = w.clone();
        p21[3] = 0;                          // P2.1: bytes 4-7 only
        back = p21.clone();
        back[8] = 0x42;
        assertTrue(RadioSettings.p2Took(p21, back));
    }

    @Test public void noWindowNoSettings() throws Exception {
        assertTrue(RadioSettings.p2(new Image(Golden.res("golden_base.bin"))).isEmpty());
    }
}
