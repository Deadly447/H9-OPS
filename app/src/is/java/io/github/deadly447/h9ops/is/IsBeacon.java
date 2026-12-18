package io.github.deadly447.h9ops.is;

import java.util.Locale;

/**
 * The position report for the APRS-IS beacon: "=DDMM.mmN/DDDMM.mmW" + symbol + comment
 * ("=": a station that can take messages).
 *
 * <p>Ambiguity (APRS's own way of rounding a position): 0 exact, 1 to 0.1' (~180 m), 2 to 1'
 * (~1.8 km), 3 to 10' (~18 km), 4 to 1 degree (~110 km). The position is rounded first and the
 * hidden digits are sent as spaces, so even a careful reader can't get more than that.
 */
public final class IsBeacon {
    private IsBeacon() {}

    public static final int MIN_MINUTES = 10;
    public static final int MAX_COMMENT = 43;

    public static String info(double lat, double lon, int ambiguity, char table, char code, String comment) {
        if (Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180)
            throw new IllegalArgumentException("no position");
        if (ambiguity < 0 || ambiguity > 4) throw new IllegalArgumentException("ambiguity 0 to 4");
        String la = coord(Math.abs(lat), 2, ambiguity) + (lat >= 0 ? 'N' : 'S');
        String lo = coord(Math.abs(lon), 3, ambiguity) + (lon >= 0 ? 'E' : 'W');
        return "=" + la + table + lo + code + clean(comment);
    }

    /** DDMM.mm (or DDDMM.mm), rounded to the ambiguity and with the hidden digits as spaces. */
    static String coord(double v, int degDigits, int ambiguity) {
        // hundredths of a minute, rounded to the step the ambiguity keeps
        long step = new long[]{1, 10, 100, 1000, 6000}[ambiguity];
        long h = Math.round(v * 6000);
        h = Math.round((double) h / step) * step;
        long deg = h / 6000, hm = h % 6000;
        String s = String.format(Locale.US, "%0" + degDigits + "d%02d.%02d", deg, hm / 100, hm % 100);
        char[] c = s.toCharArray();
        int[] hide = {c.length - 1, c.length - 2, c.length - 4, c.length - 5};   // .x5 .4x 3x. x2.
        for (int i = 0; i < ambiguity; i++) c[hide[i]] = ' ';
        return new String(c);
    }

    /** Printable ASCII only, at most 43 characters (the comment field's size). */
    static String clean(String comment) {
        if (comment == null) return "";
        StringBuilder b = new StringBuilder();
        for (char ch : comment.toCharArray()) if (ch >= 0x20 && ch < 0x7F && ch != '|' && ch != '~') b.append(ch);
        String s = b.toString().trim();
        return s.length() > MAX_COMMENT ? s.substring(0, MAX_COMMENT) : s;
    }
}
