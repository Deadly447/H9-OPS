package io.github.deadly447.h9prog.core;

/** CHIRP "lbcd": little-endian packed BCD, low digits first. */
public final class Bcd {
    private Bcd() {}

    /** Digits as CHIRP reads them; a nibble above 9 counts at its own value (0xF = 15). */
    public static long get(byte[] b, int off, int len) {
        long v = 0, mul = 1;
        for (int i = 0; i < len; i++) {
            int x = b[off + i] & 0xFF;
            v += (x & 0x0F) * mul;
            mul *= 10;
            v += (x >> 4) * mul;
            mul *= 10;
        }
        return v;
    }

    public static void put(byte[] b, int off, int len, long value) {
        for (int i = 0; i < len; i++) {
            int lo = (int) (value % 10); value /= 10;
            int hi = (int) (value % 10); value /= 10;
            b[off + i] = (byte) ((hi << 4) | lo);
        }
    }
}
