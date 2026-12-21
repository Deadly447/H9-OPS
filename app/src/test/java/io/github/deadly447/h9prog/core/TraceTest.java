package io.github.deadly447.h9prog.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/** Clone reports what went wrong on the way (for an app's developer log). */
public class TraceTest {
    /** A radio that never answers. */
    static final class Silent implements Link {
        @Override public void write(byte[] d) { }
        @Override public byte[] read(int n, int t) { return new byte[0]; }
        @Override public void clearInput() { }
        @Override public String kind() { return "test"; }
        @Override public void close() { }
    }

    @Test public void silentRadioIsReportedOnEachHandshake() {
        List<String> notes = new ArrayList<>();
        Clone c = new Clone(new Silent()).timeout(1).trace(notes::add);
        try {
            c.enter();
        } catch (IOException e) {
            assertEquals("No answer from the radio", e.getMessage());
        }
        assertEquals(Clone.MAGIC_TRIES, notes.size());
        assertEquals("handshake 1: no answer to the magic", notes.get(0));
    }

    @Test public void noTraceIsFine() throws Exception {
        Clone c = new Clone(new Silent()).timeout(1).trace(null);
        try { c.enter(); } catch (IOException expected) { assertTrue(true); }
    }
}
