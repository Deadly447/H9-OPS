package io.github.deadly447.h9prog.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.Arrays;

import org.junit.Test;

/** Band limits at image 0x0CC8-0x0CCF (BCD tenths of a MHz), as the driver and the radio read them. */
public class BandLimitTest {

    static Image image(String hex) {
        byte[] b = new byte[Image.IDENT_LEN + Image.MEMSIZE];
        System.arraycopy("TDH9\u00ff\u00ff\u00ffN".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), 0, b, 0, 8);
        for (int i = 0; i < 8; i++) b[0x0CC8 + i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return new Image(b);
    }

    static RadioSettings.Setting s(String name) {
        return RadioSettings.find(Image.Model.NORMAL, "limits." + name);
    }

    static byte[] limits(Image img) { return Arrays.copyOfRange(img.bytes(), 0x0CC8, 0x0CD0); }

    @Test public void readsStoredLimits() {
        Image img = image("1360174040005200");
        assertEquals("136.0", s("vhf_low").display(img));
        assertEquals("174.0", s("vhf_high").display(img));
        assertEquals("400.0", s("uhf_low").display(img));
        assertEquals("520.0", s("uhf_high").display(img));
        assertEquals("Band Limits & TX", s("vhf_low").group.replaceAll("^.*/", ""));
    }

    @Test public void unsetOrOddBytesMeanTheBuiltInLimit() {
        for (String hex : new String[]{"0000000000000000", "FFFFFFFFFFFFFFFF", "1A6017404000520F", "0150900000000000"}) {
            Image img = image(hex);
            assertNull(hex, s("vhf_low").display(img));
        }
        assertEquals(136.0, s("vhf_low").builtIn(), 0);
        assertEquals(520.0, s("uhf_high").builtIn(), 0);
    }

    @Test public void writesBcd() {
        Image img = image("1360174040005200");
        s("uhf_high").setMhz(img, 599.9);
        s("vhf_low").setMhz(img, 18.0);
        assertArrayEquals(new byte[]{0x01, (byte) 0x80, 0x17, 0x40, 0x40, 0x00, 0x59, (byte) 0x99}, limits(img));
    }

    @Test public void lowerMustStayBelowUpper() {
        Image img = image("FFFFFFFFFFFFFFFF");           // upper VHF is the built-in 174.0
        try {
            s("vhf_low").setMhz(img, 200.0);
            fail();
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("174.0"));
        }
        assertArrayEquals(image("FFFFFFFFFFFFFFFF").bytes(), img.bytes());
        s("vhf_high").setMhz(img, 300.0);
        s("vhf_low").setMhz(img, 200.0);
        assertEquals("200.0", s("vhf_low").display(img));
    }

    @Test public void refusesOutOfRangeAndFineSteps() {
        Image img = image("1360174040005200");
        for (double v : new double[]{17.9, 600.1, 433.75, Double.NaN})
            try {
                s("uhf_low").setMhz(img, v);
                fail(String.valueOf(v));
            } catch (IllegalArgumentException expected) {
                // fine
            }
    }

    @Test public void everyModelHasThem() {
        for (Image.Model m : Image.Model.values())
            for (String n : new String[]{"vhf_low", "vhf_high", "uhf_low", "uhf_high"})
                assertEquals(m + " " + n, RadioSettings.Kind.MHZ, RadioSettings.find(m, "limits." + n).kind);
    }
}
