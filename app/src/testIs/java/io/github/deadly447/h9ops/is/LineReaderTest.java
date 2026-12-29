package io.github.deadly447.h9ops.is;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

import org.junit.Test;

public class LineReaderTest {
    private static LineReader of(String s) {
        return new LineReader(new ByteArrayInputStream(s.getBytes(StandardCharsets.ISO_8859_1)));
    }

    @Test public void lines() throws Exception {
        LineReader r = of("# hi\r\nA>B:\u00e9\u00ff\nlast without end");
        assertEquals("# hi", r.read());
        assertEquals("", r.read());
        assertEquals("A>B:\u00e9\u00ff", r.read());
        assertNull(r.read());
    }

    @Test public void tooLongIsDroppedAndTheNextOneIsFine() throws Exception {
        LineReader r = of("x".repeat(LineReader.MAX) + "\n" + "y".repeat(20_000) + "\nok\n");
        assertEquals(LineReader.MAX, r.read().length());
        assertEquals("", r.read());
        assertEquals("ok", r.read());
    }

    @Test public void neverEndingLineGivesUp() {
        InputStream endless = new InputStream() {
            @Override public int read() { return 'x'; }
        };
        assertThrows(IOException.class, () -> new LineReader(endless).read());
    }

    /** A pause in the middle of a line (the socket's read timeout) must not lose its first half. */
    @Test public void timeoutKeepsTheFirstHalf() throws Exception {
        InputStream in = new InputStream() {
            int step;
            @Override public int read() { throw new UnsupportedOperationException(); }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                String s = step == 0 ? "A>B:first" : step == 2 ? " second\n" : null;
                step++;
                if (step == 2) throw new SocketTimeoutException();
                if (s == null) return -1;
                System.arraycopy(s.getBytes(StandardCharsets.ISO_8859_1), 0, b, off, s.length());
                return s.length();
            }
        };
        LineReader r = new LineReader(in);
        assertThrows(SocketTimeoutException.class, r::read);
        assertEquals("A>B:first second", r.read());
    }
}
