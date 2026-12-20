package io.github.deadly447.h9prog.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One memory channel, read from and written into an {@link Image} the way the CHIRP TD-H9
 * driver (h9-ops chirp/tdh8.py) does it. Checked byte for byte against that driver by the
 * golden tests. Bits the driver doesn't know are kept when an existing channel is edited.
 */
public final class Channel {
    // Offsets in the image (ident included), from the driver's _memory_format.
    static final int MEM = 0x0008;        // struct memory_obj memory[200], 16 bytes each
    static final int NAMES = 0x0D48;      // char name[8], channel 1 first
    static final int USED = 0x1908;       // lbit used[200], channel 1 = bit 0
    static final int SCAN = 0x1928;       // lbit scanadd[200]
    public static final int NAME_LEN = 8;
    public static final String NAME_CHARS =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789 !@#$%^&*()+-=[]:\";'<>?,./";

    static final byte[] TX_OFF = {0x65, 0x66, 0x66, 0x66};   // what the radio itself writes

    public static final String[] POWER = {"Low", "Mid", "High"};
    public static final String[] PTT_ID = {"Off", "BOT", "EOT", "Both"};
    public static final String[] SCRAMBLE;
    static {
        SCRAMBLE = new String[17];
        SCRAMBLE[0] = "Off";
        for (int i = 1; i <= 16; i++) SCRAMBLE[i] = String.format(Locale.US, "%02d", i);
    }

    public final int number;
    public boolean empty = true;
    public long rxHz;
    /** Transmit frequency; null = receive only (the radio's "TX off"). */
    public Long txHz;
    public Tone txTone = Tone.NONE, rxTone = Tone.NONE;
    public int power = 2;                 // 0 Low, 1 Mid, 2 High
    public boolean narrow, am;
    public String name = "";
    public boolean scan = true;
    public boolean busyLock, hopping;
    public int pttId, scramble;
    /** Offset direction byte as CHIRP's set_memory writes it from its duplex ('' 0, - 1,
     *  + 2); -1 works it out from the frequencies. Set by the CSV import. */
    int offsetDir = -1;

    public Channel(int number) {
        if (number < 1 || number > Image.CHANNELS) throw new IllegalArgumentException("channel " + number);
        this.number = number;
    }

    static int memOff(int n) { return MEM + 16 * n; }

    public static Channel read(Image img, int n) {
        byte[] b = img.bytes();
        Channel c = new Channel(n);
        int o = memOff(n);
        if ((b[o] & 0xFF) == 0xFF) return c;
        c.rxHz = Bcd.get(b, o, 4) * 10;
        if (c.rxHz == 0) return c;
        c.empty = false;
        if (isTxOff(b, o + 4)) c.txHz = null;
        else c.txHz = Bcd.get(b, o + 4, 4) * 10;
        c.rxTone = Tone.decode(b, o + 8);
        c.txTone = Tone.decode(b, o + 10);
        c.scramble = b[o + 12] & 0xFF;
        int f1 = b[o + 13] & 0xFF, f2 = b[o + 14] & 0xFF, f3 = b[o + 15] & 0xFF;
        c.pttId = f1 >> 6;
        c.hopping = (f1 & 0x20) != 0;
        c.busyLock = (f1 & 0x04) != 0;
        c.power = (f2 >> 4) & 3;
        if (c.power > 2) c.power = 0;          // as the driver: an invalid level shows Low
        c.narrow = (f2 & 0x08) != 0;
        c.am = (f3 & 0x01) != 0;
        c.name = readName(b, n);
        c.scan = bit(b, SCAN, n - 1);
        return c;
    }

    static boolean isTxOff(byte[] b, int o) {
        boolean marker = true, ff = true;
        for (int i = 0; i < 4; i++) {
            if (b[o + i] != TX_OFF[i]) marker = false;
            if (b[o + i] != (byte) 0xFF) ff = false;
        }
        return marker || ff;
    }

    static String readName(byte[] b, int n) {
        int o = NAMES + NAME_LEN * (n - 1);
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < NAME_LEN; i++) {
            int x = b[o + i] & 0xFF;
            s.append(x == 0 || x == 0xFF ? '\0' : (char) x);
        }
        String t = s.toString();
        // the driver: strip('\x00\xff').rstrip()
        int a = 0, z = t.length();
        while (a < z && t.charAt(a) == '\0') a++;
        while (z > a && (t.charAt(z - 1) == '\0' || Character.isWhitespace(t.charAt(z - 1)))) z--;
        return t.substring(a, z);
    }

    static boolean bit(byte[] b, int base, int i) {
        return (b[base + i / 8] & (1 << (i % 8))) != 0;
    }

    static void setBit(byte[] b, int base, int i, boolean on) {
        if (on) b[base + i / 8] |= (byte) (1 << (i % 8));
        else b[base + i / 8] &= (byte) ~(1 << (i % 8));
    }

    /** Writes this channel into the image (the driver's set_memory). */
    public void write(Image img) { write(img, false); }

    /** As {@link #write(Image)}; fresh clears the bits the driver doesn't know, as the
     *  driver does for a channel CHIRP imports. */
    public void write(Image img, boolean fresh) {
        byte[] b = img.bytes();
        int o = memOff(number);
        setBit(b, USED, number - 1, !empty);
        if (empty) {
            for (int i = 0; i < 16; i++) b[o + i] = (byte) 0xFF;
            return;
        }
        boolean wasEmpty = (b[o] & 0xFF) == 0xFF;
        byte[] m = new byte[16];
        if (!wasEmpty && !fresh) System.arraycopy(b, o, m, 0, 16);   // keep bits the driver doesn't know
        Bcd.put(m, 0, 4, rxHz / 10);
        Long tx = txHz;
        if (img.model().receiveOnly(rxHz)) tx = null;              // receive-only band
        if (tx == null) System.arraycopy(TX_OFF, 0, m, 4, 4);
        else Bcd.put(m, 4, 4, tx / 10);
        rxTone.encode(m, 8);
        txTone.encode(m, 10);
        m[12] = (byte) scramble;
        String d = duplex();
        int dir = offsetDir >= 0 ? offsetDir : d.equals("-") ? 1 : d.equals("+") ? 2 : 0;
        m[13] = (byte) ((m[13] & 0x1B) | (pttId << 6) | (hopping ? 0x20 : 0) | (busyLock ? 0x04 : 0));
        m[14] = (byte) ((m[14] & 0xC4) | (power << 4) | (narrow ? 0x08 : 0) | dir);
        m[15] = (byte) ((m[15] & 0xFE) | (am ? 1 : 0));
        System.arraycopy(m, 0, b, o, 16);
        byte[] nm = new byte[NAME_LEN];
        byte[] src = name.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(src, 0, nm, 0, Math.min(src.length, NAME_LEN));
        System.arraycopy(nm, 0, b, NAMES + NAME_LEN * (number - 1), NAME_LEN);
        setBit(b, SCAN, number - 1, scan);
    }

    static boolean inBand(long hz, long[][] bands) {
        for (long[] r : bands) if (hz >= r[0] && hz <= r[1]) return true;
        return false;
    }

    /** "", "+", "-", "split" or "off", as CHIRP shows it. */
    public String duplex() {
        if (txHz == null) return "off";
        long off = txHz - rxHz;
        if (off == 0) return "";
        if (isSplit(rxHz, txHz)) return "split";
        return off < 0 ? "-" : "+";
    }

    /** chirp_common.is_split over the driver's valid bands (transmit + receive). */
    static boolean isSplit(long a, long b) {
        for (long[][] set : new long[][][]{Image.Model.NORMAL.txBands, Image.Model.NORMAL.rxBands})
            for (long[] r : set) if (a >= r[0] && a <= r[1] && b >= r[0] && b <= r[1]) return false;
        return true;
    }

    public String mode() { return (narrow ? "N" : "") + (am ? "AM" : "FM"); }

    /** Problems that would stop this channel working; empty when it's fine. */
    public List<String> problems(Image.Model model) {
        List<String> p = new ArrayList<>();
        if (empty) return p;
        if (!model.valid(rxHz))
            p.add("Receive frequency is outside the radio's range");
        else if (!onStep(rxHz))
            p.add("Receive frequency isn't on a 2.5 or 6.25 kHz step");
        if (txHz != null && !txHz.equals(rxHz) && !model.receiveOnly(rxHz) && !model.valid(txHz))
            p.add("Transmit frequency is outside the radio's range");
        for (char ch : name.toCharArray())
            if (NAME_CHARS.indexOf(ch) < 0) { p.add("Name has a character the radio can't show"); break; }
        if (name.length() > NAME_LEN) p.add("Name is longer than 8 characters");
        if (model == Image.Model.GMRS && number <= 54) {
            if (!isGmrs(rxHz)) p.add("Channels 1-54 must be GMRS frequencies on the GMRS radio");
            String d = duplex();
            if (!(d.isEmpty() || d.equals("off") || (d.equals("+") && txHz - rxHz == 5_000_000L)))
                p.add("Channels 1-54 must be simplex or +5 MHz on the GMRS radio");
        }
        return p;
    }

    static final long[] GMRS = {462550000, 462562500, 462575000, 462587500, 462600000, 462612500,
            462625000, 462637500, 462650000, 462662500, 462675000, 462687500, 462700000, 462712500,
            462725000, 467562500, 467587500, 467612500, 467637500, 467662500, 467687500, 467712500};

    /** CHIRP's required_step over the driver's steps (2.5 ... 50 kHz). */
    static boolean onStep(long hz) { return hz % 2500 == 0 || hz % 6250 == 0; }

    static boolean isGmrs(long hz) {
        for (long f : GMRS) if (f == hz) return true;
        return false;
    }
}
