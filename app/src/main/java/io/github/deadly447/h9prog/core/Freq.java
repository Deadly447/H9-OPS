package io.github.deadly447.h9prog.core;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** MHz text to and from Hz, on the radio's 10 Hz grid. */
public final class Freq {
    private Freq() {}

    public static String mhz(long hz) {
        String s = new BigDecimal(hz).movePointLeft(6).stripTrailingZeros().toPlainString();
        return s.contains(".") ? s : s + ".0";
    }

    /** Null if it isn't a usable number. */
    public static Long hz(String s) {
        try {
            BigDecimal v = new BigDecimal(s.trim()).movePointRight(5);   // in 10 Hz units
            if (v.signum() < 0) return null;
            return v.setScale(0, RoundingMode.HALF_UP).longValueExact() * 10;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
