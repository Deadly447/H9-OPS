package io.github.deadly447.h9prog.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/** The settings table against the CHIRP driver (tools/gen_settings.py, settings_golden.txt). */
public class RadioSettingsTest {

    static Image.Model model(String l) {
        return l.equals("H") ? Image.Model.HAM : l.equals("G") ? Image.Model.GMRS : Image.Model.NORMAL;
    }

    static String[] golden() throws Exception {
        return new String(Golden.res("settings_golden.txt"), StandardCharsets.UTF_8).split("\n");
    }

    @Test public void tableHasEveryModel() {
        for (Image.Model m : Image.Model.values()) {
            List<RadioSettings.Setting> all = RadioSettings.forModel(m);
            assertTrue(m + ": " + all.size(), all.size() >= 120);
            for (RadioSettings.Setting s : all)
                if (s.kind == RadioSettings.Kind.CHOICE) {
                    assertEquals(s.name, s.opts.length, s.write.length);
                    assertEquals(s.name, 1 << s.bits.length, s.read.length);
                    for (int k = 0; k < s.write.length; k++)       // labels: the driver has "None" twice
                        assertEquals(s.name + " option " + k + " reads back", s.opts[k], s.opts[s.read[s.write[k]]]);
                }
        }
    }

    @Test public void writesMatchTheDriver() throws Exception {
        Map<String, byte[]> bases = new HashMap<>();
        int n = 0;
        for (String line : golden()) {
            String[] f = line.split("\t", -1);
            if (f[0].equals("base")) { bases.put(f[1], Golden.hex(f[2])); continue; }
            if (!f[0].equals("set")) continue;
            Image.Model m = model(f[1]);
            byte[] want = bases.get(f[2]).clone();
            if (!f[5].isEmpty())
                for (String d : f[5].split(" ")) {
                    String[] od = d.split(":");
                    want[Integer.parseInt(od[0])] = (byte) Integer.parseInt(od[1], 16);
                }
            Image img = new Image(bases.get(f[2]).clone());
            RadioSettings.Setting s = RadioSettings.find(m, f[3]);
            assertNotNull(f[3], s);
            String v = RadioSettings.unesc(f[4]);
            switch (s.kind) {
                case CHOICE: s.setChoice(img, Integer.parseInt(v)); break;
                case INT: s.setInt(img, Integer.parseInt(v)); break;
                case LATLON: s.setDegrees(img, Double.parseDouble(v)); break;
                case ALT: s.setAltitude(img, (int) Double.parseDouble(v)); break;
                case MHZ: s.setMhz(img, Double.parseDouble(v)); break;
                case DTMF: s.setText(img, v.substring(1, v.length() - 1)); break;   // a Python repr
                default: s.setText(img, v);
            }
            byte[] got = img.bytes();
            for (int i = 0; i < want.length; i++) {
                // CHIRP re-reads the fixed altitude in the new unit when the unit changes;
                // the app keeps the stored altitude (it's meters inside the radio either way)
                if (s.name.equals("gnss_gpsalt") && i >= 0x307E && i < 0x3082) continue;
                if (got[i] != want[i])
                    throw new AssertionError(String.format("%s %s=%s: byte 0x%04X is %02X, CHIRP has %02X",
                            f[1], s.name, v, i, got[i] & 0xFF, want[i] & 0xFF));
            }
            n++;
        }
        assertTrue("vectors: " + n, n > 1000);
    }

    @Test public void readsMatchTheDriver() throws Exception {
        Map<String, byte[]> bases = new HashMap<>();
        Image img = null;
        Image.Model m = null;
        int n = 0;
        for (String line : golden()) {
            String[] f = line.split("\t", -1);
            if (f[0].equals("base")) { bases.put(f[1], Golden.hex(f[2])); continue; }
            if (f[0].equals("shown")) { m = model(f[1]); img = new Image(bases.get(f[2]).clone()); continue; }
            if (!f[0].equals("value")) continue;
            RadioSettings.Setting s = RadioSettings.find(m, f[1]);
            assertNotNull(f[1], s);
            String what = m + " " + s.name;
            String v = RadioSettings.unesc(f[3]);
            if (f[2].equals("?")) {
                assertNull(what + " should be unknown, shows " + s.display(img), s.display(img));
            } else switch (s.kind) {
                case CHOICE: assertEquals(what, Integer.parseInt(v), s.choice(img)); break;
                case INT: case ALT: assertEquals(what, (int) Double.parseDouble(v), Integer.parseInt(s.display(img))); break;
                case LATLON: assertEquals(what, Double.parseDouble(v), s.degrees(img), 1e-9); break;
                case MHZ: assertEquals(what, Double.parseDouble(v), Double.parseDouble(s.display(img)), 1e-9); break;
                default: assertEquals(what, RadioSettings.rstrip(v), s.text(img));
            }
            n++;
        }
        assertTrue("values: " + n, n > 700);
    }
}
