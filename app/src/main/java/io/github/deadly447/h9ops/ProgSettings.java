package io.github.deadly447.h9ops;

import android.app.AlertDialog;
import android.app.Dialog;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.github.deadly447.h9prog.core.Image;
import io.github.deadly447.h9prog.core.RadioSettings;
import io.github.deadly447.h9prog.core.RadioSettings.Kind;
import io.github.deadly447.h9prog.core.RadioSettings.Setting;

/**
 * The radio's settings, as CHIRP has them, as H9 OPS pages: a list of groups, one page per
 * group with a row per setting. A change goes into the image at once; the radio gets it on
 * Write. "?" is a value the radio holds that isn't one of the options: kept unless changed.
 */
final class ProgSettings {
    private final MainActivity a;
    private final Image image;
    private final Runnable changed;
    private final Map<String, List<Setting>> groups = new LinkedHashMap<>();

    ProgSettings(MainActivity a, Image image, Runnable changed) {
        this.a = a;
        this.image = image;
        this.changed = changed;
        List<Setting> p2 = RadioSettings.p2(image);
        if (!p2.isEmpty()) groups.put("P2 Firmware", p2);
        for (Setting s : RadioSettings.forModel(image.model())) {
            String g = s.group.replaceAll("^TD-H9(-HAM|-GMRS)?  Specific/?", "").replace("/", " › ");
            if (g.isEmpty()) g = "Radio";
            groups.computeIfAbsent(g, k -> new ArrayList<>()).add(s);
        }
    }

    void show() {
        LinearLayout rows = new LinearLayout(a);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(16));
        Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            rows.removeAllViews();
            TextView note = a.label("Changes go to the radio when you write it. " + image.model().model
                    + (image.hasP2() ? ", P2 firmware." : "."));
            rows.addView(note);
            for (Map.Entry<String, List<Setting>> e : groups.entrySet()) {
                int unknown = 0;
                for (Setting s : e.getValue()) if (s.display(image) == null && s.kind != Kind.MHZ) unknown++;
                String sum = e.getValue().size() + (e.getValue().size() == 1 ? " setting" : " settings")
                        + (unknown > 0 ? " · " + unknown + " ?" : "")
                        + (e.getKey().equals("P2 Firmware") && !RadioSettings.p2WindowOverBluetooth(image)
                        ? " · written over USB-C" : "");
                rows.addView(SettingsPages.navRow(a, e.getKey(), sum, () -> group(e.getKey(), e.getValue(), fill[0])));
            }
        };
        fill[0].run();
        Dialog[] self = new Dialog[1];
        self[0] = SettingsPages.page(a, "Radio settings", rows, true, null, () -> self[0].dismiss());
        self[0].show();
    }

    private void group(String name, List<Setting> list, Runnable refreshList) {
        LinearLayout rows = new LinearLayout(a);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(16));
        Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            rows.removeAllViews();
            if (name.equals("P2 Firmware"))
                rows.addView(a.label(RadioSettings.p2WindowOverBluetooth(image)
                        ? "Written over Bluetooth or USB-C (P2.6)."
                        : "Written over USB-C. Over Bluetooth these need P2.6 firmware."));
            for (Setting s : list) {
                String v = s.display(image);
                String shown = v == null ? (s.kind == Kind.MHZ ? String.format(Locale.US, "%.1f (built-in)", s.builtIn())
                        : "? (radio's own value, kept)") : v.isEmpty() ? "(empty)" : v;
                if (s.kind == Kind.ALT && v != null) shown += image.bytes()[0x3073] == 1 ? " ft" : " m";
                rows.addView(SettingsPages.navRow(a, s.label, shown, () -> edit(s, fill[0])));
            }
        };
        fill[0].run();
        Dialog[] self = new Dialog[1];
        self[0] = SettingsPages.page(a, name, rows, true, null, () -> {
            self[0].dismiss();
            refreshList.run();
        });
        self[0].show();
    }

    private void edit(Setting s, Runnable refresh) {
        Runnable done = () -> {
            changed.run();
            refresh.run();
        };
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle(s.label);
        if (s.kind == Kind.CHOICE) {
            String[] all = s.options(image);
            // the driver lists some labels twice ("None"); CHIRP can only pick the first
            List<String> labels = new ArrayList<>();
            List<Integer> index = new ArrayList<>();
            for (int k = 0; k < all.length; k++)
                if (!labels.contains(all[k])) { labels.add(all[k]); index.add(k); }
            int cur = s.choice(image);
            int checked = cur < 0 ? -1 : labels.indexOf(all[cur]);
            if (!s.doc.isEmpty()) b.setTitle(s.label + "\n" + s.doc);
            b.setSingleChoiceItems(labels.toArray(new String[0]), checked, (dlg, w) -> {
                s.setChoice(image, index.get(w));
                dlg.dismiss();
                done.run();
            });
            b.setNegativeButton("Cancel", null).show();
            return;
        }
        String cur = s.display(image);
        if (cur == null && s.kind == Kind.MHZ) cur = String.format(Locale.US, "%.1f", s.builtIn());
        EditText e = a.edit(cur == null ? "" : cur, "");
        switch (s.kind) {
            case INT: case ALT:
                e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
                break;
            case LATLON:
                e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED
                        | InputType.TYPE_NUMBER_FLAG_DECIMAL);
                break;
            case MHZ:
                e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
                break;
            default:
                e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        | (s.kind == Kind.DTMF ? InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS : 0));
        }
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(20), a.dp(4), a.dp(20), 0);
        String hint = hint(s);
        if (!hint.isEmpty()) box.addView(a.label(hint));
        box.addView(e);
        AlertDialog dlg = b.setView(box).setPositiveButton("OK", null).setNegativeButton("Cancel", null).create();
        dlg.setOnShowListener(x -> dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                String t = e.getText().toString();
                switch (s.kind) {
                    case INT: s.setInt(image, Integer.parseInt(t.trim())); break;
                    case ALT: s.setAltitude(image, Integer.parseInt(t.trim())); break;
                    case LATLON: s.setDegrees(image, Double.parseDouble(t.trim())); break;
                    case MHZ: s.setMhz(image, Double.parseDouble(t.trim())); break;
                    default: s.setText(image, s.kind == Kind.DTMF ? t.toUpperCase(Locale.US) : t);
                }
                dlg.dismiss();
                done.run();
            } catch (NumberFormatException ex) {
                e.setError("Not a number");
            } catch (IllegalArgumentException ex) {
                e.setError(ex.getMessage());
            }
        }));
        dlg.show();
    }

    static String hint(Setting s) {
        String doc = s.doc.isEmpty() ? "" : s.doc + "\n";
        switch (s.kind) {
            case INT: return doc + s.min + " to " + s.max;
            case LATLON: return doc + "Decimal degrees, " + (s.name.endsWith("lon") ? "west" : "south") + " negative";
            case ALT: return doc + "In the radio's altitude unit";
            case MHZ: return doc + "18.0 to 600.0 MHz, in 0.1 MHz steps";
            case DTMF: return doc + "Digits 0-9, A-D, * and #, up to " + s.maxLen;
            case STR: return doc + (s.minLen == s.maxLen ? s.maxLen + ""
                    : (s.minLen > 0 ? s.minLen + "-" : "up to ") + s.maxLen) + " characters";
            default: return doc;
        }
    }
}
