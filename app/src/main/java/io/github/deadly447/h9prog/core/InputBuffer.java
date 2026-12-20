package io.github.deadly447.h9prog.core;

/** Bytes arriving on another thread (USB reader, Bluetooth notifications), read with a timeout. */
public final class InputBuffer {
    private byte[] buf = new byte[256];
    private int len;

    public synchronized void add(byte[] d, int off, int n) {
        if (len + n > buf.length) {
            byte[] b = new byte[Math.max(buf.length * 2, len + n)];
            System.arraycopy(buf, 0, b, 0, len);
            buf = b;
        }
        System.arraycopy(d, off, buf, len, n);
        len += n;
        notifyAll();
    }

    public synchronized byte[] read(int n, int timeoutMs) throws java.io.InterruptedIOException {
        long end = System.currentTimeMillis() + timeoutMs;
        while (len < n && !woken) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) break;
            try {
                wait(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException();
            }
        }
        int k = Math.min(n, len);
        byte[] r = new byte[k];
        System.arraycopy(buf, 0, r, 0, k);
        System.arraycopy(buf, k, buf, 0, len - k);
        len -= k;
        return r;
    }

    public synchronized void clear() { len = 0; }

    /** Ready for a new connection: empty, and reads wait again. */
    public synchronized void reset() { len = 0; woken = false; }

    /** Ends a waiting read early (the link went away); it returns what it has. */
    public synchronized void wake() {
        woken = true;
        notifyAll();
    }

    private boolean woken;
}
