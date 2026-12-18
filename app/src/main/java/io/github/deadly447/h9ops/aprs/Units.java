package io.github.deadly447.h9ops.aprs;

import java.util.Locale;

/**
 * How measurements are shown: imperial (mi, ft, mph, in) or metric (km, m, km/h, mm), and
 * temperature in °F or °C (Settings → Units). Display only: packets, history and exports keep
 * APRS's own units, so switching changes what you see, old history included.
 */
public final class Units {
    private Units() {}

    public static volatile boolean metric, celsius;

    public static final double M_PER_MILE = 1609.344, FT_PER_M = 3.28084, KMH_PER_MPH = 1.609344, MM_PER_IN = 25.4;

    // ---- speed ----
    public static double speed(double mph) { return metric ? mph * KMH_PER_MPH : mph; }
    public static String speedUnit() { return metric ? " km/h" : " mph"; }
    /** "54 mph" / "87 km/h". */
    public static String speedMph(double mph) { return Math.round(speed(mph)) + speedUnit(); }
    public static String speedKnots(double knots) { return speedMph(knots * 1.15078); }

    // ---- height ----
    /** "5120 ft" / "1561 m". */
    public static String altitude(double m) { return metric ? Math.round(m) + " m" : Math.round(m * FT_PER_M) + " ft"; }

    // ---- distance ----
    /** "250 ft", "1.4 mi", "23 mi" / "80 m", "2.3 km", "37 km". */
    public static String distance(double m) {
        if (metric) {
            if (m < 1000) return String.format(Locale.US, "%.0f m", m);
            double km = m / 1000;
            return String.format(Locale.US, km < 10 ? "%.1f km" : "%.0f km", km);
        }
        double mi = m / M_PER_MILE;
        return mi < 0.1 ? String.format(Locale.US, "%.0f ft", m * FT_PER_M)
                : String.format(Locale.US, mi < 10 ? "%.1f mi" : "%.0f mi", mi);
    }

    /** A size given in miles, shown as "0.25 mi" / "0.4 km", "10 mi" / "16 km". */
    public static String miles(double mi) {
        double v = metric ? mi * KMH_PER_MPH : mi;
        String n = v < 1 ? String.format(Locale.US, "%.2g", v) : v < 10 && metric
                ? String.format(Locale.US, "%.1f", v).replace(".0", "") : String.format(Locale.US, "%.0f", v);
        return n + (metric ? " km" : " mi");
    }

    // ---- temperature ----
    public static double temp(double f) { return celsius ? (f - 32) * 5 / 9 : f; }
    public static String tempUnit() { return celsius ? "°C" : "°F"; }
    /** "28°F" / "-2°C". */
    public static String tempF(double f) { return Math.round(temp(f)) + tempUnit(); }

    // ---- rain ----
    public static double rain(double in) { return metric ? in * MM_PER_IN : in; }
    public static String rainUnit() { return metric ? " mm" : "\""; }
    /** "0.12\"" / "3.0 mm". */
    public static String rainIn(double in) {
        return metric ? String.format(Locale.US, "%.1f mm", in * MM_PER_IN) : String.format(Locale.US, "%.2f\"", in);
    }
}
