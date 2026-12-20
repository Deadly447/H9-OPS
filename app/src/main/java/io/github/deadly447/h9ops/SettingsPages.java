package io.github.deadly447.h9ops;

import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.List;
import java.util.function.Supplier;

/**
 * Settings as pages: a list of sections, each with a one-line summary, and one full-screen page per section
 * with its own Save. Leaving a page with unsaved changes asks first.
 */
final class SettingsPages {
    private SettingsPages() {}

    /** One line in the settings list. */
    interface Section {
        String title();

        /** One line under the title (may be null). */
        String summary();

        /** Fills the page; returns its save (error text or null), or null for a page with nothing to save. */
        Supplier<String> build(MainActivity a, LinearLayout box);

        /** Instead of a page: does this when tapped (e.g. an existing dialog). Null = open a page. */
        default Runnable action() { return null; }
    }

    static Section section(String title, Supplier<String> summary, Builder build) {
        return new Section() {
            @Override public String title() { return title; }
            @Override public String summary() { return summary == null ? null : summary.get(); }
            @Override public Supplier<String> build(MainActivity a, LinearLayout box) { return build.build(a, box); }
        };
    }

    static Section action(String title, Supplier<String> summary, Runnable run) {
        return new Section() {
            @Override public String title() { return title; }
            @Override public String summary() { return summary == null ? null : summary.get(); }
            @Override public Supplier<String> build(MainActivity a, LinearLayout box) { return null; }
            @Override public Runnable action() { return run; }
        };
    }

    interface Builder {
        Supplier<String> build(MainActivity a, LinearLayout box);
    }

    // ---- the list ----

    static void showList(MainActivity a, List<Section> sections) {
        LinearLayout rows = new LinearLayout(a);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(16));
        Dialog[] self = new Dialog[1];
        Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            rows.removeAllViews();
            for (Section s : sections) rows.addView(row(a, s, () -> {
                Runnable act = s.action();
                if (act != null) act.run();
                else showPage(a, s, fill[0]);
            }));
        };
        fill[0].run();
        self[0] = fullScreen(a, "Settings", rows, null, () -> self[0].dismiss());
        self[0].show();
    }

    private static View row(MainActivity a, Section s, Runnable onTap) {
        return navRow(a, s.title(), s.summary(), onTap);
    }

    /** A tappable row: bold title, a mono line under it, and › (also used by the programmer). */
    static LinearLayout navRow(MainActivity a, String title, String sum, Runnable onTap) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(a.dp(14), a.dp(12), a.dp(10), a.dp(12));
        r.setBackground(Ui.box(a, Ui.SURFACE, Ui.BORDER, 12));
        r.setClickable(true);
        r.setOnClickListener(v -> onTap.run());
        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Ui.text);
        texts.addView(t);
        if (sum != null && !sum.isEmpty()) {
            TextView st = new TextView(a);
            st.setText(sum);
            st.setTextSize(12);
            st.setTypeface(Ui.mono());
            st.setTextColor(Ui.muted);
            st.setPadding(0, a.dp(2), 0, 0);
            texts.addView(st);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView chev = new TextView(a);
        chev.setText("›");
        chev.setTextSize(22);
        chev.setTextColor(Ui.accent);
        r.addView(chev);
        r.setContentDescription(title + (sum == null ? "" : ", " + sum));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = a.dp(8);
        r.setLayoutParams(lp);
        return r;
    }

    // ---- one section's page ----

    private static void showPage(MainActivity a, Section s, Runnable refreshList) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(20), 0, a.dp(20), a.dp(24));
        Supplier<String> save = s.build(a, box);
        String before = fingerprint(box);
        Dialog[] self = new Dialog[1];
        Runnable doSave = save == null ? null : () -> {
            String err = save.get();
            if (err != null) {
                a.toast(err);
                return;
            }
            self[0].dismiss();
            refreshList.run();
        };
        Runnable back = () -> {
            if (save == null || fingerprint(box).equals(before)) {
                self[0].dismiss();
                refreshList.run();
                return;
            }
            new AlertDialog.Builder(a).setTitle("Unsaved changes")
                    .setMessage("Save the changes to " + s.title() + "?")
                    .setPositiveButton("Save", (d, w) -> doSave.run())
                    .setNegativeButton("Discard", (d, w) -> { self[0].dismiss(); refreshList.run(); })
                    .setNeutralButton("Keep editing", null)
                    .show();
        };
        self[0] = fullScreen(a, s.title(), box, doSave, back);
        self[0].show();
    }

    /** A full-screen page: ‹ back, title, optional Save; the phone's back does the same as ‹. */
    private static Dialog fullScreen(MainActivity a, String title, LinearLayout content, Runnable save, Runnable back) {
        return page(a, title, content, true, save, back);
    }

    /** As fullScreen; scroll = false for content that scrolls itself (a list). */
    static Dialog page(MainActivity a, String title, View content, boolean scroll, Runnable save, Runnable back) {
        LinearLayout page = new LinearLayout(a);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Ui.BG);
        page.setFitsSystemWindows(true);

        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(8));
        Button b = a.button("‹", v -> back.run());
        b.setTextColor(Ui.accent);
        b.setTextSize(24);
        b.setPadding(0, 0, 0, a.dp(3));
        b.setContentDescription("Back");
        head.addView(b, new LinearLayout.LayoutParams(a.dp(44), a.dp(44)));
        TextView t = new TextView(a);
        t.setText(title);
        t.setTag("pageTitle");
        t.setTypeface(Ui.monoBold());
        t.setTextSize(20);
        t.setTextColor(Ui.accent);
        t.setPadding(a.dp(12), 0, a.dp(8), 0);
        t.setSingleLine(true);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (save != null) {
            Button sv = a.button("Save", v -> save.run());
            Ui.filled(sv, 12);
            head.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, a.dp(44)));
        }
        page.addView(head);

        if (scroll) {
            ScrollView sv = new ScrollView(a);
            sv.addView(content);
            page.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        } else {
            page.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        }

        Dialog d = new Dialog(a, android.R.style.Theme_Material_NoActionBar) {
            @Override
            @SuppressWarnings("deprecation")
            public void onBackPressed() { back.run(); }
        };
        d.setContentView(page);
        if (d.getWindow() != null) {
            d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            d.getWindow().setStatusBarColor(Ui.BG);
            d.getWindow().setNavigationBarColor(Ui.BG);
        }
        return d;
    }

    /** Everything editable on a page, as text: changed fingerprint = unsaved changes. */
    static String fingerprint(View v) {
        StringBuilder sb = new StringBuilder();
        walk(v, sb);
        return sb.toString();
    }

    private static void walk(View v, StringBuilder sb) {
        if (v instanceof EditText) sb.append("e:").append(((EditText) v).getText()).append('\u0001');
        else if (v instanceof CompoundButton) sb.append("c:").append(((CompoundButton) v).isChecked()).append('\u0001');
        else if (v instanceof SeekBar) sb.append("s:").append(((SeekBar) v).getProgress()).append('\u0001');
        if (v instanceof RadioGroup) sb.append("r:").append(((RadioGroup) v).getCheckedRadioButtonId()).append('\u0001');
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), sb);
        }
    }

    // ---- small parts for pages ----

    /** A heading inside a page. */
    static TextView heading(MainActivity a, String s) {
        TextView t = a.label(s);
        t.setTypeface(Ui.monoBold());
        t.setTextSize(12);
        t.setTextColor(Ui.accent);
        t.setPadding(0, a.dp(18), 0, a.dp(4));
        return t;
    }

    /** "What's this?": the long explanation, shown on a tap. */
    static View whatsThis(MainActivity a, String text) {
        LinearLayout w = new LinearLayout(a);
        w.setOrientation(LinearLayout.VERTICAL);
        TextView link = new TextView(a);
        link.setText("What's this?");
        link.setTextSize(13);
        link.setTextColor(Ui.accent);
        link.setPadding(0, a.dp(4), 0, a.dp(6));
        TextView body = a.label(text);
        body.setVisibility(View.GONE);
        link.setOnClickListener(v -> {
            boolean show = body.getVisibility() != View.VISIBLE;
            body.setVisibility(show ? View.VISIBLE : View.GONE);
            link.setText(show ? "Hide" : "What's this?");
        });
        w.addView(link);
        w.addView(body);
        return w;
    }

    static Button fullButton(MainActivity a, LinearLayout box, String text, View.OnClickListener l) {
        Button b = a.button(text, l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(48));
        lp.topMargin = a.dp(8);
        box.addView(b, lp);
        return b;
    }
}
