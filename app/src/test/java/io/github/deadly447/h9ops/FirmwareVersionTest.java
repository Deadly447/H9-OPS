package io.github.deadly447.h9ops;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;

import org.junit.Test;

/** The radio's answer to "H9V?" (firmware P2.4 and later). */
public class FirmwareVersionTest {
    /** What the radio sends: "H9PV" and the version text in hex (firmware/p2.6 ver_table). */
    static byte[] reply(String text) {
        StringBuilder sb = new StringBuilder("H9PV");
        for (byte b : text.getBytes(StandardCharsets.US_ASCII)) sb.append(String.format("%02X", b & 0xFF));
        return sb.toString().getBytes(StandardCharsets.US_ASCII);
    }

    @Test public void readsP26() {
        FirmwareVersion v = FirmwareVersion.parse(reply("V1.0.38.P2.6"));
        assertEquals("V1.0.38.P2.6", v.text);
        assertEquals("P2.6", v.shortName());
        assertEquals(6, v.minor);
        assertFalse(v.outdated());
        assertTrue(v.p2OverBluetooth());
    }

    @Test public void olderP2IsOutdated() {
        FirmwareVersion v = FirmwareVersion.parse(reply("V1.0.38.P2.5"));
        assertEquals("P2.5", v.shortName());
        assertTrue(v.outdated());
        assertFalse(v.p2OverBluetooth());
        assertEquals("P2.4", FirmwareVersion.parse(reply("V1.0.38.P2.4")).shortName());
    }

    @Test public void unknownTextIsShownAsItIs() {
        FirmwareVersion v = FirmwareVersion.parse(reply("V1.0.40"));
        assertEquals("V1.0.40", v.shortName());
        assertEquals(-1, v.minor);
        assertFalse(v.outdated());
    }

    @Test public void stopsAtPaddingAndRefusesOtherReplies() {
        assertEquals("V1.0.38.P2.6", FirmwareVersion.parse(reply("V1.0.38.P2.6\0\0")).text);
        assertNull(FirmwareVersion.parse("H9PW0000000000000000".getBytes(StandardCharsets.US_ASCII)));
        assertNull(FirmwareVersion.parse("H9PVZZ".getBytes(StandardCharsets.US_ASCII)));
        assertNull(FirmwareVersion.parse("H9PV0A".getBytes(StandardCharsets.US_ASCII)));
        assertNull(FirmwareVersion.parse(null));
    }
}
