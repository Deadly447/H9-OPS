package io.github.deadly447.h9prog.core;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** A TD-H9 speaking the clone protocol (the Python driver tests' FakeH9, plus a P2 window). */
class SimRadio implements Link {
    final byte[] mem;
    final byte[] ident;
    byte[] p2Window;                       // null = stock firmware (window read gets no answer)
    final Set<Integer> dropReads = new HashSet<>(), refuseWrites = new HashSet<>(), corruptOnce = new HashSet<>(), fakeOnce = new HashSet<>();
    final Map<Integer, Integer> reads = new HashMap<>(), writes = new HashMap<>();
    boolean silent, dropChecksum;
    /** Stock's serial (USB) write op: below 0x2000 it only programs (AND), and writing block 0
     *  first erases 0x0000-0x1FFF; P2 sends 0x2000-0x3FFF to the sector-aware op. */
    boolean serialFlash = true;
    int erases;
    final Set<Integer> failFlashOnce = new HashSet<>();
    int exits;
    private final ByteArrayOutputStream rx = new ByteArrayOutputStream();
    private byte[] out = new byte[0];

    SimRadio(byte[] image) {
        ident = Arrays.copyOf(image, 8);
        mem = new byte[0x4000];
        Arrays.fill(mem, (byte) 0xFF);
        System.arraycopy(image, 8, mem, 0, Image.MEMSIZE);
    }

    @Override public void write(byte[] d) {
        if (silent) return;
        rx.write(d, 0, d.length);
        process();
    }

    @Override public byte[] read(int n, int timeoutMs) {
        int k = Math.min(n, out.length);
        byte[] r = Arrays.copyOf(out, k);
        out = Arrays.copyOfRange(out, k, out.length);
        return r;
    }

    @Override public void clearInput() { out = new byte[0]; }

    @Override public String kind() { return "Sim"; }

    @Override public void close() { }

    private void emit(byte[] d) {
        byte[] n = Arrays.copyOf(out, out.length + d.length);
        System.arraycopy(d, 0, n, out.length, d.length);
        out = n;
    }

    private void process() {
        byte[] b = rx.toByteArray();
        int i = 0;
        while (i < b.length) {
            int c = b[i] & 0xFF;
            if (b.length - i >= 7 && Arrays.equals(Arrays.copyOfRange(b, i, i + 7), Clone.MAGIC)) {
                emit(new byte[]{6}); i += 7;
            } else if (c == 0x02) { emit(ident); i++; }
            else if (c == 0x06) { emit(new byte[]{6}); i++; }
            else if (c == 'E') { exits++; i++; }
            else if (c == 'R') {
                if (b.length - i < 4) break;
                int addr = ((b[i + 1] & 0xFF) << 8) | (b[i + 2] & 0xFF), size = b[i + 3] & 0xFF;
                i += 4;
                reads.merge(addr, 1, Integer::sum);
                if (dropReads.remove(addr)) continue;
                byte[] data;
                if (addr == Clone.P2_WINDOW) {
                    if (p2Window == null) continue;
                    data = p2Window;
                } else data = Arrays.copyOfRange(mem, addr, addr + size);
                if (corruptOnce.remove(addr)) { data = data.clone(); data[5] ^= 0x10; }
                boolean fake = fakeOnce.remove(addr);
                if (fake) { data = data.clone(); data[5] ^= 0x10; data[6] ^= 0x10; data[7] = (byte) (data[7] + 0x20); }
                int sum = 0;
                for (byte x : (addr == Clone.P2_WINDOW || fake ? data : Arrays.copyOfRange(mem, addr, addr + size))) sum += x & 0xFF;
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                o.write('W'); o.write(addr >> 8); o.write(addr); o.write(size);
                o.write(data, 0, data.length);
                if (!dropChecksum) o.write(sum);
                emit(o.toByteArray());
            } else if (c == 'W') {
                if (b.length - i < 4) break;
                int addr = ((b[i + 1] & 0xFF) << 8) | (b[i + 2] & 0xFF), size = b[i + 3] & 0xFF;
                if (b.length - i < 4 + size + 1) break;
                byte[] data = Arrays.copyOfRange(b, i + 4, i + 4 + size);
                i += 5 + size;
                writes.merge(addr, 1, Integer::sum);
                if (refuseWrites.remove(addr)) continue;
                if (failFlashOnce.remove(addr)) { emit(new byte[]{6}); continue; }   // ACKed, not stored
                if (serialFlash && addr == 0) { Arrays.fill(mem, 0, 0x2000, (byte) 0xFF); erases++; }
                if (serialFlash && addr < 0x2000) {
                    for (int k = 0; k < size; k++) mem[addr + k] &= data[k];
                } else {
                    System.arraycopy(data, 0, mem, addr, size);
                }
                emit(new byte[]{6});
            } else throw new AssertionError("unexpected byte " + c);
        }
        byte[] rest = Arrays.copyOfRange(b, i, b.length);
        rx.reset();
        rx.write(rest, 0, rest.length);
    }
}
