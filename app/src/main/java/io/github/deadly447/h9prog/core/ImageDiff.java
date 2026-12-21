package io.github.deadly447.h9prog.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * What writing an image would change on the radio, in words: compares the image to be
 * written with the one just read from the radio. Used before a write, so a backup or file
 * from another radio isn't written by mistake and the user sees what will change.
 */
public final class ImageDiff {
    /** The radio's ident (model and mode) differs from the image's: nothing should be written. */
    public final boolean otherRadio;
    public final String radioModel, imageModel;
    /** "Channel 12: 146.520 → 146.550 MHz" and the like, one line per changed channel. */
    public final List<String> channels = new ArrayList<>();
    /** "Squelch Level: 3 → 5", one line per changed setting (P2 settings included). */
    public final List<String> settings = new ArrayList<>();
    /** 32-byte blocks that differ in the written ranges; may be more than the lines explain. */
    public final int blocks;

    private ImageDiff(Image want, Image radio) {
        radioModel = radio.model().model;
        imageModel = want.model().model;
        otherRadio = !Arrays.equals(want.ident(), radio.ident());
        blocks = Clone.differences(want, radio).size();
        if (otherRadio) return;
        for (int n = 1; n <= Image.CHANNELS; n++) {
            Channel a = Channel.read(radio, n), b = Channel.read(want, n);
            String was = summary(a), now = summary(b);
            if (was.equals(now)) continue;
            String label = "Channel " + n + (b.empty || b.name.trim().isEmpty() ? "" : " " + b.name.trim())
                    + (a.empty || b.empty || a.name.trim().isEmpty() || a.name.trim().equals(b.name.trim())
                    ? "" : " (was " + a.name.trim() + ")");
            if (a.empty) channels.add(label + ": added, " + now);
            else if (b.empty) channels.add(label + ": cleared (was " + was + ")");
            else channels.add(label + ": " + changes(a, b));
        }
        List<RadioSettings.Setting> all = new ArrayList<>(RadioSettings.p2(want));
        if (!radio.hasP2()) all.clear();
        all.addAll(RadioSettings.forModel(want.model()));
        for (RadioSettings.Setting s : all) {
            String was = shown(s, radio), now = shown(s, want);
            if (!was.equals(now)) settings.add(s.label + ": " + was + " → " + now);
        }
    }

    /** Compares the image to be written (want) with the radio as just read. */
    public static ImageDiff of(Image want, Image radio) { return new ImageDiff(want, radio); }

    /** Nothing differs that a write would change. */
    public boolean same() {
        return !otherRadio && blocks == 0 && channels.isEmpty() && settings.isEmpty();
    }

    /** A short text for a confirmation dialog: at most max lines of each kind. */
    public String text(int max) {
        if (otherRadio)
            return "This is for a " + imageModel + " but the radio is a " + radioModel
                    + " (or another mode). Nothing was written.";
        StringBuilder b = new StringBuilder();
        list(b, channels, max, "channel");
        list(b, settings, max, "setting");
        int shown = channels.size() + settings.size();
        if (shown == 0 && blocks > 0)
            b.append(blocks).append(blocks == 1 ? " block" : " blocks")
                    .append(" of radio memory differ in data the programmer doesn't show.\n");
        if (b.length() == 0) b.append("Nothing differs: the radio already holds this.\n");
        return b.toString().trim();
    }

    static void list(StringBuilder b, List<String> lines, int max, String what) {
        if (lines.isEmpty()) return;
        b.append(lines.size()).append(' ').append(what).append(lines.size() == 1 ? "" : "s").append(":\n");
        for (int i = 0; i < Math.min(max, lines.size()); i++) b.append("• ").append(lines.get(i)).append('\n');
        if (lines.size() > max) b.append("• … and ").append(lines.size() - max).append(" more\n");
        b.append('\n');
    }

    static String shown(RadioSettings.Setting s, Image img) {
        try {
            String v = s.display(img);
            if (v == null) return s.kind == RadioSettings.Kind.MHZ
                    ? String.format(Locale.US, "%.1f (built-in)", s.builtIn()) : "?";
            return v.isEmpty() ? "(empty)" : v;
        } catch (RuntimeException e) {
            return "?";
        }
    }

    static String summary(Channel c) {
        if (c.empty) return "empty";
        return Freq.mhz(c.rxHz) + " MHz " + tx(c) + ", " + c.mode() + ", " + tones(c) + ", "
                + Channel.POWER[Math.max(0, Math.min(2, c.power))] + rest(c);
    }

    static String tx(Channel c) {
        String d = c.duplex();
        if (d.equals("off")) return "RX only";
        if (d.isEmpty()) return "simplex";
        if (d.equals("split")) return "TX " + Freq.mhz(c.txHz);
        return d + Freq.mhz(Math.abs(c.txHz - c.rxHz));
    }

    static String tones(Channel c) {
        if (c.txTone.equals(c.rxTone)) return Tone.NONE.equals(c.txTone) ? "no tone" : "tone " + c.txTone;
        return "TX tone " + c.txTone + " RX " + c.rxTone;
    }

    static String rest(Channel c) {
        StringBuilder b = new StringBuilder();
        if (!c.scan) b.append(", no scan");
        if (c.busyLock) b.append(", busy lock");
        if (c.hopping) b.append(", hopping");
        if (c.pttId != 0) b.append(", PTT ID ").append(Channel.PTT_ID[c.pttId & 3]);
        if (c.scramble != 0) b.append(", scramble ").append(c.scramble);
        return b.toString();
    }

    /** "146.520 → 146.550 MHz; High → Low", only the parts that changed. */
    static String changes(Channel a, Channel b) {
        List<String> out = new ArrayList<>();
        if (a.rxHz != b.rxHz) out.add(Freq.mhz(a.rxHz) + " → " + Freq.mhz(b.rxHz) + " MHz");
        if (!tx(a).equals(tx(b))) out.add(tx(a) + " → " + tx(b));
        if (!a.mode().equals(b.mode())) out.add(a.mode() + " → " + b.mode());
        if (!tones(a).equals(tones(b))) out.add(tones(a) + " → " + tones(b));
        if (a.power != b.power) out.add(Channel.POWER[Math.max(0, Math.min(2, a.power))] + " → " + Channel.POWER[Math.max(0, Math.min(2, b.power))]);
        if (!a.name.trim().equals(b.name.trim()))
            out.add("name \"" + a.name.trim() + "\" → \"" + b.name.trim() + "\"");
        if (!rest(a).equals(rest(b)))
            out.add((rest(a).isEmpty() ? "-" : rest(a).substring(2)) + " → " + (rest(b).isEmpty() ? "-" : rest(b).substring(2)));
        return out.isEmpty() ? "changed" : String.join("; ", out);
    }
}
