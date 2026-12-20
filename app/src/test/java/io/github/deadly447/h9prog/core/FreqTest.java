package io.github.deadly447.h9prog.core;

import static org.junit.Assert.*;

import org.junit.Test;

public class FreqTest {
    @Test public void parse() {
        assertEquals(146_520_000L, (long) Freq.hz("146.52"));
        assertEquals(462_562_500L, (long) Freq.hz("462.5625"));
        assertEquals(600_000L, (long) Freq.hz(".6"));
        assertEquals(5_000_000L, (long) Freq.hz("5"));
        assertEquals(146_520_010L, (long) Freq.hz("146.520005"));   // to the 10 Hz grid
        assertNull(Freq.hz("abc"));
        assertNull(Freq.hz(""));
        assertNull(Freq.hz("-1"));
    }

    @Test public void show() {
        assertEquals("146.52", Freq.mhz(146_520_000L));
        assertEquals("462.5625", Freq.mhz(462_562_500L));
        assertEquals("5.0", Freq.mhz(5_000_000L));
    }
}
