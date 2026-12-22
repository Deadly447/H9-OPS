package io.github.deadly447.h9ops;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.deadly447.h9prog.core.Channel;
import io.github.deadly447.h9prog.core.Clone;
import io.github.deadly447.h9prog.core.CsvImport;
import io.github.deadly447.h9prog.core.Image;
import io.github.deadly447.h9prog.core.ImageDiff;
import io.github.deadly447.h9prog.core.Link;
import io.github.deadly447.h9prog.core.RadioSettings;
import io.github.deadly447.h9prog.link.BleLink;
import io.github.deadly447.h9prog.link.UsbLink;

/**
 * Program the radio from H9 OPS: read it (Bluetooth with P2.5+, or USB-C), back it up,
 * edit channels and settings, import a CHIRP CSV, write it back and check it. The
 * programming itself is in io.github.deadly447.h9prog (clone protocol, channels, CSV import,
 * settings; tested against CHIRP in app/src/test); this is the app's screens for it.
 *
 * Over Bluetooth H9 OPS's own radio link is paused while programming (the radio takes one
 * phone connection), then started again. Writing uses the radio PIN H9 OPS keeps.
 */
final class Programmer {
    static final int REQ_OPEN = 47, REQ_SAVE = 48, REQ_CSV = 49;
    static final String USB_PERMISSION = "io.github.deadly447.h9ops.PROGRAMMER_USB";

    final MainActivity a;
    final Repo repo;
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    final Handler ui = new Handler(Looper.getMainLooper());

    Image image;               // what's being edited; kept while H9 OPS runs
    Image asRead;              // the radio as last read, compared or written; null for a file
    boolean changed, running, showEmpty;
    private boolean resumeLink;
    private Runnable afterUsb;
    private Dialog dlg;
    private TextView status, title, count;
    private ProgressBar bar;
    private final List<Integer> rows = new ArrayList<>();
    private BaseAdapter adapter;
    private String lastStatus = "Read the radio over Bluetooth or USB-C to start.";

    Programmer(MainActivity a, Repo repo) {
        this.a = a;
        this.repo = repo;
    }

    // ---- the page ---------------------------------------------------------------------

    void show() {
        if (dlg != null && dlg.isShowing()) return;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(16), 0, a.dp(16), 0);

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10));
        card.setBackground(Ui.box(a, Ui.SURFACE, Ui.BORDER, 12));
        status = new TextView(a);
        status.setTextSize(14);
        status.setTextColor(Ui.text);
        status.setText(lastStatus);
        card.addView(status);
        bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(ColorStateList.valueOf(Ui.accent));
        bar.setVisibility(running ? View.VISIBLE : View.GONE);
        card.addView(bar);
        box.addView(card);

        Button readBt = a.button("Read · Bluetooth", v -> { if (idle()) readBle(); });
        Button readUsb = a.button("Read · USB-C", v -> { if (idle()) withUsb(this::read); });
        Ui.outline(readBt);
        Ui.outline(readUsb);
        box.addView(row(readBt, readUsb));
        Button write = a.button("Write to radio", v -> { if (idle()) write(); });
        Ui.filled(write, 12);
        box.addView(row(write));
        box.addView(row(a.button("Open", v -> { if (idle()) open(); }), a.button("Save", v -> save()),
                a.button("Backups", v -> { if (idle()) backups(); })));
        box.addView(row(a.button("Radio settings", v -> { if (idle()) settings(); }),
                a.button("Import CSV", v -> { if (idle()) importCsv(); })));

        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        count = SettingsPages.heading(a, "CHANNELS");
        head.addView(count, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        CheckBox empty = new CheckBox(a);
        empty.setText("Show empty");
        empty.setTextColor(Ui.muted);
        empty.setChecked(showEmpty);
        empty.setOnCheckedChangeListener((b, on) -> { showEmpty = on; refresh(); });
        head.addView(empty);
        box.addView(head);

        ListView list = new ListView(a);
        list.setDivider(new android.graphics.drawable.ColorDrawable(Ui.DIVIDER));
        list.setDividerHeight(Math.max(1, a.dp(1)));
        adapter = new ChannelAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            if (image == null || !idle()) return;
            new ProgChannelPage(a, image, Channel.read(image, rows.get(pos)), c -> {
                c.write(image);
                changed = true;
                refresh();
            }).show();
        });
        box.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        dlg = SettingsPages.page(a, "Program radio", box, false, null, () -> {
            if (running) { a.toast("Busy: wait until it's done"); return; }
            dlg.dismiss();
        });
        title = dlg.getWindow() == null ? null : dlg.getWindow().getDecorView().findViewWithTag("pageTitle");
        IntentFilter f = new IntentFilter(USB_PERMISSION);
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(usbReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        else a.registerReceiver(usbReceiver, f);
        dlg.setOnDismissListener(d -> {
            try { a.unregisterReceiver(usbReceiver); } catch (IllegalArgumentException ignored) { }
        });
        dlg.show();
        refresh();
    }

    LinearLayout row(View... vs) {
        LinearLayout r = new LinearLayout(a);
        r.setPadding(0, a.dp(8), 0, 0);
        for (int i = 0; i < vs.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            if (i > 0) lp.leftMargin = a.dp(8);
            r.addView(vs[i], lp);
        }
        return r;
    }

    void refresh() {
        if (title != null) title.setText(image == null ? "Program radio"
                : image.model().model + (image.hasP2() ? " P2" : "") + (changed ? " *" : ""));
        rows.clear();
        int used = 0;
        if (image != null)
            for (int n = 1; n <= Image.CHANNELS; n++) {
                boolean e = Channel.read(image, n).empty;
                if (!e) used++;
                if (!e || showEmpty) rows.add(n);
            }
        if (count != null) count.setText(image == null ? "CHANNELS" : "CHANNELS · " + used + " USED");
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    final class ChannelAdapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return rows.get(i); }

        @Override public View getView(int i, View v, ViewGroup parent) {
            LinearLayout r;
            TextView l1, l2;
            if (v instanceof LinearLayout) {
                r = (LinearLayout) v;
                l1 = (TextView) r.getChildAt(0);
                l2 = (TextView) r.getChildAt(1);
            } else {
                r = new LinearLayout(a);
                r.setOrientation(LinearLayout.VERTICAL);
                r.setPadding(a.dp(4), a.dp(10), a.dp(4), a.dp(10));
                l1 = new TextView(a);
                l1.setTypeface(Ui.mono());
                l1.setTextSize(15);
                l2 = new TextView(a);
                l2.setTypeface(Ui.mono());
                l2.setTextSize(12);
                l2.setTextColor(Ui.muted);
                r.addView(l1);
                r.addView(l2);
            }
            Channel c = Channel.read(image, rows.get(i));
            if (c.empty) {
                l1.setText(String.format(Locale.US, "%03d  —", c.number));
                l1.setTextColor(Ui.OFF);
                l2.setVisibility(View.GONE);
            } else {
                l1.setText(String.format(Locale.US, "%03d  %-8s  %s", c.number, c.name, ProgChannelPage.mhz(c.rxHz)));
                l1.setTextColor(Ui.text);
                l2.setText(ProgChannelPage.details(c));
                l2.setVisibility(View.VISIBLE);
            }
            return r;
        }
    }

    void say(String s) {
        if (!s.equals(lastStatus) && !s.endsWith("%")) log("status: " + s);
        lastStatus = s;
        if (status != null) status.setText(s);
    }

    void post(Runnable r) { ui.post(r); }

    /** To the developer log (when it's on): the programmer's steps, retries and errors. */
    void log(String s) { repo.dev.log("PRG", s); }

    static String err(Exception e) {
        return e.getClass().getSimpleName() + ": " + (e.getMessage() == null ? "(no message)" : e.getMessage());
    }

    boolean idle() {
        if (running) a.toast("Busy: wait until it's done");
        return !running;
    }

    void busy(boolean on) {
        Dialog d = dlg;
        if (d != null && d.getWindow() != null) {
            if (on) d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else d.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (bar != null) {
            bar.setVisibility(on ? View.VISIBLE : View.GONE);
            bar.setProgress(0);
        }
    }

    void progress(int done, int total, String what) {
        post(() -> {
            if (bar != null) {
                bar.setMax(total);
                bar.setProgress(done);
            }
            say(what + "… " + (100 * done / Math.max(1, total)) + "%");
        });
    }

    // ---- H9 OPS's own radio link --------------------------------------------------------

    /** The radio takes one phone connection: stop H9 OPS's link first, then go on. */
    void releaseLink(Runnable then) {
        if (repo.state() == Repo.State.STOPPED) { then.run(); return; }
        resumeLink = true;
        log("pausing the app's radio link (state " + repo.state() + ")");
        say("Pausing H9 OPS's radio link…");
        RadioService.stop(a);
        long t0 = SystemClock.elapsedRealtime();
        Runnable[] wait = new Runnable[1];
        wait[0] = () -> {
            if (repo.state() == Repo.State.STOPPED || SystemClock.elapsedRealtime() - t0 > 6000)
                ui.postDelayed(then, 1500);          // the radio notices the disconnect
            else ui.postDelayed(wait[0], 200);
        };
        ui.postDelayed(wait[0], 200);
    }

    /** Starts H9 OPS's link again if programming stopped it. */
    /** " (this radio has P2.5)" when the app knows the radio's firmware, else "". */
    String hasFw() {
        String fw = repo.firmwareName();
        return fw == null ? "" : " (this radio has " + fw + ")";
    }

    void resumeLink() {
        if (!resumeLink) return;
        resumeLink = false;
        log("starting the app's radio link again");
        repo.markManualConnect();
        // a moment for Android to let go of the programmer's Bluetooth connection first
        // (straight away, the first try was refused: "phone closed the connection")
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (!running) RadioService.start(a);              // unless another job took the radio
        }, 2000);
    }

    // ---- connections ----------------------------------------------------------------------

    interface LinkJob { void run(Link link) throws Exception; }

    interface LinkMaker { Link make() throws Exception; }

    void runJob(LinkMaker maker, LinkJob job) {
        if (running) return;
        running = true;
        busy(true);
        say("Connecting…");
        BleLink.trace = this::log;
        worker.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            try (Link link = maker.make()) {
                log("connected over " + link.kind());
                job.run(link);
                log("job done in " + (SystemClock.elapsedRealtime() - t0) / 1000 + " s");
            } catch (Exception e) {
                log("job failed after " + (SystemClock.elapsedRealtime() - t0) / 1000 + " s: " + err(e));
                post(() -> say(e.getMessage() == null ? e.toString() : e.getMessage()));
            } finally {
                post(() -> {
                    running = false;
                    busy(false);
                    resumeLink();
                });
            }
        });
    }

    void readBle() { withBle(this::read); }

    /** Finds the radio H9 OPS is set up for (by address, or by name: P2 changes address at
     *  each start), pauses H9 OPS's link, and runs the job over Bluetooth. */
    @SuppressLint("MissingPermission")
    void withBle(LinkJob job) {
        String mac = repo.radioAddress(), name = repo.radioName();
        log("Bluetooth job: radio " + name + " " + mac + ", Android " + Build.VERSION.RELEASE + " (API "
                + Build.VERSION.SDK_INT + "), " + Build.MANUFACTURER + " " + Build.MODEL);
        if (mac == null) { say("Choose your radio in H9 OPS first (⋮ → Choose radio)."); return; }
        String[] perms = Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        for (String p : perms)
            if (a.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                say("H9 OPS needs its Bluetooth permission: connect to the radio once from the main screen.");
                return;
            }
        BluetoothAdapter ad = ((BluetoothManager) a.getSystemService(Context.BLUETOOTH_SERVICE)).getAdapter();
        if (ad == null || !ad.isEnabled()) { say("Turn Bluetooth on first."); return; }
        running = true;                 // nothing else starts while the link is handed over
        busy(true);
        releaseLink(() -> {
            BluetoothLeScanner sc = ad.getBluetoothLeScanner();
            if (sc == null) { running = false; busy(false); resumeLink(); say("Bluetooth isn't ready."); return; }
            say("Looking for " + (name != null ? name : mac) + "…");
            boolean[] done = new boolean[1];
            ScanCallback cb = new ScanCallback() {
                @Override public void onScanResult(int type, ScanResult r) {
                    BluetoothDevice d = r.getDevice();
                    String n = d.getName();
                    if (done[0] || !(mac.equalsIgnoreCase(d.getAddress()) || (name != null && name.equals(n)))) return;
                    done[0] = true;
                    try { sc.stopScan(this); } catch (RuntimeException ignored) { }
                    log("found " + n + " " + d.getAddress() + ", signal " + r.getRssi() + " dBm");
                    post(() -> {
                        running = false;
                        runJob(() -> new BleLink(a, d), job);
                    });
                }
            };
            sc.startScan(cb);
            ui.postDelayed(() -> {
                if (done[0]) return;
                done[0] = true;
                try { sc.stopScan(cb); } catch (RuntimeException ignored) { }
                log("radio not found in 12 s (Android 11 and older need Location on to find Bluetooth devices)");
                running = false;
                busy(false);
                resumeLink();
                say("Didn't find " + (name != null ? name : "the radio") + ". Is it on, with Bluetooth on, "
                        + "and nearby?");
            }, 12000);
        });
    }

    /** Runs a job over USB-C, asking for USB permission first if needed. */
    void withUsb(LinkJob job) {
        UsbManager um = (UsbManager) a.getSystemService(Context.USB_SERVICE);
        UsbDevice dev = um == null ? null : UsbLink.find(um);
        if (dev == null) {
            say("The phone doesn't see the radio on USB. Radio on normally (not in update mode)? "
                    + "If it still isn't seen, try a USB-A to C cable on a USB-C OTG adapter.");
            return;
        }
        log(String.format(Locale.US, "USB: %s %04X:%04X, permission %s", dev.getDeviceName(), dev.getVendorId(),
                dev.getProductId(), um.hasPermission(dev) ? "yes" : "asking"));
        if (!um.hasPermission(dev)) {
            afterUsb = () -> withUsb(job);
            Intent i = new Intent(USB_PERMISSION).setPackage(a.getPackageName());
            um.requestPermission(dev, PendingIntent.getBroadcast(a, 0, i,
                    PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            return;
        }
        runJob(() -> new UsbLink(um, dev), job);
    }

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            Runnable r = afterUsb;
            afterUsb = null;
            if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && r != null) r.run();
            else say("USB permission was not given.");
        }
    };

    // ---- read / write ---------------------------------------------------------------------

    Clone clone(Link link) {
        return new Clone(link).timeout(link instanceof BleLink ? 1000 : 500).trace(this::log);
    }

    void read(Link link) throws Exception {
        Image img = clone(link).download(this::progress);
        log("read " + describe(img));
        File f = backup(img, "read");
        post(() -> {
            image = img;
            asRead = img.copy();
            changed = false;
            refresh();
            say("Read " + img.model().model + (img.hasP2() ? " (P2 firmware)" : "") + " over "
                    + link.kind() + ". Backup: " + f.getName());
        });
    }

    void write() {
        if (image == null) { say("Read the radio or open a file first."); return; }
        for (int n = 1; n <= Image.CHANNELS; n++) {
            List<String> pr = Channel.read(image, n).problems(image.model());
            if (!pr.isEmpty()) { say("Channel " + n + ": " + pr.get(0)); return; }
        }
        Image toWrite = image.copy();
        boolean compare = asRead == null;
        new AlertDialog.Builder(a)
                .setTitle("Write to the radio?")
                .setMessage((compare
                        ? "This didn't come from reading this radio (a file or a backup): the radio is read "
                        + "first and you see what would change before anything is written."
                        : "The radio is read and backed up first, then this is written to it and read back "
                        + "to check. Keep the radio on and near until it says Done.")
                        + "\n\nOver Bluetooth, H9 OPS's radio link pauses meanwhile; writing uses the radio PIN "
                        + "saved in H9 OPS.")
                .setPositiveButton("Bluetooth", (d, w) -> withBle(link -> {
                    if (compare) compareJob(link, toWrite, true); else writeJob(link, toWrite);
                }))
                .setNeutralButton("USB-C", (d, w) -> withUsb(link -> {
                    if (compare) compareJob(link, toWrite, false); else writeJob(link, toWrite);
                }))
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Reads the radio and shows what writing toWrite would change; Write goes on from there.
     *  A file or backup for another model or mode is refused. */
    void compareJob(Link link, Image toWrite, boolean ble) throws Exception {
        Image radio = clone(link).download((d, t, w) -> progress(d, t, "Reading the radio"));
        ImageDiff diff = ImageDiff.of(toWrite, radio);
        log("compare: radio " + describe(radio) + "; " + (diff.otherRadio ? "other model or mode"
                : diff.channels.size() + " channels, " + diff.settings.size() + " settings, "
                + diff.blocks + " blocks differ"));
        post(() -> {
            if (diff.otherRadio) {
                say(diff.text(0));
                new AlertDialog.Builder(a).setTitle("Not this radio").setMessage(diff.text(0))
                        .setPositiveButton("OK", null).show();
                return;
            }
            if (diff.same()) {
                asRead = radio;
                say("Nothing to write: the radio already holds this.");
                return;
            }
            int n = diff.channels.size() + diff.settings.size();
            say("Read the radio: " + (n == 0 ? "its memory differs from this" : n + (n == 1 ? " change" : " changes"))
                    + " to write.");
            new AlertDialog.Builder(a).setTitle("Write these changes?")
                    .setMessage(diff.text(8) + "\n\nThe radio is backed up again just before writing.")
                    .setPositiveButton("Write", (d, w) -> {
                        asRead = radio;
                        if (ble) withBle(l -> writeJob(l, toWrite)); else withUsb(l -> writeJob(l, toWrite));
                    })
                    .setNegativeButton("Cancel", null).show();
        });
    }

    void writeJob(Link link, Image toWrite) throws Exception {
        String saved = link instanceof BleLink ? repo.radioPin() : null;
        String pin = saved == null ? "" : saved;
        Image img = toWrite;
        Clone c = clone(link);
        log("write: PIN " + (pin.isEmpty() ? "none saved" : "saved (" + pin.length() + " digits)"));
        Image before = c.download((d, t, w) -> progress(d, t, "Backing up"));
        log("radio before the write: " + describe(before));
        File f = backup(before, "before-write");
        ImageDiff kind = ImageDiff.of(img, before);
        if (kind.otherRadio) throw new Exception(kind.text(0) + " (backup: " + f.getName() + ")");
        Image base = asRead;
        List<Integer> moved = base == null ? null : Clone.differences(base, before);
        if (moved == null || !moved.isEmpty()) {
            log("radio changed since it was read: " + (moved == null ? "nothing read" : moved.size() + " blocks"));
            post(() -> asRead = null);
            throw new Exception("The radio isn't as it was when it was read" + (moved == null ? ""
                    : " (" + moved.size() + (moved.size() == 1 ? " block differs" : " blocks differ")
                    + ", e.g. changed on the keypad)") + ". Nothing was written (backup: " + f.getName()
                    + "). Tap Write again to see what would change.");
        }
        if (link instanceof BleLink && !pin.isEmpty()) {
            post(() -> say("Unlocking with the radio PIN…"));
            char r = ((BleLink) link).unlock(pin);
            log("PIN unlock answer: " + (r == 0 ? "none" : String.valueOf(r)));
            if (r == 'B') throw new Exception("The radio says the PIN saved in H9 OPS is wrong. Nothing was "
                    + "written (backup: " + f.getName() + "). Fix it in Settings → Radio.");
            if (r == 'X') throw new Exception("Too many wrong PINs. Confirm APRS Mute in the radio's menu, "
                    + "or restart the radio, then try again.");
            if (r != 'U') throw new Exception("No answer to the PIN. Is the radio on P2.5 or newer? Nothing "
                    + "was written.");
        }
        boolean usb = link instanceof UsbLink;
        img = Clone.withEraseTail(img, before);
        List<Integer> plan = Clone.plan(img, before, usb);
        byte[] window = img.hasP2() && before.hasP2() ? RadioSettings.p2Block(img) : null;
        boolean windowChanged = window != null && !Arrays.equals(window, RadioSettings.p2Block(before));
        boolean windowWritable = usb || RadioSettings.p2WindowOverBluetooth(before);
        log("write plan: " + plan.size() + " blocks" + (plan.isEmpty() ? "" : String.format(Locale.US,
                " (0x%04X-0x%04X)", plan.get(0), plan.get(plan.size() - 1))) + "; P2 window "
                + (window == null ? "none" : windowChanged ? (windowWritable ? "changed, writing" : "changed, not over Bluetooth before P2.6")
                : "unchanged"));
        if (plan.isEmpty() && !(windowChanged && windowWritable)) {
            String why = windowChanged ? " P2 settings over Bluetooth need P2.6 firmware" + hasFw()
                    + ": write them over USB-C, or update the radio." : "";
            post(() -> {
                asRead = before;
                if (!windowChanged) changed = false;
                refresh();
                say((windowChanged ? "Nothing written." : "Nothing to write: the radio already holds this.")
                        + why + " Backup: " + f.getName() + ".");
            });
            return;
        }
        final Image want = img;
        String p2note = "";
        if (windowChanged && windowWritable) {
            post(() -> say("Writing the P2 settings…"));
            byte[] back = c.writeWindow(window);
            if (!RadioSettings.p2Took(window, back))
                throw new Exception("The radio didn't take the P2 settings (read back differs). Nothing "
                        + "else was written. Backup: " + f.getName() + ".");
            p2note = " P2 settings written.";
        } else if (windowChanged) {
            p2note = " P2 settings NOT written: over Bluetooth that needs P2.6 firmware" + hasFw()
                    + "; write them over USB-C, or update the radio.";
        }
        if (!plan.isEmpty()) {
            try {
                c.writeBlocks(want, plan, (d, t, w) -> progress(d, t, "Writing"));
                // The radio ACKs a block whether or not its flash took it: read back, rewrite what differs.
                for (int pass = 1; ; pass++) {
                    Image back = c.download((d, t, w) -> progress(d, t, "Checking"));
                    List<Integer> bad = Clone.differences(want, back);
                    log("check " + pass + ": " + (bad.isEmpty() ? "all blocks match"
                            : bad.size() + String.format(Locale.US, " differ (first 0x%04X)", bad.get(0))));
                    if (bad.isEmpty()) break;
                    if (pass > 3) throw new IOException(bad.size() + " blocks still don't match after "
                            + "3 rewrites (first at 0x" + Integer.toHexString(bad.get(0)) + ")");
                    if (link instanceof BleLink && !pin.isEmpty() && ((BleLink) link).unlock(pin) != 'U')
                        throw new IOException("The radio didn't take the PIN again");
                    c.writeBlocks(want, Clone.plan(want, back, usb), (d, t, w) -> progress(d, t, "Rewriting"));
                }
            } catch (IOException e) {
                String hint = link instanceof BleLink && pin.isEmpty()
                        ? " If the radio has a PIN, save it in H9 OPS (Settings → Radio) and write again." : "";
                throw new Exception(e.getMessage() + "." + hint + " The radio as it was is backed up as "
                        + f.getName() + ".");
            }
        }
        final String note = p2note;
        final boolean all = !note.contains("NOT");
        final Image now = want;
        post(() -> {
            asRead = now.copy();
            if (all) changed = false;
            refresh();
            say("Done: written over " + link.kind() + " and checked by reading it back." + note
                    + " The radio as it was is backed up as " + f.getName() + ".");
        });
    }

    /** Model, ident and P2 features, for the log. */
    static String describe(Image img) {
        StringBuilder b = new StringBuilder(img.model().model).append(", ident ");
        for (int i = 0; i < Image.IDENT_LEN; i++) b.append(String.format("%02X", img.bytes()[i] & 0xFF));
        if (img.hasP2()) b.append(", P2 features ").append(img.bytes()[Image.IDENT_LEN + Image.MEMSIZE + 3] & 0xFF);
        else b.append(", no P2 window");
        return b.toString();
    }

    // ---- files ----------------------------------------------------------------------------

    File backupDir() {
        File d = new File(a.getFilesDir(), "programmer-backups");
        d.mkdirs();
        return d;
    }

    File backup(Image img, String why) throws IOException {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File f = new File(backupDir(), "H9-" + stamp + "-" + why + ".img");
        try (OutputStream o = new FileOutputStream(f)) {
            o.write(img.toImg("H9 OPS"));
        }
        return f;
    }

    void backups() {
        File[] fs = backupDir().listFiles();
        if (fs == null || fs.length == 0) {
            say("No backups yet: one is made on every read and before every write.");
            return;
        }
        Arrays.sort(fs, (x, y) -> y.getName().compareTo(x.getName()));
        String[] names = new String[fs.length];
        for (int i = 0; i < fs.length; i++) names[i] = fs[i].getName();
        new AlertDialog.Builder(a).setTitle("Backups (newest first)")
                .setItems(names, (d, i) -> confirmDiscard(() -> {
                    try (InputStream in = new FileInputStream(fs[i])) {
                        load(readUpTo(in, 1 << 20), fs[i].getName());
                    } catch (Exception e) {
                        say(e.getMessage());
                    }
                }))
                .setNegativeButton("Close", null).show();
    }

    void open() {
        confirmDiscard(() -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            try { a.startActivityForResult(i, REQ_OPEN); }
            catch (RuntimeException e) { say("No file picker on this phone."); }
        });
    }

    void save() {
        if (image == null) { say("Nothing to save yet."); return; }
        String stamp = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream")
                .putExtra(Intent.EXTRA_TITLE, "TIDRADIO_" + image.model().model + "_" + stamp + ".img");
        try { a.startActivityForResult(i, REQ_SAVE); }
        catch (RuntimeException e) { say("No file picker on this phone."); }
    }

    void settings() {
        if (image == null) { say("Read the radio (or open a saved image) first."); return; }
        new ProgSettings(a, image, () -> { changed = true; refresh(); }).show();
    }

    void importCsv() {
        if (image == null) {
            say("Read the radio (or open a saved image) first: the channels are added to it.");
            return;
        }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/csv", "text/comma-separated-values",
                        "text/plain", "application/csv", "application/vnd.ms-excel", "application/octet-stream"});
        try { a.startActivityForResult(i, REQ_CSV); }
        catch (RuntimeException e) { say("No file picker on this phone."); }
    }

    /** From MainActivity.onActivityResult; true if it was one of ours. */
    boolean onResult(int req, int result, Intent data) {
        if (req != REQ_OPEN && req != REQ_SAVE && req != REQ_CSV) return false;
        if (result != android.app.Activity.RESULT_OK || data == null || data.getData() == null) return true;
        Uri u = data.getData();
        try {
            if (req == REQ_CSV) {
                byte[] raw;
                try (InputStream in = a.getContentResolver().openInputStream(u)) {
                    raw = readUpTo(in, 2_000_001);
                }
                if (raw.length > 2_000_000) { say("That file is too big for a channel list."); return true; }
                previewCsv(new String(raw, StandardCharsets.UTF_8), displayName(u));
            } else if (req == REQ_OPEN) {
                try (InputStream in = a.getContentResolver().openInputStream(u)) {
                    load(readUpTo(in, 1 << 20), displayName(u));
                }
            } else {
                try (OutputStream o = a.getContentResolver().openOutputStream(u, "wt")) {
                    o.write(image.toImg("H9 OPS"));
                }
                changed = false;
                refresh();
                say("Saved. It opens in desktop CHIRP too (TIDRADIO TD-H9).");
            }
        } catch (Exception e) {
            say(e.getMessage());
        }
        return true;
    }

    /** Shows what the CSV would do; changes the channels here only on Import. */
    void previewCsv(String text, String name) {
        CsvImport.Parsed parsed = CsvImport.parse(text);
        if (parsed.rows.isEmpty()) {
            say(name + " has no channels CHIRP could read"
                    + (parsed.unreadable.isEmpty() ? "." : ": " + parsed.unreadable.get(0)));
            return;
        }
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(20), a.dp(4), a.dp(20), 0);
        RadioGroup where = new RadioGroup(a);
        RadioButton empty = new RadioButton(a), numbers = new RadioButton(a);
        empty.setId(6100);
        empty.setText("Empty channels, starting at the first");
        numbers.setId(6101);
        numbers.setText(parsed.numbered ? "The channel numbers in the file" : "The file has no channel numbers");
        numbers.setEnabled(parsed.numbered);
        where.addView(empty);
        where.addView(numbers);
        where.check(6100);
        box.addView(where);
        TextView info = new TextView(a);
        info.setTypeface(Ui.mono());
        info.setTextSize(12);
        info.setTextColor(Ui.text);
        info.setPadding(0, a.dp(8), 0, 0);
        ScrollView sv = new ScrollView(a);
        sv.addView(info);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(280)));
        CsvImport.Plan[] plan = new CsvImport.Plan[1];
        Runnable update = () -> {
            plan[0] = CsvImport.plan(image, parsed, where.getCheckedRadioButtonId() == 6101);
            info.setText(describe(parsed, plan[0]));
        };
        where.setOnCheckedChangeListener((g, id) -> update.run());
        update.run();
        new AlertDialog.Builder(a).setTitle("Import " + name).setView(box)
                .setPositiveButton("Import", (d, w) -> {
                    CsvImport.Plan pl = plan[0];
                    if (pl.placed.isEmpty()) { say("Nothing in " + name + " could go on the radio."); return; }
                    CsvImport.apply(image, pl);
                    changed = true;
                    refresh();
                    say("Added " + pl.placed.size() + " channel" + (pl.placed.size() == 1 ? "" : "s") + " from "
                            + name + ". Nothing is on the radio until you write it.");
                })
                .setNegativeButton("Cancel", null).show();
    }

    static String describe(CsvImport.Parsed parsed, CsvImport.Plan plan) {
        StringBuilder b = new StringBuilder();
        int n = plan.placed.size(), over = plan.overwrites();
        if (n == 0) b.append("None of the rows can go on the radio.\n");
        else {
            int lo = Integer.MAX_VALUE, hi = 0;
            for (CsvImport.Placed p : plan.placed) {
                lo = Math.min(lo, p.channel.number);
                hi = Math.max(hi, p.channel.number);
            }
            b.append(n).append(n == 1 ? " channel" : " channels").append(" go to ")
                    .append(lo == hi ? "channel " + lo : "channels " + lo + "-" + hi).append(".\n");
            if (over > 0) b.append("⚠ ").append(over).append(over == 1 ? " of them replaces a channel"
                    : " of them replace channels").append(" you have now.\n");
        }
        List<CsvImport.Problem> skipped = new ArrayList<>(plan.refused);
        skipped.addAll(parsed.unreadable);
        skipped.addAll(parsed.replaced);
        if (!skipped.isEmpty()) {
            skipped.sort((x, y) -> Integer.compare(x.line, y.line));
            b.append("\nLeft out (").append(skipped.size()).append("):\n");
            for (CsvImport.Problem p : skipped) b.append("• ").append(p).append('\n');
        }
        if (n > 0) {
            b.append("\nChannels:\n");
            for (CsvImport.Placed p : plan.placed)
                b.append(ProgChannelPage.summary(p.channel)).append(p.overwrites ? "  (replaces)" : "").append('\n');
        }
        return b.toString();
    }

    static byte[] readUpTo(InputStream in, int max) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while (out.size() < max && (n = in.read(buf, 0, Math.min(buf.length, max - out.size()))) > 0)
            out.write(buf, 0, n);
        return out.toByteArray();
    }

    String displayName(Uri u) {
        try (android.database.Cursor c = a.getContentResolver().query(u,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (RuntimeException ignored) {
            // fall back to the path
        }
        return u.getLastPathSegment();
    }

    void load(byte[] file, String name) {
        try {
            image = Image.fromImg(file);
            asRead = null;
            changed = false;
            refresh();
            say("Opened " + name + " (" + image.model().model + ").");
        } catch (IllegalArgumentException e) {
            say(e.getMessage());
        }
    }

    void confirmDiscard(Runnable r) {
        if (!changed) { r.run(); return; }
        new AlertDialog.Builder(a).setMessage("Your changes haven't been written or saved. Drop them?")
                .setPositiveButton("Drop", (d, w) -> r.run()).setNegativeButton("Keep", null).show();
    }
}
