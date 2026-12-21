package io.github.deadly447.h9prog.core;

import java.io.IOException;
import java.util.Arrays;

/**
 * The TD-H9 clone protocol, as the CHIRP driver speaks it (h9-ops chirp/tdh8.py): magic, ident,
 * then 32-byte blocks read with 'R' and written with 'W', and 'E' to leave programming mode.
 * Same bytes over USB and Bluetooth; only the {@link Link} differs.
 */
public final class Clone {
    public interface Progress { void at(int done, int total, String what); }

    /** The H3/H9 magic (TD_H3 in the driver). */
    static final byte[] MAGIC = {0x50, 0x56, 0x4F, 0x4A, 0x48, 0x5C, 0x14};
    static final byte ACK = 0x06;
    static final int BLOCK = 0x20;
    static final int TIMEOUT_MS = 500;      // the driver's TIMEOUT
    static final int MAGIC_TRIES = 8;
    static final int BLOCK_TRIES = 8;
    /** Retries wait up to this many timeouts (and quiet spells), no longer. */
    static final int BACKOFF_MAX = 4;
    /** The two ranges the driver uploads; 0x1F80-0x2FFF is never written. */
    static final int[][] UPLOAD = {{0x0000, 0x1F80}, {0x3000, 0x3140}};
    static final int P2_WINDOW = 0x3F00;

    private final Link link;
    private int timeoutMs = TIMEOUT_MS;

    public Clone(Link link) { this.link = link; }

    private Trace trace = Trace.NONE;

    /** Reports retries and their reasons (an app's developer log). */
    public Clone trace(Trace t) { this.trace = t == null ? Trace.NONE : t; return this; }

    /** Longer waits for a slow link (Bluetooth). */
    public Clone timeout(int ms) { this.timeoutMs = ms; return this; }

    /** Puts the radio in programming mode; returns its 8-byte ident. A step of the handshake
     *  that goes wrong (a lost packet) ends the attempt with 'E' and starts it again. */
    public byte[] enter() throws IOException {
        boolean heard = false;
        RadioException last = null;
        for (int i = 0; i < MAGIC_TRIES; i++) {
            drain();          // a late answer from before (an 'E' ACK, an old block) must not count
            link.write(MAGIC);
            byte[] a = link.read(1, timeoutMs * Math.min(i + 1, BACKOFF_MAX));
            if (a.length > 0) heard = true;
            if (a.length != 1 || a[0] != ACK) {
                trace.note("handshake " + (i + 1) + ": " + (a.length == 0 ? "no answer to the magic"
                        : String.format("answer 0x%02X, not OK", a[0] & 0xFF)));
                continue;
            }
            link.write(new byte[]{0x02});
            byte[] id = readIdent(timeoutMs * Math.min(i + 1, BACKOFF_MAX));
            if (id.length != 8) {
                last = new RadioException("The radio's ident was " + id.length + " bytes, not 8");
                trace.note("handshake " + (i + 1) + ": " + last.getMessage());
                exit();
                continue;
            }
            if (!(id[0] == 'T' && id[1] == 'D' && id[2] == 'H' && id[3] == '9')) {
                last = new RadioException("This isn't a TD-H9 (it says "
                        + new String(id, 0, 4, java.nio.charset.StandardCharsets.ISO_8859_1) + ")");
                trace.note("handshake " + (i + 1) + ": " + last.getMessage());
                exit();
                continue;
            }
            link.write(new byte[]{ACK});
            byte[] a2 = link.read(1, timeoutMs * Math.min(i + 1, BACKOFF_MAX));
            if (a2.length != 1 || a2[0] != ACK) {
                last = new RadioException("The radio didn't accept programming mode");
                trace.note("handshake " + (i + 1) + ": no OK after the ident");
                exit();
                continue;
            }
            drain();          // a late duplicate ACK (see readIdent) mustn't meet the first block
            trace.note("programming mode: ident " + hex(id) + (i > 0 ? " after " + (i + 1) + " tries" : ""));
            return id;
        }
        if (last != null) throw last;
        throw new RadioException(heard ? "The radio answered, but not with OK"
                : "No answer from the radio", !heard);
    }

    /**
     * The 8-byte ident, skipping ACKs in front of it. The radio is busy for a moment after 'E'
     * (seen 2026-12-20 over Bluetooth): the next session's magic isn't answered in time, the app
     * sends it again, and both ACKs come, the second one just ahead of the ident ("it says TDH").
     * An ident starts with 'T', never 0x06.
     */
    byte[] readIdent(int waitMs) throws IOException {
        long end = System.currentTimeMillis() + waitMs;
        byte[] id = new byte[8];
        int n = 0;
        while (n < 8) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) break;
            byte[] b = link.read(1, (int) left);
            if (b.length == 0) break;
            if (n == 0 && b[0] == ACK) continue;
            id[n++] = b[0];
        }
        return Arrays.copyOf(id, n);
    }

    /** Leaves programming mode. The radio answers 'E' with an ACK: wait for it here, so a slow
     *  one can't be taken for the next session's answer to the magic. */
    public void exit() {
        try {
            link.write(new byte[]{'E'});
            link.read(1, timeoutMs);
        } catch (IOException ignored) {
        }
    }

    /** Throws away whatever is still arriving, until the link has been quiet for a while
     *  (late or split answers after a retry), at most a few timeouts long. */
    void drain() throws IOException { drain(1); }

    /** attempt = 1, 2, ...: after repeated failures, wait for a longer quiet spell (a run of late
     *  fragments can otherwise land just after a short one and spoil the retry too). */
    void drain(int attempt) throws IOException {
        attempt = Math.min(attempt, BACKOFF_MAX);
        long end = System.currentTimeMillis() + 4L * timeoutMs * attempt;
        int quiet = Math.max(30, timeoutMs * attempt / 3);
        while (System.currentTimeMillis() < end) {
            if (link.read(4096, quiet).length == 0) return;
        }
    }

    byte[] readBlock(int addr, int size) throws IOException { return readBlock(addr, size, 1); }

    /** try = 1, 2, ...: each retry waits longer, so a stalled link (Bluetooth delivers in
     *  order, so one slow packet holds up the rest) is waited out instead of given up on. */
    byte[] readBlock(int addr, int size, int attempt) throws IOException {
        byte[] cmd = {'R', (byte) (addr >> 8), (byte) addr, (byte) size};
        link.write(cmd);
        byte[] r = link.read(5 + size, timeoutMs * Math.min(attempt, BACKOFF_MAX));
        // The radio already answered the handshake, so a missing answer is a lost packet
        // (it happens over Bluetooth), not a dead radio: retried like any other block, block 0
        // included (CHIRP gives up there).
        if (r.length == 0) throw new RadioException(String.format("No answer for block 0x%04X", addr));
        if (r.length < 4 || r[0] != 'W' || r[1] != cmd[1] || r[2] != cmd[2] || r[3] != cmd[3])
            throw new RadioException(String.format("Wrong answer for block 0x%04X", addr));
        if (r.length < 5 + size)
            throw new RadioException(String.format("Short answer for block 0x%04X (%d of %d bytes)",
                    addr, r.length, 5 + size));
        // The radio always sends the byte-sum of the data. Checking it catches an answer pieced
        // together from a late fragment of an earlier one and the start of the next (the header
        // alone can match); CHIRP doesn't check it, and a dropped checksum is asked for again.
        int sum = 0;
        for (int i = 4; i < 4 + size; i++) sum += r[i] & 0xFF;
        if ((byte) sum != r[4 + size])
            throw new RadioException(String.format("Bad checksum for block 0x%04X", addr));
        // One command is out at a time, so nothing should follow the answer. Bytes already
        // waiting mean the frames were out of step (a late fragment in front of this answer).
        if (link.read(64, 0).length > 0)
            throw new RadioException(String.format("Out of step at block 0x%04X", addr));
        return Arrays.copyOfRange(r, 4, 4 + size);
    }

    /**
     * Reads a block, retrying after problems. A block that needed a retry is read once more and
     * must match: after a lost or late packet, a late fragment of the earlier answer can land in
     * front of the new one, and the 1-byte checksum lets 1 such mix in 256 through.
     */
    byte[] readBlockRetry(int addr, int size) throws IOException {
        int limit = BLOCK_TRIES + 4;        // room for the confirming reads
        java.util.List<byte[]> good = new java.util.ArrayList<>();
        for (int t = 1; t <= limit; t++) {
            byte[] b;
            try {
                b = readBlock(addr, size, t);
            } catch (RadioException e) {
                trace.note("read try " + t + ": " + e.getMessage());
                if (e.silent || t == limit) throw e;
                drain(t);
                continue;
            }
            if (t == 1) return b;                        // clean first time
            // after a retry: any two good reads that agree (errors in between don't matter)
            for (byte[] g : good) if (Arrays.equals(g, b)) return b;
            good.add(b);
        }
        throw new RadioException(String.format("Block 0x%04X: no two reads agreed", addr));
    }

    void writeBlock(int addr, byte[] data) throws IOException { writeBlock(addr, data, 1); }

    void writeBlock(int addr, byte[] data, int attempt) throws IOException {
        byte[] f = new byte[4 + data.length + 1];
        f[0] = 'W';
        f[1] = (byte) (addr >> 8);
        f[2] = (byte) addr;
        f[3] = (byte) data.length;
        System.arraycopy(data, 0, f, 4, data.length);
        int sum = 0;
        for (byte x : data) sum += x & 0xFF;
        f[f.length - 1] = (byte) sum;
        link.write(f);
        byte[] a = link.read(1, timeoutMs * Math.min(attempt, BACKOFF_MAX));
        if (a.length != 1 || a[0] != ACK)
            throw new RadioException(String.format("The radio didn't accept block 0x%04X", addr));
    }

    void writeBlockRetry(int addr, byte[] data) throws IOException {
        // Writing the same bytes again is harmless, so a lost OK is just sent again.
        for (int t = 1; ; t++) {
            try {
                writeBlock(addr, data, t);
                return;
            } catch (RadioException e) {
                trace.note("write try " + t + ": " + e.getMessage());
                if (t == BLOCK_TRIES) throw e;
                drain(t);
            }
        }
    }

    /** Reads the whole radio, plus the P2 window when the firmware has one. */
    public Image download(Progress p) throws IOException {
        byte[] ident = enter();
        try {
            int total = Image.MEMSIZE / BLOCK + 1;
            byte[] out = new byte[Image.IDENT_LEN + Image.MEMSIZE + Image.P2_LEN];
            System.arraycopy(ident, 0, out, 0, Image.IDENT_LEN);
            for (int a = 0; a < Image.MEMSIZE; a += BLOCK) {
                byte[] blk = readBlockRetry(a, BLOCK);
                System.arraycopy(blk, 0, out, Image.IDENT_LEN + a, BLOCK);
                if (p != null) p.at(a / BLOCK, total, "Reading");
            }
            // The P2 settings window. Over USB, stock (and P2.0) firmware doesn't answer it at
            // all: two tries, so a stock radio isn't kept waiting through every backoff. Over
            // Bluetooth only P2.5 answers anything, so the window is there: retried like any
            // block, or lost answers would quietly leave the P2 settings out of the read.
            byte[] win = null;
            if ("Bluetooth".equals(link.kind())) {
                win = readBlockRetry(P2_WINDOW, BLOCK);
            } else {
                for (int t = 1; t <= 2 && win == null; t++) {
                    try {
                        win = readBlock(P2_WINDOW, BLOCK, t);
                    } catch (RadioException e) {
                        drain(t);
                    }
                }
            }
            if (p != null) p.at(total, total, "Done");
            if (win != null && win[0] == 'P' && win[1] == '2' && win[2] == 0x01) {
                System.arraycopy(win, 0, out, Image.IDENT_LEN + Image.MEMSIZE, BLOCK);
                return new Image(out);
            }
            return new Image(Arrays.copyOf(out, Image.IDENT_LEN + Image.MEMSIZE));
        } finally {
            exit();
        }
    }

    /** Below this, a write over USB (stock's serial write op) only programs, never erases. */
    static final int SERIAL_PROGRAM_ONLY = 0x2000;
    /** Erased with the rest of 0x0000-0x1FFF when block 0 is written over USB, but not in
     *  CHIRP's write ranges: written back as read, so the erase doesn't lose it. */
    static final int[] SERIAL_ERASE_TAIL = {0x1F80, 0x2000};

    /**
     * The blocks to send to make the radio (as read: {@code before}) hold {@code img}.
     * <ul>
     * <li>Bluetooth (P2.5): just the blocks that differ. Each one makes stock read, erase and
     *     rewrite its 4 KB flash sector, so writing everything erases each sector ~128 times.</li>
     * <li>USB: stock programs blocks below 0x2000 without erasing (bits only go 1 -> 0), and erases
     *     0x0000-0x1FFF only when block 0 is written. So any change down there means writing the
     *     whole range from block 0 again, 0x1F80-0x1FFF included; 0x3000 and up (P2: written with
     *     Bluetooth's sector-aware op) just the blocks that differ.</li>
     * </ul>
     */
    public static java.util.List<Integer> plan(Image img, Image before, boolean usb) {
        java.util.List<Integer> changed = differences(img, before);
        if (!usb) return changed;
        java.util.List<Integer> out = new java.util.ArrayList<>();
        boolean low = false;
        for (int a : changed) if (a < SERIAL_PROGRAM_ONLY) low = true;
        if (low) {
            for (int a = 0; a < SERIAL_PROGRAM_ONLY; a += BLOCK) out.add(a);
        }
        for (int a : changed) if (a >= SERIAL_PROGRAM_ONLY) out.add(a);
        return out;
    }

    /** img with 0x1F80-0x1FFF taken from the radio as read, for {@link #plan}'s USB rewrite. */
    public static Image withEraseTail(Image img, Image before) {
        Image out = img.copy();
        int o = Image.IDENT_LEN + SERIAL_ERASE_TAIL[0], n = SERIAL_ERASE_TAIL[1] - SERIAL_ERASE_TAIL[0];
        System.arraycopy(before.bytes(), o, out.bytes(), o, n);
        return out;
    }

    /** Blocks (of the ranges written) where the radio's read-back differs from the image. */
    public static java.util.List<Integer> differences(Image want, Image got) {
        java.util.List<Integer> bad = new java.util.ArrayList<>();
        byte[] a = want.bytes(), b = got.bytes();
        for (int[] r : UPLOAD)
            for (int addr = r[0]; addr < r[1]; addr += BLOCK) {
                int o = Image.IDENT_LEN + addr;
                if (!Arrays.equals(Arrays.copyOfRange(a, o, o + BLOCK), Arrays.copyOfRange(b, o, o + BLOCK)))
                    bad.add(addr);
            }
        return bad;
    }

    /**
     * Writes the P2 settings window (block 0x3F00) and reads it back; returns what the radio
     * then holds. Over USB P2 routes it to its settings; over Bluetooth only P2.6 does (P2.5
     * would store it as plain flash at 0x3F00), so callers check first.
     */
    public byte[] writeWindow(byte[] block) throws IOException {
        enter();
        try {
            writeBlockRetry(P2_WINDOW, block);
        } finally {
            exit();
        }
        enter();
        try {
            return readBlockRetry(P2_WINDOW, BLOCK);
        } finally {
            exit();
        }
    }

    /** Writes just these blocks of the image (rewriting what a check found wrong). */
    public void writeBlocks(Image img, java.util.List<Integer> addrs, Progress p) throws IOException {
        byte[] ident = enter();
        try {
            if (!Arrays.equals(ident, img.ident()))
                throw new RadioException("This image is for a different TD-H9 model");
            byte[] b = img.bytes();
            int done = 0;
            for (int a : addrs) {
                writeBlockRetry(a, Arrays.copyOfRange(b, Image.IDENT_LEN + a, Image.IDENT_LEN + a + BLOCK));
                if (p != null) p.at(++done, addrs.size(), "Rewriting");
            }
        } finally {
            exit();
        }
    }

    /**
     * Writes the image back, only to a radio of the same model. The P2 window is left alone
     * (this version doesn't edit P2 settings), as CHIRP leaves it when they don't change.
     */
    public void upload(Image img, Progress p) throws IOException {
        byte[] ident = enter();
        try {
            if (!Arrays.equals(ident, img.ident()))
                throw new RadioException("This image is for a different TD-H9 model");
            int total = 0;
            for (int[] r : UPLOAD) total += (r[1] - r[0]) / BLOCK;
            int done = 0;
            byte[] b = img.bytes();
            for (int[] r : UPLOAD) {
                for (int a = r[0]; a < r[1]; a += BLOCK) {
                    writeBlockRetry(a, Arrays.copyOfRange(b, Image.IDENT_LEN + a, Image.IDENT_LEN + a + BLOCK));
                    if (p != null) p.at(++done, total, "Writing");
                }
            }
        } finally {
            exit();
        }
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02X", x & 0xFF));
        return s.toString();
    }
}
