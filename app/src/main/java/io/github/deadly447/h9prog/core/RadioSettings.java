package io.github.deadly447.h9prog.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The radio's settings (menus, APRS, GPS, DTMF, buttons, ...), as the CHIRP TD-H9 driver
 * has them. The table (settings.txt) is measured from the driver by tools/gen_settings.py:
 * for each option, the bits it writes and how every bit pattern reads back. A value the
 * driver wouldn't show (the radio holds something that isn't an option) reads as unknown
 * and is left exactly as the radio has it unless it's changed here.
 *
 * Changes go into an {@link Image}; nothing reaches the radio until it's written.
 */
public final class RadioSettings {
    private RadioSettings() {}

    public enum Kind { CHOICE, INT, STR, DTMF, LATLON, ALT, MHZ }

    public static final class Setting {
        public final Kind kind;
        public final String name, label, group, doc;
        // choice
        int[][] bits;
        String[] opts, alt;
        int[] write, read;
        // int: codec u8 / ul16 / u16
        String codec;
        int offset;
        public int min, max;
        // str
        String reader, charset;
        int len, pad;
        public int minLen, maxLen;
        // mhz (band limits): default in tenths of a MHz, the other end of the band
        int fallback;
        Setting partner;

        Setting(Kind kind, String name, String label, String group, String doc) {
            this.kind = kind; this.name = name; this.label = label; this.group = group; this.doc = doc;
        }

        /** The options as the radio shows them now (the APRS icon list follows the table). */
        public String[] options(Image img) {
            if (alt != null && (img.bytes()[SSID_SYMBOL] & 0xFF) == 0x5C) return alt.clone();
            return opts.clone();
        }

        /** Option index the driver shows; -1 if the radio holds something else. */
        public int choice(Image img) {
            int p = 0;
            byte[] b = img.bytes();
            for (int k = 0; k < bits.length; k++)
                if ((b[bits[k][0]] >> bits[k][1] & 1) != 0) p |= 1 << k;
            return read[p];
        }

        public void setChoice(Image img, int option) {
            int p = write[option];
            byte[] b = img.bytes();
            for (int k = 0; k < bits.length; k++) {
                int i = bits[k][0], bit = 1 << bits[k][1];
                if ((p >> k & 1) != 0) b[i] |= (byte) bit;
                else b[i] &= (byte) ~bit;
            }
        }

        /** The number stored; null if it's outside min..max (the driver shows a stand-in). */
        public Integer intValue(Image img) {
            byte[] b = img.bytes();
            int v;
            switch (codec) {
                case "u8": v = b[offset] & 0xFF; break;
                case "ul16": v = (b[offset] & 0xFF) | (b[offset + 1] & 0xFF) << 8; break;
                default: v = (b[offset] & 0xFF) << 8 | (b[offset + 1] & 0xFF); break;
            }
            return v >= min && v <= max ? v : null;
        }

        public void setInt(Image img, int v) {
            if (v < min || v > max) throw new IllegalArgumentException(label + " is " + min + "-" + max);
            byte[] b = img.bytes();
            switch (codec) {
                case "u8": b[offset] = (byte) v; break;
                case "ul16": b[offset] = (byte) v; b[offset + 1] = (byte) (v >> 8); break;
                default: b[offset] = (byte) (v >> 8); b[offset + 1] = (byte) v; break;
            }
        }

        /** STR and DTMF: the text the driver shows (trailing padding dropped); null if unknown. */
        public String text(Image img) {
            if (kind == Kind.DTMF) return Dtmf.read(this, img);
            byte[] b = img.bytes();
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < len; i++) s.append((char) (b[offset + i] & 0xFF));
            String t = s.toString();
            if (reader.equals("mdcid")) {                       // P2.4: u16, 0xFFFF never set = 0001
                int v = (b[offset] & 0xFF) << 8 | (b[offset + 1] & 0xFF);
                return String.format(Locale.US, "%04X", v == 0xFFFF ? 1 : v);
            }
            if (reader.equals("filter")) {                      // _filter: odd characters as spaces
                StringBuilder f = new StringBuilder();
                for (char c : t.toCharArray()) f.append(Channel.NAME_CHARS.indexOf(c) >= 0 ? c : ' ');
                t = f.toString();
            } else {
                int z = t.length();
                while (z > 0 && t.charAt(z - 1) == '\0') z--;     // rstrip('\x00')
                t = t.substring(0, z);
            }
            if (!validText(t)) return null;
            return rstrip(t);
        }

        boolean validText(String t) {
            if (t.length() < minLen || t.length() > maxLen) return false;
            for (char c : t.toCharArray()) if (charset.indexOf(c) < 0) return false;
            return true;
        }

        /** Why text can't be set; null if it can. */
        public String textProblem(String t) {
            if (t.length() > maxLen) return label + ": at most " + maxLen + " characters";
            if (rstrip(t).length() < minLen) return label + ": at least " + minLen + " character" + (minLen == 1 ? "" : "s");
            for (char c : t.toCharArray())
                if (charset.indexOf(c) < 0) return label + ": the radio can't take \"" + c + "\"";
            return null;
        }

        public void setText(Image img, String t) {
            String why = textProblem(t);
            if (why != null) throw new IllegalArgumentException(why);
            if (kind == Kind.DTMF) { Dtmf.write(this, img, t); return; }
            if (reader.equals("mdcid")) {
                int v = Integer.parseInt(t.trim().isEmpty() ? "0001" : t.trim(), 16);
                img.bytes()[offset] = (byte) (v >> 8);
                img.bytes()[offset + 1] = (byte) v;
                return;
            }
            // get_mem_value: value.rstrip().ljust(maxlength, pad)
            String v = rstrip(t);
            byte[] b = img.bytes();
            for (int i = 0; i < len; i++)
                b[offset + i] = (byte) (i < v.length() ? v.charAt(i) : pad);
        }

        /** LATLON: degrees, negative west / south; null if unknown. ALT: see {@link #altitude}. */
        public Double degrees(Image img) { return GpsFix.degrees(this, img); }

        public void setDegrees(Image img, double v) { GpsFix.setDegrees(this, img, v); }

        /** ALT: in the radio's altitude unit (meters, or feet when it's set to feet). */
        public Integer altitude(Image img) { return GpsFix.altitude(img); }

        public void setAltitude(Image img, int v) { GpsFix.setAltitude(img, v); }

        /** MHZ: the band limit the radio uses, in tenths of a MHz; null when it keeps its
         *  built-in one (first byte 00 or FF; or bytes that aren't BCD in 18.0-600.0 MHz). */
        public Integer tenths(Image img) { return BandLimit.tenths(img.bytes(), offset); }

        /** MHZ: the built-in limit the radio uses when none is stored, in MHz. */
        public double builtIn() { return fallback / 10.0; }

        /** MHZ: stores a limit (18.0-600.0 MHz, 0.1 MHz steps) as 4 BCD digits. A lower limit
         *  must stay below its band's upper one (the stored one, or the built-in). */
        public void setMhz(Image img, double mhz) { BandLimit.set(this, img, mhz); }

        /** Shown value as text, or null when the radio's value is unknown. */
        public String display(Image img) {
            switch (kind) {
                case CHOICE: {
                    int c = choice(img);
                    return c < 0 ? null : options(img)[c];
                }
                case INT: {
                    Integer v = intValue(img);
                    return v == null ? null : String.valueOf(v);
                }
                case LATLON: {
                    Double d = degrees(img);
                    return d == null ? null : String.format(Locale.US, "%.4f", d);
                }
                case ALT: {
                    Integer a = altitude(img);
                    return a == null ? null : String.valueOf(a);
                }
                case MHZ: {
                    Integer t = tenths(img);
                    return t == null ? null : String.format(Locale.US, "%.1f", t / 10.0);
                }
                default: return text(img);
            }
        }
    }

    static final int SSID_SYMBOL = 0x308C;      // aprs.ssidsymbol ('/' primary, '\' alternate)

    static String rstrip(String s) {
        int z = s.length();
        while (z > 0 && Character.isWhitespace(s.charAt(z - 1))) z--;
        return s.substring(0, z);
    }

    // ---- the table -----------------------------------------------------------------

    private static Map<Image.Model, List<Setting>> tables;

    /** Every setting the driver has for this model, in the driver's order. */
    public static synchronized List<Setting> forModel(Image.Model model) {
        if (tables == null) {
            try (InputStream in = RadioSettings.class.getResourceAsStream("settings.txt")) {
                if (in == null) throw new IllegalStateException("settings.txt is missing from the app");
                tables = parse(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return tables.get(model);
    }

    public static Setting find(Image.Model model, String name) {
        for (Setting s : forModel(model)) if (s.name.equals(name)) return s;
        return null;
    }

    static Map<Image.Model, List<Setting>> parse(BufferedReader r) throws IOException {
        Map<Image.Model, List<Setting>> out = new EnumMap<>(Image.Model.class);
        List<Setting> cur = null;
        Setting s = null;
        String line;
        while ((line = r.readLine()) != null) {
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] f = line.split("\t", -1);
            for (int i = 0; i < f.length; i++) f[i] = unesc(f[i]);
            switch (f[0]) {
                case "model":
                    cur = new ArrayList<>();
                    out.put(f[1].equals("H") ? Image.Model.HAM : f[1].equals("G") ? Image.Model.GMRS
                            : Image.Model.NORMAL, cur);
                    break;
                case "bits": {
                    String[] w = f[1].trim().split(" ");
                    s.bits = new int[w.length][];
                    for (int i = 0; i < w.length; i++) {
                        String[] ib = w[i].split(":");
                        s.bits[i] = new int[]{Integer.parseInt(ib[0]), Integer.parseInt(ib[1])};
                    }
                    break;
                }
                case "opts": s.opts = rest(f); break;
                case "opts2": s.alt = rest(f); break;
                case "write": s.write = ints(f[1]); break;
                case "read": s.read = ints(f[1]); break;
                default: {
                    Kind k = Kind.valueOf(f[0].toUpperCase(Locale.US));
                    s = new Setting(k, f[1], f[2], f[3], f[4]);
                    if (k == Kind.INT) {
                        s.codec = f[5];
                        s.offset = Integer.parseInt(f[6]);
                        s.min = Integer.parseInt(f[7]);
                        s.max = Integer.parseInt(f[8]);
                    } else if (k == Kind.STR) {
                        s.reader = f[5];
                        s.offset = Integer.parseInt(f[6]);
                        s.len = Integer.parseInt(f[7]);
                        s.pad = Integer.parseInt(f[8]);
                        s.minLen = Integer.parseInt(f[9]);
                        s.maxLen = Integer.parseInt(f[10]);
                        s.charset = f[11];
                    } else if (k == Kind.DTMF) {
                        Dtmf.layout(s);
                    } else if (k == Kind.MHZ) {
                        s.offset = Integer.parseInt(f[5]);
                        s.fallback = Integer.parseInt(f[6]);
                    }
                    cur.add(s);
                }
            }
        }
        for (Map.Entry<Image.Model, List<Setting>> e : out.entrySet()) {
            for (Setting a : e.getValue())                      // band limits: low <-> high
                if (a.kind == Kind.MHZ)
                    for (Setting b : e.getValue())
                        if (b.kind == Kind.MHZ && b.offset == (BandLimit.lower(a) ? a.offset + 2 : a.offset - 2))
                            a.partner = b;
            e.setValue(Collections.unmodifiableList(e.getValue()));
        }
        return out;
    }

    static String[] rest(String[] f) {
        String[] o = new String[f.length - 1];
        System.arraycopy(f, 1, o, 0, o.length);
        return o;
    }

    static int[] ints(String s) {
        String[] w = s.trim().split(" ");
        int[] o = new int[w.length];
        for (int i = 0; i < w.length; i++) o[i] = Integer.parseInt(w[i]);
        return o;
    }

    static String unesc(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                b.append(n == 'n' ? '\n' : n);
            } else b.append(c);
        }
        return b.toString();
    }

    // ---- P2 firmware settings (the 32-byte window after the image) ----------------------

    static final int P2 = Image.IDENT_LEN + Image.MEMSIZE;

    /** The P2 settings this firmware has (none without the P2 window), as the driver shows them. */
    public static List<Setting> p2(Image img) {
        List<Setting> out = new ArrayList<>();
        if (!img.hasP2()) return out;
        int feat = img.bytes()[P2 + 3] & 0xFF;
        out.add(p2Choice("p2_speed", "Scan Speed", "How fast the radio scans (Menu > Scan > Scan Speed)",
                4, new String[]{"Slow", "Normal", "Fast"}, p -> p <= 2 ? p : 0));
        out.add(p2Choice("p2_mute", "APRS Mute", "Keep APRS packets on channel B out of the speaker while "
                + "APRS is on and APRS RX CH is CH-B (Menu > APRS > APRS Mute)", 5,
                new String[]{"Off", "On"}, p -> p != 0 ? 1 : 0));
        out.add(p2Choice("p2_sqtail", "SQ Tail", "How fast squelch closes after a carrier drops "
                + "(Menu > Analog Set > SQ Tail)", 6,
                new String[]{"Stock", "Short", "Shorter", "Shortest", "Instant"}, p -> p <= 4 ? p : 0));
        out.add(p2Choice("p2_rxfilter", "RX Filter", "Receive filter width on weak signals "
                + "(Menu > Analog Set > RX Filter)", 7, new String[]{"Stock", "Wide", "Wide+"}, p -> p <= 2 ? p : 0));
        if ((feat & 2) != 0) {
            out.add(p2Choice("p2_txbeep", "PTT Beep", "A beep in your own speaker when PTT is pressed, before "
                    + "the radio keys up; not sent on air (Menu > Analog Set > PTT Beep)", 8,
                    new String[]{"Off", "On"}, p -> p == 1 || p == 3 ? 1 : 0));
            out.add(p2Choice("p2_mdc_send", "MDC Send", "Send an MDC-1200 PTT ID at the start of each "
                    + "transmission, at the end, or both (Menu > Analog Set > MDC > Send)", 9,
                    new String[]{"Off", "Start", "End", "Both"}, p -> p <= 3 ? p : 0));
            out.add(p2Choice("p2_mdc_lead", "MDC Lead", "Carrier before the start burst, so the other radio "
                    + "or repeater is listening (Menu > Analog Set > MDC > Lead)", 10,
                    new String[]{"200 ms", "300 ms", "500 ms", "800 ms"}, p -> p <= 3 ? p : 1));
            Setting id = new Setting(Kind.STR, "p2_mdc_id", "MDC ID", "P2 Firmware",
                    "MDC-1200 unit ID, 4 hex digits (the radio menu takes 0000-9999)");
            id.reader = "mdcid";
            id.offset = P2 + 11;
            id.len = 2;
            id.minLen = id.maxLen = 4;
            id.charset = "0123456789ABCDEF";
            out.add(id);
        } else if ((feat & 1) != 0) {
            out.add(p2Choice("p2_txbeep", "TX Beep", "When PTT is pressed. Local: a beep in your speaker "
                    + "before the radio keys up. TX: an MDC-1200 ID burst at the start of each transmission. "
                    + "Both: the two (Menu > Analog Set > TX Beep)", 8,
                    new String[]{"Off", "Local", "TX", "Both"}, p -> p <= 3 ? p : 0));
        }
        return out;
    }

    interface Shown { int of(int raw); }

    static Setting p2Choice(String name, String label, String doc, int at, String[] opts, Shown shown) {
        Setting s = new Setting(Kind.CHOICE, name, label, "P2 Firmware", doc);
        s.bits = new int[8][];
        for (int k = 0; k < 8; k++) s.bits[k] = new int[]{P2 + at, k};
        s.opts = opts;
        s.write = new int[opts.length];
        for (int k = 0; k < opts.length; k++) s.write[k] = k;
        s.read = new int[256];
        for (int p = 0; p < 256; p++) s.read[p] = shown.of(p);
        return s;
    }

    /** The window as it's written (the driver's _p2_block): each value made valid. */
    public static byte[] p2Block(Image img) {
        byte[] b = img.bytes();
        int f = b[P2 + 3] & 0xFF;
        int speed = u(b, 4) <= 2 ? u(b, 4) : 0, mute = u(b, 5) != 0 ? 1 : 0;
        int sq = u(b, 6) <= 4 ? u(b, 6) : 0, rf = u(b, 7) <= 2 ? u(b, 7) : 0;
        int tb = (f & 2) != 0 ? (u(b, 8) == 1 || u(b, 8) == 3 ? 1 : 0)
                : (f & 1) != 0 ? (u(b, 8) <= 3 ? u(b, 8) : 0) : 0xFF;
        byte[] out = new byte[Image.P2_LEN];
        java.util.Arrays.fill(out, (byte) 0xFF);
        out[0] = 'P'; out[1] = '2'; out[2] = 1;
        out[3] = (byte) (f & 3);
        out[4] = (byte) speed; out[5] = (byte) mute; out[6] = (byte) sq; out[7] = (byte) rf; out[8] = (byte) tb;
        if ((f & 2) != 0) {
            int uid = (u(b, 11) << 8) | u(b, 12);
            if (uid == 0xFFFF) uid = 1;
            out[9] = (byte) (u(b, 9) <= 3 ? u(b, 9) : 0);
            out[10] = (byte) (u(b, 10) <= 3 ? u(b, 10) : 1);
            out[11] = (byte) (uid >> 8);
            out[12] = (byte) uid;
        }
        return out;
    }

    /** The window read back after a write holds what was written, in the bytes this firmware
     *  uses (4-7 always, 8 from P2.3, 9-12 from P2.4). */
    public static boolean p2Took(byte[] written, byte[] back) {
        if (back == null || back.length < 13 || back[0] != 'P' || back[1] != '2') return false;
        int f = written[3] & 0xFF;
        int last = (f & 2) != 0 ? 12 : (f & 1) != 0 ? 8 : 7;
        for (int i = 4; i <= last; i++) if (written[i] != back[i]) return false;
        return true;
    }

    /** P2.6: the radio takes the window over Bluetooth too (header byte 3, bit 2). */
    public static boolean p2WindowOverBluetooth(Image img) {
        return img.hasP2() && (img.bytes()[P2 + 3] & 4) != 0;
    }

    static int u(byte[] b, int k) { return b[P2 + k] & 0xFF; }

    // ---- band limits (the driver's get_settings_limits) -----------------------------------

    /** The TD-H9's transmit range limits at image 0x0CC8-0x0CCF (VHF low, VHF high, UHF low,
     *  UHF high), 2 bytes of BCD in tenths of a MHz each. Stock V1.0.38 reads them at power-on,
     *  in Normal mode only; a first byte of 00 or FF keeps its built-in limit. */
    static final class BandLimit {
        static final int MIN = 180, MAX = 6000;

        static boolean lower(Setting s) { return ((s.offset - 0x0CC8) & 2) == 0; }

        static Integer tenths(byte[] b, int at) {
            int hi = b[at] & 0xFF, lo = b[at + 1] & 0xFF;
            if (hi == 0x00 || hi == 0xFF) return null;
            int d0 = hi >> 4, d1 = hi & 15, d2 = lo >> 4, d3 = lo & 15;
            if (d0 > 9 || d1 > 9 || d2 > 9 || d3 > 9) return null;
            int v = d0 * 1000 + d1 * 100 + d2 * 10 + d3;
            return v >= MIN && v <= MAX ? v : null;
        }

        static int used(Setting s, Image img) {
            Integer t = s.tenths(img);
            return t != null ? t : s.fallback;
        }

        static void set(Setting s, Image img, double mhz) {
            long t = Math.round(mhz * 10);
            if (Double.isNaN(mhz) || t < MIN || t > MAX)
                throw new IllegalArgumentException(s.label + ": 18.0 to 600.0 MHz");
            if (Math.abs(mhz * 10 - t) > 1e-6)
                throw new IllegalArgumentException(s.label + ": steps of 0.1 MHz");
            int v = (int) t;
            if (s.tenths(img) != null && s.tenths(img) == v) return;         // already stored
            if (s.partner != null) {
                int o = used(s.partner, img);
                if (lower(s) ? v >= o : v <= o)
                    throw new IllegalArgumentException(lower(s)
                            ? "Must be below the upper limit (" + o / 10.0 + " MHz)"
                            : "Must be above the lower limit (" + o / 10.0 + " MHz)");
            }
            byte[] b = img.bytes();
            b[s.offset] = (byte) ((v / 1000) << 4 | (v / 100) % 10);
            b[s.offset + 1] = (byte) (((v / 10) % 10) << 4 | v % 10);
        }
    }

    // ---- DTMF codes (the driver's decode_dtmf / encode_dtmf, TD-H9 layout) -----------

    static final class Dtmf {
        static final String CODES = "0123456789ABCD*#";        // 0x00-0x0F; 0xFF is a space
        static final String CHARS = "0123456789 *#ABCD";       // DTMF_CHARS

        /** offset, bytes, count byte at the end, 0xFF after the code, padded to max. */
        static void layout(Setting s) {
            s.charset = CHARS;
            s.minLen = 0;
            switch (s.name) {
                case "id.code": s.offset = 0x1828; s.len = 3; s.maxLen = 3; s.reader = "plain"; break;
                case "remote.stun.code": s.offset = 0x1808; s.len = 16; s.maxLen = 15; s.reader = "count"; break;
                case "remote.kill.code": s.offset = 0x1818; s.len = 16; s.maxLen = 15; s.reader = "count"; break;
                case "pttid.bot.code": s.offset = 0x18C8; s.len = 16; s.maxLen = 15; s.reader = "count"; break;
                case "pttid.eot.code": s.offset = 0x18D8; s.len = 16; s.maxLen = 15; s.reader = "count"; break;
                default:
                    if (!s.name.startsWith("dtmf.")) throw new IllegalStateException("DTMF setting " + s.name);
                    int i = Integer.parseInt(s.name.split("\\.")[1]);
                    s.offset = 0x1838 + 16 * i; s.len = 16; s.maxLen = 15; s.reader = "terminated";
            }
        }

        static Character code(int x) {
            if (x == 0xFF) return ' ';
            return x < 16 ? CODES.charAt(x) : null;
        }

        static String read(Setting s, Image img) {
            byte[] b = img.bytes();
            int[] v = new int[s.len];
            for (int i = 0; i < s.len; i++) v[i] = b[s.offset + i] & 0xFF;
            StringBuilder d = new StringBuilder();
            if (s.reader.equals("count")) {
                boolean allFF = true;
                for (int x : v) if (x != 0xFF) allFF = false;
                if (allFF) return "";
                for (int i = 0; i < v[v.length - 1]; i++) {
                    Character c = i < v.length ? code(v[i]) : null;
                    if (c == null) d.setLength(0);
                    else d.append(c);
                }
            } else {
                for (int x : v) {
                    if (x == 0xFF) break;
                    Character c = code(x);
                    if (c == null) d.setLength(0);
                    else d.append(c);
                }
            }
            String t = d.toString();
            return t.length() > s.maxLen ? null : rstrip(t);
        }

        static void write(Setting s, Image img, String t) {
            // the value as the driver holds it: padded to max length except the ID code
            int n = s.reader.equals("plain") ? 3 : s.maxLen;
            StringBuilder v = new StringBuilder(t);
            while (v.length() < n) v.append(' ');
            int[] out = new int[n];
            int count = 0;
            for (int i = 0; i < n; i++) out[i] = 0xFF;
            for (int i = 0; i < n; i++) {
                char c = v.charAt(i);
                if (c == ' ') break;
                out[i] = c == '*' ? 0x0E : c == '#' ? 0x0F : CODES.indexOf(c);
                count++;
            }
            byte[] b = img.bytes();
            for (int i = 0; i < n; i++) b[s.offset + i] = (byte) out[i];
            if (s.reader.equals("count")) b[s.offset + n] = (byte) count;
            else if (s.reader.equals("terminated")) b[s.offset + n] = (byte) 0xFF;
        }
    }

    // ---- GPS fixed position (the driver's _decode_latlon / _apply_lon / _apply_alt) ----

    static final class GpsFix {
        static final int LON = 0x3074, LAT = 0x3079, ALT = 0x307E, ALT_UNIT = 0x3073;
        static final double FPM = 3.28084;

        static int at(Setting s) { return s.name.endsWith("lon") ? LON : LAT; }

        static Double degrees(Setting s, Image img) {
            byte[] b = img.bytes();
            int o = at(s);
            long deg = ((b[o] & 0xFFL) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
            double x = new java.math.BigDecimal((double) (deg / 100) / 10_000)
                    .setScale(7, java.math.RoundingMode.HALF_EVEN).doubleValue();
            char dir = Character.toUpperCase((char) (b[o + 4] & 0xFF));
            if (dir == 'S' || dir == 'W') x = -x;
            double lim = o == LON ? 180.9999 : 90.9999;
            return x >= -lim && x <= lim ? x : null;
        }

        static void setDegrees(Setting s, Image img, double v) {
            double lim = at(s) == LON ? 180.9999 : 90.9999;
            if (!(v >= -lim && v <= lim)) throw new IllegalArgumentException(s.label + " is -" + lim + " to " + lim);
            long x = Math.abs((long) (v * 1_000_000));
            byte[] b = img.bytes();
            int o = at(s);
            b[o] = (byte) (x >> 24); b[o + 1] = (byte) (x >> 16); b[o + 2] = (byte) (x >> 8); b[o + 3] = (byte) x;
            b[o + 4] = (byte) (o == LON ? (v < 0 ? 'W' : 'E') : (v < 0 ? 'S' : 'N'));
        }

        static boolean feet(Image img) { return img.bytes()[ALT_UNIT] == 1; }

        static double[] range(Image img) {
            return feet(img) ? new double[]{-1000 * FPM, 2147 * FPM} : new double[]{-1000, 2147};
        }

        static Integer altitude(Image img) {
            byte[] b = img.bytes();
            int raw = (b[ALT] & 0xFF) << 24 | (b[ALT + 1] & 0xFF) << 16 | (b[ALT + 2] & 0xFF) << 8 | (b[ALT + 3] & 0xFF);
            int x = (int) (raw / 1_000_000.0);
            if (feet(img)) x = (int) (x * FPM);
            double[] r = range(img);
            return x >= r[0] && x <= r[1] ? x : null;
        }

        static void setAltitude(Image img, int v) {
            double[] r = range(img);
            if (v < r[0] || v > r[1]) throw new IllegalArgumentException(
                    String.format(Locale.US, "Fix Alt is %d to %d", (int) Math.ceil(r[0]), (int) r[1]));
            long x = (long) v * 1_000_000L;
            if (feet(img)) x = (long) (x / FPM);
            byte[] b = img.bytes();
            b[ALT] = (byte) (x >> 24); b[ALT + 1] = (byte) (x >> 16); b[ALT + 2] = (byte) (x >> 8); b[ALT + 3] = (byte) x;
        }
    }
}
