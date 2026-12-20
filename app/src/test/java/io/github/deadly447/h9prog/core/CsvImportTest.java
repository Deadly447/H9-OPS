package io.github.deadly447.h9prog.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.junit.Test;

/** CSV import against CHIRP's own import (tools/gen_csv_golden.py, csv_golden.txt). */
public class CsvImportTest {

    static final class Case {
        String model, csv, placement;
        List<String[]> diff = new ArrayList<>();
        List<String> placed = new ArrayList<>(), rejected = new ArrayList<>(),
                nospace = new ArrayList<>(), lineErrors = new ArrayList<>();
    }

    static Map<String, byte[]> bases = new HashMap<>();
    static List<String> tones = new ArrayList<>(), dtcs = new ArrayList<>();

    static List<Case> load() throws Exception {
        List<Case> cases = new ArrayList<>();
        Case c = null;
        for (String l : new String(Golden.res("csv_golden.txt"), StandardCharsets.UTF_8).split("\n")) {
            String[] w = l.split(" ");
            List<String> rest = new ArrayList<>();
            for (int i = 1; i < w.length; i++) if (!w[i].isEmpty()) rest.add(w[i]);
            switch (w[0]) {
                case "tones": tones = rest; break;
                case "dtcs": dtcs = rest; break;
                case "base": bases.put(w[1], Golden.hex(w[2])); break;
                case "case":
                    c = new Case();
                    c.model = w[1]; c.csv = w[2]; c.placement = w[3];
                    cases.add(c);
                    break;
                case "diff": for (String r : rest) c.diff.add(r.split(":")); break;
                case "placed": c.placed = rest; break;
                case "rejected": c.rejected = rest; break;
                case "nospace": c.nospace = rest; break;
                case "line_errors": c.lineErrors = rest; break;
                default: break;
            }
        }
        return cases;
    }

    @Test public void everyCaseMatchesChirp() throws Exception {
        List<Case> cases = load();
        assertEquals(27, cases.size());
        for (Case c : cases) {
            String what = c.model + " " + c.csv + " " + c.placement;
            byte[] base = bases.get(c.model);
            byte[] want = base.clone();
            for (String[] d : c.diff) {
                byte[] b = Golden.hex(d[1]);
                System.arraycopy(b, 0, want, Integer.parseInt(d[0]), b.length);
            }
            Image img = new Image(base.clone());
            String text = new String(Golden.res("csv/" + c.csv), StandardCharsets.UTF_8);
            CsvImport.Parsed p = CsvImport.parse(text);
            CsvImport.Plan plan = CsvImport.plan(img, p, c.placement.equals("csv"));
            CsvImport.apply(img, plan);

            List<String> placed = new ArrayList<>();
            for (CsvImport.Placed x : plan.placed) placed.add(x.row.location + ":" + x.channel.number);
            assertEquals(what + " placed", new TreeSet<>(c.placed), new TreeSet<>(placed));

            List<String> refused = new ArrayList<>();
            for (CsvImport.Problem x : plan.refused) refused.add(String.valueOf(locationOf(p, x)));
            List<String> want2 = new ArrayList<>(c.rejected);
            want2.addAll(c.nospace);
            assertEquals(what + " refused", new TreeSet<>(want2), new TreeSet<>(refused));

            List<String> unreadable = new ArrayList<>();
            for (CsvImport.Problem x : p.unreadable) unreadable.add(String.valueOf(x.record));
            assertEquals(what + " unreadable lines", new TreeSet<>(c.lineErrors), new TreeSet<>(unreadable));

            for (int i = 0; i < want.length; i++)
                if (want[i] != img.bytes()[i])
                    throw new AssertionError(String.format("%s: byte 0x%04X is %02X, CHIRP has %02X",
                            what, i, img.bytes()[i] & 0xFF, want[i] & 0xFF));
        }
    }

    static int locationOf(CsvImport.Parsed p, CsvImport.Problem x) {
        for (CsvImport.Row r : p.rows) if (r.line == x.line) return r.location;
        throw new AssertionError("no row at line " + x.line);
    }

    @Test public void toneListsAreChirps() throws Exception {
        load();
        assertEquals(tones.size(), CsvImport.TONES.length);
        assertEquals(tones.size(), Tone.CTCSS.length);
        for (int i = 0; i < tones.size(); i++) {
            assertEquals(Double.parseDouble(tones.get(i)), CsvImport.TONES[i], 0);
            assertEquals(Math.round(Double.parseDouble(tones.get(i)) * 10), Tone.CTCSS[i]);
        }
        assertEquals(dtcs.size(), Tone.DCS.length);
        for (int i = 0; i < dtcs.size(); i++) assertEquals(Integer.parseInt(dtcs.get(i)), Tone.DCS[i]);
    }

    @Test public void blankLinesAndQuotesAndBom() {
        String text = "\uFEFFLocation,Name,Frequency\r\n\r\n1,\"A,\"\"B\"\"\",146.52\r\n\r\n2,C,146.54";
        CsvImport.Parsed p = CsvImport.parse(text);
        assertTrue(p.unreadable.isEmpty());
        assertEquals(2, p.rows.size());
        assertEquals("A,\"B\"", p.rows.get(0).mem.name);
        assertEquals(3, p.rows.get(0).line);
        assertEquals(5, p.rows.get(1).line);
        assertEquals(146_540_000L, p.rows.get(1).mem.freq);
    }

    @Test public void duplicateLocationIsReported() {
        CsvImport.Parsed p = CsvImport.parse("Location,Name,Frequency\n4,A,146.52\n4,B,146.54\n");
        assertEquals(1, p.rows.size());
        assertEquals("B", p.rows.get(0).mem.name);
        assertEquals(1, p.replaced.size());
        assertEquals(2, p.replaced.get(0).line);
    }

    @Test public void fullRadioLeavesTheRestOut() {
        Image img = new Image(bases.isEmpty() ? blank() : bases.get("N").clone());
        for (int n = 1; n <= Image.CHANNELS - 1; n++) {
            Channel c = new Channel(n);
            c.empty = false; c.rxHz = 146_520_000L; c.txHz = c.rxHz;
            c.write(img);
        }
        CsvImport.Plan plan = CsvImport.plan(img,
                CsvImport.parse("Location,Name,Frequency\n1,A,146.52\n2,B,146.54\n"), false);
        assertEquals(1, plan.placed.size());
        assertEquals(Image.CHANNELS, plan.placed.get(0).channel.number);
        assertFalse(plan.placed.get(0).overwrites);
        assertEquals(1, plan.refused.size());
        assertEquals("no empty channel left", plan.refused.get(0).reason);
    }

    @Test public void csvNumbersCountOverwrites() throws Exception {
        load();
        Image img = new Image(bases.get("N").clone());          // channels 2, 3, 60 in use
        CsvImport.Plan plan = CsvImport.plan(img,
                CsvImport.parse("Location,Name,Frequency\n1,A,146.52\n2,B,146.54\n3,C,146.56\n"), true);
        assertEquals(3, plan.placed.size());
        assertEquals(2, plan.overwrites());
    }

    @Test public void importClearsBitsCsvDoesntSet() throws Exception {
        load();
        Image img = new Image(bases.get("N").clone());
        Channel before = Channel.read(img, 2);
        assertEquals(5, before.scramble);
        assertTrue(before.busyLock);
        CsvImport.apply(img, CsvImport.plan(img,
                CsvImport.parse("Location,Name,Frequency\n2,B,146.54\n"), true));
        Channel after = Channel.read(img, 2);
        assertEquals(0, after.scramble);
        assertFalse(after.busyLock);
    }

    @Test public void editorKeepsHamReceiveOnlyLikeTheDriver() throws Exception {
        load();
        Image img = new Image(bases.get("H").clone());
        Channel c = new Channel(9);
        c.empty = false; c.rxHz = 162_550_000L; c.txHz = c.rxHz;   // a receive band on the ham radio
        c.write(img);
        assertEquals(null, Channel.read(img, 9).txHz);
        assertArrayEquals(new byte[0], new byte[0]);
    }

    static byte[] blank() {
        byte[] b = new byte[Image.IDENT_LEN + Image.MEMSIZE];
        System.arraycopy("TDH9\u00ff\u00ff\u00ffN".getBytes(StandardCharsets.ISO_8859_1), 0, b, 0, 8);
        for (int i = 8; i < 8 + 200 * 16; i++) b[i] = (byte) 0xFF;
        return b;
    }
}
