package io.github.deadly447.h9prog.core;

import java.util.Locale;

/** A channel's CTCSS tone or DCS code, one direction. */
public final class Tone {
    public enum Kind { NONE, CTCSS, DCS }

    public static final Tone NONE = new Tone(Kind.NONE, 0, false);

    public static final int[] CTCSS = {
        670, 693, 719, 744, 770, 797, 825, 854, 885, 915, 948, 974, 1000, 1035, 1072, 1109,
        1148, 1188, 1230, 1273, 1318, 1365, 1413, 1462, 1514, 1567, 1598, 1622, 1655, 1679,
        1713, 1738, 1773, 1799, 1835, 1862, 1899, 1928, 1966, 1995, 2035, 2065, 2107, 2181,
        2257, 2291, 2336, 2418, 2503, 2541};

    public static final int[] DCS = {
        23, 25, 26, 31, 32, 36, 43, 47, 51, 53, 54, 65, 71, 72, 73, 74, 114, 115, 116, 122,
        125, 131, 132, 134, 143, 145, 152, 155, 156, 162, 165, 172, 174, 205, 212, 223, 225,
        226, 243, 244, 245, 246, 251, 252, 255, 261, 263, 265, 266, 271, 274, 306, 311, 315,
        325, 331, 332, 343, 346, 351, 356, 364, 365, 371, 411, 412, 413, 423, 431, 432, 445,
        446, 452, 454, 455, 462, 464, 465, 466, 503, 506, 516, 523, 526, 532, 546, 565, 606,
        612, 624, 627, 631, 632, 654, 662, 664, 703, 712, 723, 731, 732, 734, 743, 754};

    public final Kind kind;
    /** CTCSS in tenths of a Hz (885 = 88.5 Hz), or the DCS code as its octal digits (23 = D023). */
    public final int value;
    /** DCS only: inverted ("R") polarity. */
    public final boolean inverted;

    public Tone(Kind kind, int value, boolean inverted) {
        this.kind = kind;
        this.value = value;
        this.inverted = inverted;
    }

    public static Tone ctcss(int tenths) { return new Tone(Kind.CTCSS, tenths, false); }

    public static Tone dcs(int code, boolean inverted) { return new Tone(Kind.DCS, code, inverted); }

    /** As the TD-H9 stores it (the CHIRP driver's _decode_tone). */
    static Tone decode(byte[] b, int off) {
        long v = Bcd.get(b, off, 2);
        if (v == 16665 || v == 0) return NONE;
        if (v >= 12000) return dcs((int) (v - 12000), true);
        if (v >= 8000) return dcs((int) (v - 8000), false);
        return ctcss((int) v);
    }

    /** The CHIRP driver's _encode_tone. */
    void encode(byte[] b, int off) {
        switch (kind) {
            case NONE:
                b[off] = (byte) 0xFF;
                b[off + 1] = (byte) 0xFF;
                break;
            case CTCSS:
                Bcd.put(b, off, 2, value);
                break;
            case DCS:
                Bcd.put(b, off, 2, value);
                b[off + 1] |= (byte) (inverted ? 0xC0 : 0x80);
                break;
        }
    }

    /** "", "88.5", "D023N", "D023R". */
    public String label() {
        switch (kind) {
            case CTCSS: return String.format(Locale.US, "%d.%d", value / 10, value % 10);
            case DCS: return String.format(Locale.US, "D%03d%s", value, inverted ? "R" : "N");
            default: return "";
        }
    }

    /** The opposite of {@link #label()}; null if it isn't a tone the radio has. */
    public static Tone parse(String s) {
        s = s == null ? "" : s.trim().toUpperCase(Locale.US);
        if (s.isEmpty() || s.equals("OFF") || s.equals("NONE")) return NONE;
        try {
            if (s.startsWith("D")) {
                boolean inv = s.endsWith("I") || s.endsWith("R");
                String digits = s.substring(1).replaceAll("[NRI]$", "");
                int code = Integer.parseInt(digits);
                for (int c : DCS) if (c == code) return dcs(code, inv);
                return null;
            }
            int tenths = Math.round(Float.parseFloat(s) * 10);
            for (int c : CTCSS) if (c == tenths) return ctcss(tenths);
        } catch (NumberFormatException e) {
            return null;
        }
        return null;
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof Tone)) return false;
        Tone t = (Tone) o;
        return t.kind == kind && (kind == Kind.NONE
                || (t.value == value && (kind != Kind.DCS || t.inverted == inverted)));
    }

    @Override public int hashCode() { return kind.hashCode() * 31 + value; }

    @Override public String toString() { return kind == Kind.NONE ? "-" : label(); }
}
