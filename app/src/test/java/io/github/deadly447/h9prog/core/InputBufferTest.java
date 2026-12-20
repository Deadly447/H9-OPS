package io.github.deadly447.h9prog.core;

import static org.junit.Assert.*;

import org.junit.Test;

public class InputBufferTest {
    @Test public void waitsThenReturnsWhatCame() throws Exception {
        InputBuffer b = new InputBuffer();
        new Thread(() -> { sleep(30); b.add(new byte[]{1, 2}, 0, 2); sleep(30); b.add(new byte[]{3}, 0, 1); }).start();
        assertArrayEquals(new byte[]{1, 2, 3}, b.read(3, 1000));
    }

    @Test public void timeoutGivesWhatThereIs() throws Exception {
        InputBuffer b = new InputBuffer();
        b.add(new byte[]{9}, 0, 1);
        long t0 = System.currentTimeMillis();
        assertArrayEquals(new byte[]{9}, b.read(5, 100));
        assertTrue(System.currentTimeMillis() - t0 >= 90);
    }

    @Test public void wakeEndsAWaitAndResetUndoesIt() throws Exception {
        InputBuffer b = new InputBuffer();
        new Thread(() -> { sleep(50); b.wake(); }).start();
        long t0 = System.currentTimeMillis();
        assertEquals(0, b.read(5, 5000).length);
        assertTrue("woken early", System.currentTimeMillis() - t0 < 2000);
        assertEquals("stays woken (the link is gone)", 0, b.read(5, 2000).length);
        b.reset();
        long t1 = System.currentTimeMillis();
        assertEquals(0, b.read(1, 100).length);
        assertTrue("waits again after reset", System.currentTimeMillis() - t1 >= 90);
    }

    @Test public void largeInputGrows() throws Exception {
        InputBuffer b = new InputBuffer();
        byte[] big = new byte[5000];
        for (int i = 0; i < big.length; i++) big[i] = (byte) i;
        b.add(big, 0, big.length);
        assertArrayEquals(big, b.read(5000, 10));
    }

    static void sleep(int ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }
}
