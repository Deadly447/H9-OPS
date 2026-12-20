package io.github.deadly447.h9prog.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Channels from a CHIRP CSV file (CHIRP's own export, RepeaterBook's CHIRP export, or any
 * file with CHIRP's column names), imported the way CHIRP imports a CSV into the TD-H9:
 * its generic CSV reader, import_logic.import_mem and the driver's set_memory. The golden
 * tests (tools/gen_csv_golden.py) check every byte against CHIRP itself.
 *
 * Nothing reaches the radio here: {@link #apply} changes an image, and the app writes it
 * when WRITE is pressed.
 */
public final class CsvImport {
    private CsvImport() {}

    // chirp_common.TONES, DTCS_CODES, CROSS_MODES, and the driver's lists
    static final double[] TONES = {67.0, 69.3, 71.9, 74.4, 77.0, 79.7, 82.5, 85.4, 88.5, 91.5,
            94.8, 97.4, 100.0, 103.5, 107.2, 110.9, 114.8, 118.8, 123.0, 127.3, 131.8, 136.5,
            141.3, 146.2, 151.4, 156.7, 159.8, 162.2, 165.5, 167.9, 171.3, 173.8, 177.3, 179.9,
            183.5, 186.2, 189.9, 192.8, 196.6, 199.5, 203.5, 206.5, 210.7, 218.1, 225.7, 229.1,
            233.6, 241.8, 250.3, 254.1};
    static final List<String> CHIRP_CROSS = Arrays.asList("Tone->Tone", "DTCS->", "->DTCS",
            "Tone->DTCS", "DTCS->Tone", "->Tone", "DTCS->DTCS", "Tone->");
    static final List<String> RADIO_CROSS = CHIRP_CROSS.subList(0, 7);
    static final List<String> TMODES = Arrays.asList("", "Tone", "TSQL", "DTCS", "Cross");
    static final List<String> MODES = Arrays.asList("FM", "NFM", "AM", "NAM");
    static final List<String> POLS = Arrays.asList("NN", "RN", "NR", "RR");
    static final List<String> CHIRP_TMODES = Arrays.asList("", "Tone", "TSQL", "DTCS", "DTCS-R",
            "TSQL-R", "Cross");
    static final List<String> CHIRP_MODES = Arrays.asList("WFM", "FM", "NFM", "AM", "NAM", "DV",
            "USB", "LSB", "CW", "RTTY", "DIG", "PKT", "NCW", "NCWR", "CWR", "P25", "Auto", "RTTYR",
            "FSK", "FSKR", "DMR", "DN", "NXDN");
    static final List<String> CHIRP_DUPLEXES = Arrays.asList("", "+", "-", "split", "off");
    static final List<String> SKIPS = Arrays.asList("", "S", "P");
    static final double[] STEPS = {2.5, 5.0, 6.25, 10.0, 12.5, 25.0, 50.0};
    static final double DEFAULT_WATTS = 50;                // generic_csv DEFAULT_POWER_LEVEL
    static final double[] LEVEL_WATTS = {1, 5, 10};         // the driver's Low, Mid, High

    /** A row as CHIRP's Memory holds it after the CSV reader. */
    public static final class Mem {
        public long freq, offset = 600_000;
        public String name = "", duplex = "", tmode = "", pol = "NN", cross = "Tone->Tone",
                mode = "FM", skip = "", comment = "";
        public double rtone = 88.5, ctone = 88.5, tstep = 5.0, watts = DEFAULT_WATTS;
        public int dtcs = 23, rxDtcs = 23;
    }

    /** A row of the file that holds a channel. */
    public static final class Row {
        /** File line it starts on; CHIRP's line number (rows other than # comments, header = 1). */
        public final int line, record;
        /** The CSV's Location (or the row's place in the file when it has no Location). */
        public final int location;
        public final Mem mem;
        Row(int line, int record, int location, Mem mem) {
            this.line = line; this.record = record; this.location = location; this.mem = mem;
        }
    }

    /** A line that couldn't be read, or a row that wasn't imported. */
    public static final class Problem {
        public final int line, record;
        public final String reason;
        Problem(int line, int record, String reason) {
            this.line = line; this.record = record; this.reason = reason;
        }
        @Override public String toString() { return "Line " + line + ": " + reason; }
    }

    public static final class Parsed {
        /** In CHIRP's order: by Location (a later row with the same Location wins). */
        public final List<Row> rows = new ArrayList<>();
        public final List<Problem> unreadable = new ArrayList<>();
        /** Rows dropped because a later row has the same Location. */
        public final List<Problem> replaced = new ArrayList<>();
        public boolean numbered = true;
    }

    public static final class Placed {
        public final Row row;
        public final Channel channel;
        /** The channel had something in it before. */
        public final boolean overwrites;
        Placed(Row row, Channel channel, boolean overwrites) {
            this.row = row; this.channel = channel; this.overwrites = overwrites;
        }
    }

    public static final class Plan {
        public final List<Placed> placed = new ArrayList<>();
        public final List<Problem> refused = new ArrayList<>();
        public int overwrites() {
            int n = 0;
            for (Placed p : placed) if (p.overwrites) n++;
            return n;
        }
    }

    /** Raised when the radio can't hold a row (CHIRP's DestNotCompatible). */
    static final class Refused extends Exception {
        Refused(String why) { super(why); }
    }

    // ---- reading -------------------------------------------------------------------

    public static Parsed parse(String text) {
        Parsed p = new Parsed();
        List<String> header = null;
        int record = 0;
        TreeMap<Integer, Row> byLocation = new TreeMap<>();
        boolean hasR = false, hasC = false;
        for (Csv.Record rec : Csv.read(text)) {
            List<String> f = rec.fields;
            if (!f.isEmpty() && f.get(0).startsWith("#")) continue;
            record++;
            if (header == null) {
                header = f;
                hasR = header.contains("rToneFreq");
                hasC = header.contains("cToneFreq");
                p.numbered = header.contains("Location");
                continue;
            }
            if (rec.blank()) continue;                      // CHIRP calls this an error; it's harmless
            if (f.size() < header.size()) {
                p.unreadable.add(new Problem(rec.line, record, "it has " + f.size()
                        + " columns, the header has " + header.size()));
                continue;
            }
            Mem m = new Mem();
            Integer loc = null;
            boolean locGiven = false;
            String bad = null;
            for (String col : header) {
                String v = f.get(header.indexOf(col));
                try {
                    // Memory.__setattr__ checks these while CHIRP reads the file
                    switch (col) {
                        case "Location": locGiven = true; loc = pyIntOrNull(v); break;
                        case "Name": m.name = v; break;
                        case "Frequency": m.freq = parseFreq(v); break;
                        case "Duplex": m.duplex = oneOf(v, CHIRP_DUPLEXES, "duplex"); break;
                        case "Offset": m.offset = parseFreq(v); break;
                        case "Tone": m.tmode = oneOf(v, CHIRP_TMODES, "tone mode"); break;
                        case "rToneFreq": m.rtone = tone(v); break;
                        case "cToneFreq": m.ctone = tone(v); break;
                        case "DtcsCode": m.dtcs = dcs(v); break;
                        case "DtcsPolarity": m.pol = oneOf(v, POLS, "DCS polarity"); break;
                        case "RxDtcsCode": m.rxDtcs = dcs(v); break;
                        case "CrossMode": m.cross = oneOf(v, CHIRP_CROSS, "cross mode"); break;
                        case "Mode": m.mode = oneOf(v, CHIRP_MODES, "mode"); break;
                        case "TStep": m.tstep = pyFloat(v); break;
                        case "Skip": m.skip = oneOf(v, SKIPS, "skip"); break;
                        case "Power": m.watts = parsePower(v); break;
                        case "Comment": m.comment = v; break;
                        default: break;
                    }
                } catch (IllegalArgumentException e) {
                    bad = col + ": " + (e.getMessage() == null ? "can't read \"" + v + "\""
                            : e.getMessage());
                    break;
                }
            }
            if (bad != null) { p.unreadable.add(new Problem(rec.line, record, bad)); continue; }
            if (truncDbm(m.watts) == 0) m.watts = DEFAULT_WATTS;   // "if not mem.power"
            if (hasR && !hasC) m.ctone = m.rtone;                   // _clean_tmode
            else if (hasC && !hasR) m.rtone = m.ctone;
            if (m.freq == 0) continue;                              // CHIRP skips these
            if (!p.numbered) loc = record - 1;          // its place among the rows
            else if (loc == null) {
                p.unreadable.add(new Problem(rec.line, record, locGiven
                        ? "Location is empty" : "no Location"));
                continue;
            }
            Row row = new Row(rec.line, record, loc, m);
            Row old = byLocation.put(loc, row);
            if (old != null) p.replaced.add(new Problem(old.line, old.record,
                    "line " + rec.line + " has the same Location (" + loc + ") and is used instead"));
        }
        p.rows.addAll(byLocation.values());
        return p;
    }

    // ---- placing -------------------------------------------------------------------

    /**
     * Where each row goes. useCsvNumbers: the channel its Location names (CHIRP's import);
     * otherwise the lowest channel that was empty before, one per row (a row the radio
     * refuses on one channel, like a ham repeater on GMRS channels 1-54, tries the next).
     */
    public static Plan plan(Image img, Parsed parsed, boolean useCsvNumbers) {
        Image.Model model = img.model();
        Plan plan = new Plan();
        List<Integer> empties = new ArrayList<>();
        for (int n = 1; n <= Image.CHANNELS; n++) if (Channel.read(img, n).empty) empties.add(n);
        for (Row row : parsed.rows) {
            List<Integer> targets;
            if (useCsvNumbers) {
                if (row.location < 1 || row.location > Image.CHANNELS) {
                    plan.refused.add(new Problem(row.line, row.record, "Location " + row.location
                            + " isn't a channel (the radio has 1-" + Image.CHANNELS + ")"));
                    continue;
                }
                targets = Collections.singletonList(row.location);
            } else {
                if (empties.isEmpty()) {
                    plan.refused.add(new Problem(row.line, row.record, "no empty channel left"));
                    continue;
                }
                targets = new ArrayList<>(empties);
            }
            String why = null;
            for (int t : targets) {
                try {
                    Channel c = toChannel(row.mem, t, model);
                    plan.placed.add(new Placed(row, c, !Channel.read(img, t).empty));
                    if (!useCsvNumbers) empties.remove(Integer.valueOf(t));
                    why = null;
                    break;
                } catch (Refused e) {
                    if (why == null) why = e.getMessage();
                }
            }
            if (why != null) {
                if (!useCsvNumbers && model == Image.Model.GMRS && why.startsWith("GMRS"))
                    why = "no empty channel above 54 for it (" + why + ")";
                plan.refused.add(new Problem(row.line, row.record, why));
            }
        }
        return plan;
    }

    /** Writes the planned channels into the image, as CHIRP's import writes them. */
    public static void apply(Image img, Plan plan) {
        for (Placed p : plan.placed) p.channel.write(img, true);
    }

    // ---- one row -------------------------------------------------------------------

    /** import_logic.import_mem + the driver's validate_memory and set_memory. */
    static Channel toChannel(Mem src, int number, Image.Model model) throws Refused {
        // _import_mode
        String mode = src.mode;
        if (mode.equals("Auto")) mode = src.freq > 0 && src.freq <= 136_000_000L ? "AM" : "FM";
        // validate_memory
        if (!MODES.contains(mode)) throw new Refused("mode " + mode + " isn't one the radio has");
        if (!TMODES.contains(src.tmode)) throw new Refused("tone mode \"" + src.tmode
                + "\" isn't one the radio has");
        if (src.tmode.equals("Cross") && !RADIO_CROSS.contains(src.cross))
            throw new Refused("cross mode " + src.cross + " isn't one the radio has");
        for (double t : new double[]{src.rtone, src.ctone})
            if (indexOf(TONES, t) < 0) throw new Refused("tone " + fmt(t) + " isn't a standard CTCSS tone");
        for (int d : new int[]{src.dtcs, src.rxDtcs})
            if (!isDcs(d)) throw new Refused(String.format(Locale.US, "DCS code %03d isn't one the radio has", d));
        if (indexOf(STEPS, src.tstep) < 0) throw new Refused("tuning step " + fmt(src.tstep) + " kHz isn't one the radio has");
        if (!model.valid(src.freq)) throw new Refused(Freq.mhz(src.freq) + " MHz is outside what the "
                + model.model + " can receive");
        Long tx = null;
        switch (src.duplex) {
            case "": tx = src.freq; break;
            case "split": tx = src.offset; break;
            case "+": tx = src.freq + src.offset; break;
            case "-": tx = src.freq - src.offset; break;
            default: break;   // off
        }
        if (!src.duplex.isEmpty() && tx != null && !model.valid(tx))
            throw new Refused("transmit " + Freq.mhz(tx) + " MHz is outside the radio's range");
        if (!Channel.onStep(src.freq)) throw new Refused(Freq.mhz(src.freq) + " MHz isn't on a 2.5 or 6.25 kHz step");
        if (src.freq >= 108_000_000L && src.freq <= 137_000_000L && src.freq % 25_000 == 20_000)
            throw new Refused(Freq.mhz(src.freq) + " MHz isn't a 25 or 8.33 kHz aircraft channel");
        if (model == Image.Model.GMRS && number <= 54) {
            if (!Channel.isGmrs(src.freq)) throw new Refused("GMRS radio: channels 1-54 must be GMRS frequencies");
            if (!(src.duplex.isEmpty() || src.duplex.equals("off")
                    || (src.duplex.equals("+") && src.offset == 5_000_000L)))
                throw new Refused("GMRS radio: channels 1-54 must be simplex or +5 MHz");
        }
        // set_memory
        Channel c = new Channel(number);
        c.empty = false;
        c.rxHz = src.freq;
        c.txHz = model.receiveOnly(src.freq) ? null : tx;
        c.offsetDir = Math.max(0, Arrays.asList("", "-", "+").indexOf(src.duplex));
        c.name = filterName(src.name);
        Tone[] tones = splitTones(src);
        c.txTone = tones[0];
        c.rxTone = tones[1];
        c.am = mode.equals("AM") || mode.equals("NAM");
        c.narrow = !(mode.equals("AM") || mode.equals("FM"));
        c.scan = !src.skip.equals("S");
        c.power = closestPower(src.watts);
        return c;
    }

    /** chirp_common.split_tone_encode: {transmit, receive}. */
    static Tone[] splitTones(Mem m) {
        String txMode = "", rxMode = "";
        double txT = 0, rxT = 0;
        int txD = 0, rxD = 0;
        switch (m.tmode) {
            case "Tone": txMode = "Tone"; txT = m.rtone; break;
            case "TSQL": txMode = rxMode = "Tone"; txT = rxT = m.ctone; break;
            case "DTCS": txMode = rxMode = "DTCS"; txD = rxD = m.dtcs; break;
            case "Cross": {
                String[] parts = m.cross.split("->", -1);
                txMode = parts[0];
                rxMode = parts[1];
                txT = m.rtone; txD = m.dtcs;
                rxT = m.ctone; rxD = m.rxDtcs;
                break;
            }
            default: break;
        }
        return new Tone[]{tone(txMode, txT, txD, m.pol.charAt(0)), tone(rxMode, rxT, rxD, m.pol.charAt(1))};
    }

    static Tone tone(String mode, double t, int d, char pol) {
        if (mode.equals("Tone")) return Tone.ctcss((int) Math.round(t * 10));
        if (mode.equals("DTCS")) return Tone.dcs(d, pol == 'R');
        return Tone.NONE;
    }

    /** The driver's filter_name: the first 8 characters, less any the radio can't show. */
    static String filterName(String name) {
        String s = name.length() > Channel.NAME_LEN ? name.substring(0, Channel.NAME_LEN) : name;
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray()) if (Channel.NAME_CHARS.indexOf(ch) >= 0) b.append(ch);
        return b.toString();
    }

    /** import_logic.find_closest_power, on dBm cut to whole numbers as CHIRP does. */
    static int closestPower(double watts) {
        double needle = roundedWatts(truncDbm(watts));
        int best = 0;
        double bestDelta = Double.MAX_VALUE;
        for (int i = 0; i < LEVEL_WATTS.length; i++) {
            double d = Math.abs(needle - roundedWatts(truncDbm(LEVEL_WATTS[i])));
            if (d < bestDelta) { bestDelta = d; best = i; }
        }
        return best;
    }

    static int truncDbm(double watts) { return (int) (10 * Math.log10(watts) + 30); }

    static double roundedWatts(int dbm) {
        return new java.math.BigDecimal(Math.pow(10, dbm / 10.0) / 1000)
                .setScale(1, java.math.RoundingMode.HALF_EVEN).doubleValue();
    }

    // ---- Python's conversions, as CHIRP's reader uses them -------------------------

    /** chirp_common.parse_freq. */
    static long parseFreq(String s) {
        s = s.trim();
        if (s.isEmpty()) return 0;
        if (s.endsWith(" MHz")) return parseFreq(s.split(" ")[0]);
        if (s.endsWith(" kHz")) return pyInt(s.split(" ")[0]) * 1000;
        if (s.contains(".")) {
            String[] p = s.split("\\.", -1);
            if (p.length != 2) throw new IllegalArgumentException("can't read frequency \"" + s + "\"");
            String mhz = p[0].isEmpty() ? "0" : p[0];
            String khz = p[1];
            while (khz.length() < 6) khz += "0";
            if (khz.length() > 6) throw new IllegalArgumentException("frequency \"" + s + "\" has more than 6 decimals");
            return pyInt(mhz) * 1_000_000L + pyInt(khz);
        }
        return pyInt(s) * 1_000_000L;
    }

    /** chirp_common.parse_power: watts. */
    static double parsePower(String s) {
        if (!s.isEmpty() && s.chars().allMatch(Character::isDigit)) return check(Long.parseLong(s), s);
        Matcher m = Pattern.compile("^\\s*([0-9.]+)\\s*([Ww]?)\\s*$").matcher(s);
        if (!m.matches()) throw new IllegalArgumentException("can't read power \"" + s + "\"");
        return check(pyFloat(m.group(1)), s);
    }

    private static double check(double w, String s) {
        if (!(w > 0)) throw new IllegalArgumentException("power \"" + s + "\" must be more than 0");
        return w;
    }

    private static final Pattern INT = Pattern.compile("^\\s*[+-]?\\d+\\s*$");
    private static final Pattern FLOAT = Pattern.compile(
            "^\\s*[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?\\s*$");

    static long pyInt(String s) {
        if (!INT.matcher(s).matches()) throw new IllegalArgumentException("can't read number \"" + s + "\"");
        return Long.parseLong(s.trim().replace("+", ""));
    }

    static Integer pyIntOrNull(String s) {
        return s.isEmpty() ? null : (int) pyInt(s);
    }

    static double pyFloat(String s) {
        String t = s.trim().toLowerCase(Locale.US);
        if (t.matches("[+-]?(inf|infinity)")) return t.startsWith("-") ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        if (t.matches("[+-]?nan")) return Double.NaN;
        if (!FLOAT.matcher(s).matches()) throw new IllegalArgumentException("can't read number \"" + s + "\"");
        return Double.parseDouble(s.trim());
    }

    static String oneOf(String v, List<String> valid, String what) {
        if (!valid.contains(v)) throw new IllegalArgumentException(what + " \"" + v + "\" isn't one CHIRP knows");
        return v;
    }

    /** VALIDTONE: a number between 50 and 300. */
    static double tone(String v) {
        double t = pyFloat(v);
        if (!(t > 50 && t < 300)) throw new IllegalArgumentException("tone " + v + " isn't between 50 and 300");
        return t;
    }

    /** ALL_DTCS_CODES: three octal digits. */
    static int dcs(String v) {
        Integer d = pyIntOrNull(v);
        if (d == null || d < 0 || d > 777 || d % 10 > 7 || d / 10 % 10 > 7)
            throw new IllegalArgumentException("DCS code \"" + v + "\" isn't three octal digits");
        return d;
    }

    static int indexOf(double[] a, double v) {
        for (int i = 0; i < a.length; i++) if (a[i] == v) return i;
        return -1;
    }

    static boolean isDcs(int d) {
        for (int c : Tone.DCS) if (c == d) return true;
        return false;
    }

    static String fmt(double v) {
        return v == Math.rint(v) ? String.format(Locale.US, "%.1f", v) : String.valueOf(v);
    }
}
