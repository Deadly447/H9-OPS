package io.github.deadly447.h9ops;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The radio's firmware version (P2.4 and later). The app asks with the SetHardware command
 * "H9V?" (older firmware ignores it); the radio answers "H9PV" and the hex digits of the
 * version text the Radio Info screen shows, such as "V1.0.38.P2.6".
 */
public final class FirmwareVersion {
    public static final String QUERY = "H9V?";
    /** The newest H9 OPS firmware; a radio with an older P2 gets a note on the radio card. */
    public static final int NEWEST_MINOR = 6;
    public static final String NEWEST = "P2." + NEWEST_MINOR;

    private static final Pattern P2 = Pattern.compile("\\.P2(?:\\.(\\d+))?$");

    /** The full version text, e.g. "V1.0.38.P2.6". */
    public final String text;
    /** The P2 minor version (6 for P2.6, 0 for P2), or -1 if the text doesn't say. */
    public final int minor;

    FirmwareVersion(String text) {
        this.text = text;
        Matcher m = P2.matcher(text);
        minor = !m.find() ? -1 : m.group(1) == null ? 0 : Integer.parseInt(m.group(1));
    }

    /** The version in a KISS SetHardware payload, or null if it isn't one. */
    public static FirmwareVersion parse(byte[] p) {
        if (p == null || p.length < 6 || (p.length & 1) != 0
                || p[0] != 'H' || p[1] != '9' || p[2] != 'P' || p[3] != 'V') return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 4; i < p.length; i += 2) {
            int hi = hex(p[i]), lo = hex(p[i + 1]);
            if (hi < 0 || lo < 0) return null;
            int c = hi << 4 | lo;
            if (c == 0 || c == 0xFF) break;
            if (c < 0x20 || c > 0x7E) return null;
            sb.append((char) c);
        }
        String t = sb.toString().trim();
        return t.isEmpty() ? null : new FirmwareVersion(t);
    }

    /** "P2.6", or the whole text when it isn't an H9 OPS P2 version. */
    public String shortName() {
        if (minor < 0) return text;
        return minor == 0 ? "P2" : "P2." + minor;
    }

    /** An H9 OPS firmware older than the newest one. */
    public boolean outdated() { return minor >= 0 && minor < NEWEST_MINOR; }

    /** P2 settings can be written over Bluetooth (P2.6 and later). */
    public boolean p2OverBluetooth() { return minor >= 6; }

    private static int hex(byte c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        return -1;
    }

    @Override public String toString() { return text; }
}
