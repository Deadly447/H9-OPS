package io.github.deadly447.h9ops.aprs;

import java.util.Locale;

/**
 * The position report for a beacon (over the radio or to APRS-IS): "=DDMM.mmN/DDDMM.mmW" + symbol + comment
 * ("=": a station that can take messages).
 *
 * <p>Ambiguity (APRS's own way of rounding a position): 0 exact, 1 to 0.1' (~180 m), 2 to 1'
 * (~1.8 km), 3 to 10' (~18 km), 4 to 1 degree (~110 km). The position is rounded first and the
 * hidden digits are sent as spaces, so even a careful reader can't get more than that.
 */
public final class BeaconText {
    private BeaconText() {}

    public static final int MIN_MINUTES = 10;
    public static final int MAX_COMMENT = 43;

    public static String info(double lat, double lon, int ambiguity, char table, char code, String comment) {
        return info(lat, lon, ambiguity, table, code, comment, Double.NaN, Double.NaN, Double.NaN);
    }

    /**
     * With optional course and speed ("ccc/sss" right after the symbol: degrees, knots) and
     * altitude ("/A=aaaaaa" feet, at the start of the comment). NaN leaves one out. With
     * rounding (ambiguity) on, they're left out too: a precise heading and speed give away more
     * than the rounded position.
     */
    public static String info(double lat, double lon, int ambiguity, char table, char code, String comment,
                              double courseDeg, double speedKnots, double altitudeM) {
        if (Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180)
            throw new IllegalArgumentException("no position");
        if (ambiguity < 0 || ambiguity > 4) throw new IllegalArgumentException("ambiguity 0 to 4");
        String la = coord(Math.abs(lat), 2, ambiguity) + (lat >= 0 ? 'N' : 'S');
        String lo = coord(Math.abs(lon), 3, ambiguity) + (lon >= 0 ? 'E' : 'W');
        StringBuilder b = new StringBuilder("=").append(la).append(table).append(lo).append(code);
        int room = MAX_COMMENT;
        if (ambiguity == 0 && !Double.isNaN(courseDeg) && !Double.isNaN(speedKnots)) {
            long c = Math.round(((courseDeg % 360) + 360) % 360);
            if (c == 0) c = 360;                                   // 000 means "unknown"
            long sp = Math.max(0, Math.min(999, Math.round(speedKnots)));
            b.append(String.format(Locale.US, "%03d/%03d", c, sp));
            room -= 7;
        }
        if (ambiguity == 0 && !Double.isNaN(altitudeM)) {
            long ft = Math.max(-99999, Math.min(999999, Math.round(altitudeM / 0.3048)));
            b.append(ft < 0 ? String.format(Locale.US, "/A=-%05d", -ft) : String.format(Locale.US, "/A=%06d", ft));
            room -= 9;
        }
        String c = clean(comment);
        return b.append(c.length() > room ? c.substring(0, room) : c).toString();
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

    /** A packet's text for a notification: printable, at most 60 characters. */
    public static String cleanForNotice(String info) {
        StringBuilder b = new StringBuilder();
        for (char ch : (info == null ? "" : info).toCharArray()) if (ch >= 0x20 && ch < 0x7F) b.append(ch);
        String t = b.toString().trim();
        return t.length() > 60 ? t.substring(0, 57) + "..." : t;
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
