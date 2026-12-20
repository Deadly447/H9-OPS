package io.github.deadly447.h9ops;

import android.app.AlertDialog;
import android.app.Dialog;
import android.text.InputType;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

import io.github.deadly447.h9prog.core.Channel;
import io.github.deadly447.h9prog.core.Freq;
import io.github.deadly447.h9prog.core.Image;
import io.github.deadly447.h9prog.core.Tone;

/** One channel, as a full-screen page with Save (H9 OPS's settings pages). */
final class ProgChannelPage {
    interface Done { void saved(Channel c); }

    static final String[] DUPLEX = {"Simplex", "+ offset", "− offset", "Split (own TX frequency)", "Receive only"};
    static final String[] MODES = {"FM", "NFM (narrow)", "AM", "NAM (narrow AM)"};

    private final MainActivity a;
    private final Image image;
    private final Channel c;
    private final Done done;

    ProgChannelPage(MainActivity a, Image image, Channel c, Done done) {
        this.a = a;
        this.image = image;
        this.c = c;
        this.done = done;
    }

    static String mhz(long hz) { return Freq.mhz(hz); }

    /** The second line in the channel list: mode, offset, tones, power. */
    static String details(Channel c) {
        String d = c.duplex(), off;
        switch (d) {
            case "": off = "simplex"; break;
            case "off": off = "RX only"; break;
            case "split": off = "TX " + mhz(c.txHz); break;
            default: off = d + mhz(Math.abs(c.txHz - c.rxHz));
        }
        StringBuilder b = new StringBuilder(c.mode()).append(" · ").append(off);
        if (c.txTone.kind != Tone.Kind.NONE) b.append(" · T ").append(c.txTone.label());
        if (c.rxTone.kind != Tone.Kind.NONE) b.append(" · R ").append(c.rxTone.label());
        b.append(" · ").append(Channel.POWER[c.power]);
        if (!c.scan) b.append(" · no scan");
        return b.toString();
    }

    /** One line, for the CSV preview. */
    static String summary(Channel c) {
        return String.format(Locale.US, "%03d %-8s %-9s %s", c.number, c.name, mhz(c.rxHz), details(c));
    }

    void show() {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(20), 0, a.dp(20), a.dp(24));

        box.addView(SettingsPages.heading(a, "CHANNEL"));
        EditText name = field(box, "Name (up to 8 characters)", c.name, "CALL",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText rx = field(box, "Receive frequency (MHz)", c.empty ? "" : mhz(c.rxHz), "146.520",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);

        box.addView(SettingsPages.heading(a, "TRANSMIT"));
        RadioGroup duplex = choices(box, DUPLEX, 7000);
        String d = c.empty ? "" : c.duplex();
        int dsel = d.equals("+") ? 1 : d.equals("-") ? 2 : d.equals("split") ? 3 : d.equals("off") ? 4 : 0;
        duplex.check(7000 + dsel);
        TextView txLabel = a.label("Offset (MHz)");
        box.addView(txLabel);
        EditText txf = a.edit("", "0.6");
        txf.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        box.addView(txf);
        if (!c.empty && c.txHz != null)
            txf.setText(d.equals("split") ? mhz(c.txHz) : d.isEmpty() ? "" : mhz(Math.abs(c.txHz - c.rxHz)));
        Runnable showTx = () -> {
            int i = duplex.getCheckedRadioButtonId() - 7000;
            boolean show = i == 1 || i == 2 || i == 3;
            txf.setVisibility(show ? View.VISIBLE : View.GONE);
            txLabel.setVisibility(show ? View.VISIBLE : View.GONE);
            txLabel.setText(i == 3 ? "Transmit frequency (MHz)" : "Offset (MHz)");
        };
        duplex.setOnCheckedChangeListener((g, id) -> showTx.run());
        showTx.run();

        box.addView(SettingsPages.heading(a, "TONES"));
        EditText txTone = field(box, "Transmit tone (88.5, D023N, or empty for none)", c.txTone.label(), "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText rxTone = field(box, "Receive tone (squelch)", c.rxTone.label(), "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);

        box.addView(SettingsPages.heading(a, "POWER"));
        RadioGroup power = choices(box, Channel.POWER, 7100);
        power.check(7100 + c.power);
        box.addView(SettingsPages.heading(a, "MODE"));
        RadioGroup mode = choices(box, MODES, 7200);
        mode.check(7200 + (c.narrow ? 1 : 0) + (c.am ? 2 : 0));
        box.addView(SettingsPages.heading(a, "PTT ID"));
        RadioGroup ptt = choices(box, Channel.PTT_ID, 7300);
        ptt.check(7300 + c.pttId);

        box.addView(SettingsPages.heading(a, "OPTIONS"));
        CheckBox scan = check(box, "In the scan list", c.empty || c.scan);
        CheckBox bcl = check(box, "Busy lock (no transmitting on a busy channel)", c.busyLock);

        Dialog[] self = new Dialog[1];
        if (!c.empty) {
            Runnable del = () -> new AlertDialog.Builder(a)
                    .setMessage(String.format(Locale.US, "Clear channel %03d?", c.number))
                    .setPositiveButton("Clear", (x, w) -> {
                        c.empty = true;
                        done.saved(c);
                        self[0].dismiss();
                    })
                    .setNegativeButton("Cancel", null).show();
            box.addView(SettingsPages.heading(a, ""));
            SettingsPages.fullButton(a, box, "Clear this channel", v -> del.run());
        }

        String before = SettingsPages.fingerprint(box);
        Runnable save = () -> {
            String err = fill(name.getText().toString(), rx.getText().toString(),
                    duplex.getCheckedRadioButtonId() - 7000, txf.getText().toString(),
                    txTone.getText().toString(), rxTone.getText().toString(),
                    power.getCheckedRadioButtonId() - 7100, mode.getCheckedRadioButtonId() - 7200,
                    ptt.getCheckedRadioButtonId() - 7300, scan.isChecked(), bcl.isChecked());
            if (err != null) { a.toast(err); return; }
            done.saved(c);
            self[0].dismiss();
        };
        Runnable back = () -> {
            if (SettingsPages.fingerprint(box).equals(before)) { self[0].dismiss(); return; }
            new AlertDialog.Builder(a).setTitle("Unsaved changes")
                    .setMessage(String.format(Locale.US, "Save channel %03d?", c.number))
                    .setPositiveButton("Save", (x, w) -> save.run())
                    .setNegativeButton("Discard", (x, w) -> self[0].dismiss())
                    .setNeutralButton("Keep editing", null).show();
        };
        self[0] = SettingsPages.page(a, String.format(Locale.US, "Channel %03d", c.number), box, true, save, back);
        self[0].show();
    }

    /** Puts the page's values into the channel; returns a problem, or null. */
    String fill(String nm, String rxs, int dup, String txs, String tt, String rt, int pw, int md, int pid,
                boolean sc, boolean bl) {
        Long r = Freq.hz(rxs);
        if (r == null) return "Receive frequency: enter MHz, like 146.52";
        Long tx = r;
        if (dup == 1 || dup == 2) {
            Long o = Freq.hz(txs);
            if (o == null) return "Offset: enter MHz, like 0.6 or 5";
            tx = dup == 1 ? r + o : r - o;
        } else if (dup == 3) {
            tx = Freq.hz(txs);
            if (tx == null) return "Transmit frequency: enter MHz";
        } else if (dup == 4) tx = null;
        Tone t = Tone.parse(tt), rr = Tone.parse(rt);
        if (t == null) return "Transmit tone isn't one the radio has (examples: 88.5, D023N, D754R)";
        if (rr == null) return "Receive tone isn't one the radio has (examples: 88.5, D023N, D754R)";
        Channel n = new Channel(c.number);
        n.empty = false;
        n.rxHz = r;
        n.txHz = tx;
        n.name = nm.trim();
        n.txTone = t;
        n.rxTone = rr;
        n.power = Math.max(0, pw);
        n.narrow = md == 1 || md == 3;
        n.am = md >= 2;
        n.pttId = Math.max(0, pid);
        n.scan = sc;
        n.busyLock = bl;
        n.hopping = c.hopping;
        n.scramble = c.scramble;
        List<String> pr = n.problems(image.model());
        if (!pr.isEmpty()) return pr.get(0);
        c.empty = false;
        c.rxHz = n.rxHz; c.txHz = n.txHz; c.name = n.name; c.txTone = n.txTone; c.rxTone = n.rxTone;
        c.power = n.power; c.narrow = n.narrow; c.am = n.am; c.pttId = n.pttId; c.scan = n.scan;
        c.busyLock = n.busyLock;
        return null;
    }

    EditText field(LinearLayout box, String label, String value, String hint, int type) {
        box.addView(a.label(label));
        EditText e = a.edit(value, hint);
        e.setInputType(type);
        box.addView(e);
        return e;
    }

    RadioGroup choices(LinearLayout box, String[] items, int idBase) {
        RadioGroup g = new RadioGroup(a);
        for (int i = 0; i < items.length; i++) {
            RadioButton b = new RadioButton(a);
            b.setId(idBase + i);
            b.setText(items[i]);
            g.addView(b);
        }
        box.addView(g);
        return g;
    }

    CheckBox check(LinearLayout box, String label, boolean on) {
        CheckBox b = new CheckBox(a);
        b.setText(label);
        b.setChecked(on);
        box.addView(b);
        return b;
    }
}
