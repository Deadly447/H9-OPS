package io.github.deadly447.h9prog.core;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/**
 * A TD-H9 memory image, laid out exactly as CHIRP keeps it: the radio's 8-byte ident, then
 * radio memory 0x0000-0x313F, then (P2.1 and later firmware) the 32-byte P2 settings window.
 * Saved as a CHIRP .img, so a backup made here opens in desktop CHIRP and the other way round.
 */
public final class Image {
    public static final int MEMSIZE = 0x3140;
    public static final int IDENT_LEN = 8;
    public static final int P2_LEN = 0x20;
    public static final int CHANNELS = 199;          // 1-199; CHIRP's memory_bounds

    static final byte[] CHIRP_MAGIC = {0x00, (byte) 0xFF, 'c', 'h', 'i', 'r', 'p', (byte) 0xEE,
            'i', 'm', 'g', 0x00, 0x01};
    static final byte[] P2_HEAD = {'P', '2', 0x01};

    private final byte[] data;

    public Image(byte[] data) {
        if (data.length != IDENT_LEN + MEMSIZE && data.length != IDENT_LEN + MEMSIZE + P2_LEN)
            throw new IllegalArgumentException("Not a TD-H9 image (" + data.length + " bytes)");
        if (!(data[0] == 'T' && data[1] == 'D' && data[2] == 'H' && data[3] == '9'))
            throw new IllegalArgumentException("Not a TD-H9 image (ident "
                    + new String(data, 0, 4, StandardCharsets.ISO_8859_1) + ")");
        this.data = data;
    }

    /** The bytes, ident first (shared, not copied: edits go straight in). */
    public byte[] bytes() { return data; }

    public Image copy() { return new Image(data.clone()); }

    public byte[] ident() { return Arrays.copyOf(data, IDENT_LEN); }

    public enum Model {
        // Bands as the CHIRP driver's models have them (_txbands, _rxbands; Hz, inclusive).
        NORMAL("TD-H9", "TDH9",
                new long[][]{{136_000_000L, 174_000_000L}, {200_000_000L, 600_000_000L}},
                new long[][]{{18_000_000L, 107_999_000L}, {108_000_000L, 135_999_999L},
                        {220_000_000L, 399_998_750L}}),
        HAM("TD-H9-HAM", "TDH9_HAM",
                new long[][]{{144_000_000L, 149_000_000L}, {420_000_000L, 451_000_000L}},
                new long[][]{{18_000_000L, 107_999_000L}, {108_000_000L, 136_000_000L},
                        {149_990_000L, 419_990_000L}, {451_000_000L, 600_000_000L}}),
        GMRS("TD-H9-GMRS", "TDH9_GMRS",
                new long[][]{{136_000_000L, 175_000_000L}, {400_000_000L, 521_000_000L}},
                new long[][]{{18_000_000L, 107_999_000L}, {108_000_000L, 135_999_999L},
                        {220_000_000L, 399_998_750L}});
        public final String model, rclass;
        /** Where it transmits, and where it only receives. */
        public final long[][] txBands, rxBands;
        Model(String model, String rclass, long[][] tx, long[][] rx) {
            this.model = model; this.rclass = rclass; this.txBands = tx; this.rxBands = rx;
        }

        /** CHIRP's validate_memory: lo <= hz < hi in any band. */
        public boolean valid(long hz) {
            for (long[][] set : new long[][][]{txBands, rxBands})
                for (long[] r : set) if (hz >= r[0] && hz < r[1]) return true;
            return false;
        }

        /** The driver's set_memory: a receive band it doesn't transmit in (inclusive). */
        public boolean receiveOnly(long hz) {
            return Channel.inBand(hz, rxBands) && !Channel.inBand(hz, txBands);
        }
    }

    /** The last ident byte: 'N' normal, 'H' ham, 'G' GMRS (as the CHIRP driver's models). */
    public Model model() {
        switch (data[7]) {
            case 'H': return Model.HAM;
            case 'G': return Model.GMRS;
            default: return Model.NORMAL;
        }
    }

    public boolean hasP2() {
        int o = IDENT_LEN + MEMSIZE;
        return data.length == o + P2_LEN && data[o] == P2_HEAD[0] && data[o + 1] == P2_HEAD[1]
                && data[o + 2] == P2_HEAD[2];
    }

    /** As a CHIRP .img: the bytes, CHIRP's marker, then base64 JSON naming the radio. */
    public byte[] toImg(String appVersion) {
        Model m = model();
        String json = "{\"rclass\": \"" + m.rclass + "\", \"vendor\": \"TIDRADIO\", \"model\": \""
                + m.model + "\", \"variant\": \"\", \"h9programmer\": \"" + appVersion + "\"}";
        byte[] meta = Base64.getEncoder().encode(json.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[data.length + CHIRP_MAGIC.length + meta.length];
        System.arraycopy(data, 0, out, 0, data.length);
        System.arraycopy(CHIRP_MAGIC, 0, out, data.length, CHIRP_MAGIC.length);
        System.arraycopy(meta, 0, out, data.length + CHIRP_MAGIC.length, meta.length);
        return out;
    }

    /** Reads a CHIRP .img (with or without CHIRP's metadata). */
    public static Image fromImg(byte[] file) {
        int end = indexOf(file, CHIRP_MAGIC);
        return new Image(Arrays.copyOf(file, end < 0 ? file.length : end));
    }

    static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }
}
