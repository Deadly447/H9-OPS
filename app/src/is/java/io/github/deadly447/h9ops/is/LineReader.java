package io.github.deadly447.h9ops.is;

import java.io.IOException;
import java.io.InputStream;

/**
 * Lines from an APRS-IS server, one byte per character. A line longer than {@link #MAX} is thrown
 * away as it arrives, so a bad server can't fill the phone's memory. After a read timeout the part
 * already read is kept and the next call carries on with it.
 */
final class LineReader {
    static final int MAX = 1024;
    /** This much without a line end isn't an APRS-IS server. */
    static final int GIVE_UP = 64 * 1024;

    private final InputStream in;
    private final byte[] buf = new byte[4096];
    private int pos, len;
    private final StringBuilder line = new StringBuilder(256);
    private int length;                                  // of the line so far, thrown away part included

    LineReader(InputStream in) { this.in = in; }

    /** The next line without its end; "" for an empty or overlong one; null when the server closed. */
    String read() throws IOException {
        while (true) {
            if (pos == len) {
                int n = in.read(buf);                    // may throw SocketTimeoutException: state is kept
                if (n < 0) return null;
                pos = 0;
                len = n;
            }
            while (pos < len) {
                int c = buf[pos++] & 0xFF;
                if (c == '\n' || c == '\r') {
                    String s = length > MAX ? "" : line.toString();
                    line.setLength(0);
                    length = 0;
                    return s;
                }
                if (++length <= MAX) line.append((char) c);
                else if (length > GIVE_UP) throw new IOException("not an APRS-IS server");
            }
        }
    }
}
