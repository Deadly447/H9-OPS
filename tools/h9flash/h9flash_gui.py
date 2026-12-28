#!/usr/bin/env python3
"""H9 OPS Desktop: the firmware flasher (h9flash) and the map maker (h9maps) in one window, on
Linux and Windows. Firmware tab below; the APRS CHIP tab is h9aprs_gui.py (Linux), the Maps tab
h9maps_gui.py.

Open a .fw file, put the radio in update mode (off, USB-C cable in, hold PTT + 3 while turning
it on), and the window finds it. Probe asks the radio its name and nothing else; Read info
starts the flash loader in the radio's RAM and reads the chip key and flash size; Back up saves
the whole flash; Update backs up, writes, reads back, compares and restarts the radio.

The FIRMWARE card lists the newest .fw files from Brave's downloads (~/snap/brave), ~/Downloads,
~/h9-firmware and the last folder opened, loads the newest when the window opens and any new
download while it is open. OPEN… uses Ubuntu's own file window (zenity) when it is there, and
Windows' own Open/Save windows on Windows.

Every check and limit is h9flash.py's own: this file only drives it.
"""
from __future__ import annotations

import ctypes
import hashlib
import json
import os
import queue
import shutil
import stat
import subprocess
import sys
import threading
import time
import tkinter as tk
from tkinter import filedialog, font as tkfont, ttk

sys.path.insert(0, os.path.dirname(os.path.realpath(__file__)))
import h9flash as hf  # noqa: E402
import h9aprs_gui  # noqa: E402
import h9maps_gui  # noqa: E402
import h9prog_gui  # noqa: E402
import h9help_gui  # noqa: E402

APP = "H9 OPS Desktop"
VERSION = "0.7.0"

# the H9 OPS desktop look
BG, SURFACE, BORDER, CHIP = "#000000", "#0D0D0D", "#262626", "#333333"
TEXT, MUTED, OFF = "#EDEDED", "#9A9A9A", "#555555"
ACCENT, OK, WARN, RED = "#FFB000", "#34C759", "#E65100", "#FF453A"

STAGES = {"reading": "READING FLASH", "erasing": "ERASING", "writing": "WRITING", "checking": "CHECKING"}
WAITING = "Radio off, USB-C cable in, hold PTT + 3 while turning it on."

# where downloaded firmware lands: (folder, how many folders deep to look)
FW_ROOTS = (("~/snap/brave", 4), ("~/Downloads", 2), ("~/h9-firmware", 2), ("~/Desktop", 1))
FW_MAX_SIZE = 4 << 20            # a TD-H9 .fw is under 1 MiB; anything far bigger isn't one
SCAN_BUDGET = 20000              # folder entries looked at per scan, so a huge folder can't stall it
RECENT_ROWS = 5
SCAN_MS = 4000


def config_path():
    if sys.platform == "win32":
        return os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~"), "h9flash", "gui.json")
    return os.path.expanduser("~/.config/h9flash/gui.json")
HERE = getattr(sys, "_MEIPASS", os.path.dirname(os.path.realpath(__file__)))   # bundled files (.exe)


def find_firmware(extra_dirs=(), limit=RECENT_ROWS):
    """Newest .fw files first, as [(path, mtime, size)].

    Only regular files: links are not followed (in or out of a folder), hidden folders
    (browser profiles, caches) are skipped and the same file seen twice counts once."""
    roots = [(os.path.normpath(os.path.expanduser(r)), d) for r, d in FW_ROOTS] + \
        [(os.path.normpath(d), 1) for d in extra_dirs if d]
    seen, found, budget = set(), [], SCAN_BUDGET
    for root, depth in roots:
        if not os.path.isdir(root) or os.path.islink(root):
            continue
        base = root.rstrip(os.sep).count(os.sep)
        for dirpath, dirs, files in os.walk(root, followlinks=False):
            budget -= len(dirs) + len(files)
            if budget < 0:
                break
            if dirpath.count(os.sep) - base >= depth:
                dirs[:] = []
            else:
                dirs[:] = [d for d in dirs if not d.startswith(".")]
            for name in files:
                if not name.lower().endswith(".fw"):
                    continue
                path = os.path.join(dirpath, name)
                try:
                    st = os.lstat(path)
                except OSError:
                    continue
                if not stat.S_ISREG(st.st_mode) or not 0 < st.st_size <= FW_MAX_SIZE:
                    continue
                if (st.st_dev, st.st_ino) in seen:
                    continue
                seen.add((st.st_dev, st.st_ino))
                found.append((st.st_mtime, path, st.st_size))
    found.sort(reverse=True)
    return [(p, m, n) for m, p, n in found[:limit]]


def where(path):
    """Where a file is, in a few words."""
    home = os.path.expanduser("~")
    d = os.path.dirname(path)
    brave = os.path.join(home, "snap", "brave") + os.sep
    if d.startswith(brave):
        sub = os.path.basename(d)
        return "Brave downloads" if sub == "Downloads" else f"Brave · {sub}"
    if d == os.path.join(home, "Downloads"):
        return "Downloads"
    return "~" + d[len(home):] if d == home or d.startswith(home + os.sep) else d


def tilde(path):
    home = os.path.expanduser("~")
    return "~" + path[len(home):] if path.startswith(home + os.sep) else path


def age(mtime, now=None):
    s = max(0, (now or time.time()) - mtime)
    if s < 90:
        return "just now"
    if s < 3600:
        return f"{int(s // 60)} min ago"
    if s < 86400:
        return f"{int(s // 3600)} h ago"
    if s < 7 * 86400:
        return f"{int(s // 86400)} d ago"
    return time.strftime("%b %d", time.localtime(mtime))


FW_TYPES = (("TD-H9 firmware (*.fw)", "*.fw *.FW"),)


def zenity_args(zenity, save, title, initial, types=FW_TYPES):
    """Ubuntu's file window: open a file of the given types, or save a backup."""
    a = [zenity, "--file-selection", f"--title={title}", f"--filename={initial}"]
    if save:
        a.append("--save")
    else:
        a += [f"--file-filter={label} | {pats}" for label, pats in types] + ["--file-filter=All files | *"]
    return a


def load_config():
    try:
        with open(config_path()) as f:
            c = json.load(f)
        return c if isinstance(c, dict) else {}
    except (OSError, ValueError):
        return {}


def save_config(c):
    path = config_path()
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path + ".tmp", "w") as f:
            json.dump(c, f)
        os.replace(path + ".tmp", path)
    except OSError:
        pass


class App:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.q: queue.Queue = queue.Queue()
        self.fw: hf.Firmware | None = None
        self.dev_path: str | None = None
        self.sg = None
        self.radio: hf.Radio | None = None
        self.identity_ok = False
        self.wrong_radio = False
        self.busy = False
        self.writing = False
        self.watch_error = ""
        self.picking = False
        self.config = load_config()
        self.recent: list = []
        self.known: set | None = None      # files seen by the first scan (None: no scan yet)
        self.scanning = False
        self._rows: list = []

        fams = set(tkfont.families(root))
        mono = next((f for f in ("JetBrains Mono", "Cascadia Mono", "Consolas", "DejaVu Sans Mono",
                                 "Liberation Mono", "Monospace")
                     if f in fams), "TkFixedFont")
        self.f_title = (mono, 20, "bold")
        self.f_head = (mono, 9, "bold")
        self.f_body = (mono, 11)
        self.f_bold = (mono, 11, "bold")
        self.f_big = (mono, 13, "bold")
        self.f_log = (mono, 10)

        root.title(APP)
        try:
            self._icon = tk.PhotoImage(file=os.path.join(HERE, "h9flash.png"))
            root.iconphoto(True, self._icon)
        except tk.TclError:
            pass
        root.configure(bg=BG)
        root.minsize(980 if root.winfo_screenwidth() >= 1000 else 820, 700)
        if root.winfo_screenheight() >= 960:
            root.geometry("1060x920" if root.winfo_screenwidth() >= 1200 else "900x920")
        self._styles()
        self._build()
        self._draw_recent()
        self.log("Pick a .fw file (newest download is loaded for you), then put the radio in update mode.",
                 "muted")
        self.log(WAITING, "muted")
        self._refresh()
        root.protocol("WM_DELETE_WINDOW", self._on_close)
        root.after(100, self._pump)
        root.after(300, self._watch)
        root.after(200, self._scan)

    # ---------------------------------------------------------------- look
    def _styles(self):
        st = ttk.Style(self.root)
        st.theme_use("clam")
        st.configure("Amber.Horizontal.TProgressbar", troughcolor=SURFACE, background=ACCENT,
                     bordercolor=BORDER, lightcolor=ACCENT, darkcolor=ACCENT, thickness=14)
        st.configure("Dark.Vertical.TScrollbar", background=CHIP, troughcolor=BG, bordercolor=BG,
                     arrowcolor=MUTED, lightcolor=CHIP, darkcolor=CHIP)
        st.map("Dark.Vertical.TScrollbar", background=[("disabled", SURFACE), ("active", BORDER)],
               arrowcolor=[("disabled", OFF)])

    def _card(self, parent, title):
        outer = tk.Frame(parent, bg=SURFACE, highlightthickness=1, highlightbackground=BORDER)
        outer.pack(fill="x", padx=16, pady=(0, 10))
        tk.Label(outer, text=title, bg=SURFACE, fg=MUTED, font=self.f_head).pack(anchor="w", padx=12, pady=(8, 2))
        inner = tk.Frame(outer, bg=SURFACE)
        inner.pack(fill="x", padx=12, pady=(0, 10))
        return inner

    def _button(self, parent, text, cmd, primary=False):
        b = tk.Button(parent, text=text, command=cmd, font=self.f_big if primary else self.f_bold,
                      bg=ACCENT if primary else CHIP, fg="#000000" if primary else TEXT,
                      activebackground="#FFC233" if primary else BORDER,
                      activeforeground="#000000" if primary else TEXT,
                      disabledforeground=OFF, relief="flat", bd=0, highlightthickness=0,
                      padx=18 if primary else 14, pady=8 if primary else 5, cursor="hand2")
        return b

    def _check(self, parent, text, var):
        return tk.Checkbutton(parent, text=text, variable=var, bg=SURFACE, fg=TEXT, font=self.f_body,
                              selectcolor=BG, activebackground=SURFACE, activeforeground=TEXT,
                              highlightthickness=0, bd=0, anchor="w")

    # ---------------------------------------------------------------- layout
    def _build(self):
        top = tk.Frame(self.root, bg=BG)
        top.pack(fill="x", padx=16, pady=(14, 6))
        tk.Label(top, text="H9 OPS DESKTOP", bg=BG, fg=ACCENT, font=self.f_title).pack(side="left")
        system = "Windows" if hf.IS_WINDOWS else "Linux"
        tk.Label(top, text=f"  TD-H9 · {system} · v{VERSION}", bg=BG, fg=MUTED,
                 font=self.f_body).pack(side="left", pady=(8, 0))

        tabs = tk.Frame(self.root, bg=BG)
        tabs.pack(fill="x", padx=16, pady=(0, 10))
        self.pages_box = tk.Frame(self.root, bg=BG)
        self.pages_box.pack(fill="x")
        self.pages, self.tab_buttons = {}, {}
        for key, label in (("firmware", "FIRMWARE"), ("program", "PROGRAM"), ("aprs", "APRS CHIP"),
                           ("maps", "MAPS"), ("help", "HELP")):
            b = tk.Button(tabs, text=label, command=lambda k=key: self.show_page(k), font=self.f_bold,
                          relief="flat", bd=0, highlightthickness=0, padx=16, pady=6, cursor="hand2",
                          bg=SURFACE, fg=MUTED, activebackground=BORDER, activeforeground=TEXT)
            b.pack(side="left", padx=(0, 6))
            self.tab_buttons[key] = b
            self.pages[key] = tk.Frame(self.pages_box, bg=BG)
        fw = self.pages["firmware"]

        # firmware
        c = self._card(fw, "FIRMWARE")
        row = tk.Frame(c, bg=SURFACE)
        row.pack(fill="x")
        self.b_open = self._button(row, "OPEN…", self.on_open)
        self.b_open.pack(side="left")
        self.l_file = tk.Label(row, text="no file", bg=SURFACE, fg=MUTED, font=self.f_bold, anchor="w")
        self.l_file.pack(side="left", padx=12, fill="x", expand=True)
        self.l_fwstat = tk.Label(c, text="", bg=SURFACE, fg=MUTED, font=self.f_body, anchor="w", justify="left")
        self.l_fwstat.pack(fill="x", pady=(6, 0))
        tk.Label(c, text="RECENT DOWNLOADS · click one to load it", bg=SURFACE, fg=MUTED,
                 font=self.f_head).pack(anchor="w", pady=(10, 2))
        self.recent_box = tk.Frame(c, bg=SURFACE)
        self.recent_box.pack(fill="x")

        # radio
        c = self._card(fw, "RADIO")
        row = tk.Frame(c, bg=SURFACE)
        row.pack(fill="x")
        self.l_dot = tk.Label(row, text="●", bg=SURFACE, fg=OFF, font=self.f_big)
        self.l_dot.pack(side="left")
        self.l_radio = tk.Label(row, text="WAITING FOR UPDATE MODE", bg=SURFACE, fg=TEXT, font=self.f_big)
        self.l_radio.pack(side="left", padx=(6, 0))
        self.l_hint = tk.Label(c, text=WAITING, bg=SURFACE, fg=MUTED, font=self.f_body, anchor="w")
        self.l_hint.pack(fill="x", pady=(2, 6))
        grid = tk.Frame(c, bg=SURFACE)
        grid.pack(fill="x")
        self.fields = {}
        for i, (key, label) in enumerate((("device", "DEVICE"), ("usb", "USB ID"), ("reports", "REPORTS"),
                                          ("mode", "MODE"), ("key", "CHIP KEY"), ("flash", "FLASH"))):
            tk.Label(grid, text=label, bg=SURFACE, fg=MUTED, font=self.f_head, width=9, anchor="w").grid(
                row=i // 2, column=(i % 2) * 2, sticky="w", pady=2)
            v = tk.Label(grid, text="—", bg=SURFACE, fg=TEXT, font=self.f_body, anchor="w")
            v.grid(row=i // 2, column=(i % 2) * 2 + 1, sticky="w", padx=(0, 16))
            grid.columnconfigure((i % 2) * 2 + 1, weight=1, uniform="v")
            self.fields[key] = v
        row = tk.Frame(c, bg=SURFACE)
        row.pack(fill="x", pady=(8, 0))
        self.b_probe = self._button(row, "PROBE", self.on_probe)
        self.b_info = self._button(row, "READ INFO", self.on_info)
        self.b_backup = self._button(row, "BACK UP…", self.on_backup)
        for b in (self.b_probe, self.b_info, self.b_backup):
            b.pack(side="left", padx=(0, 8))
        tk.Label(row, text="probe: name only · read info / back up: no writing", bg=SURFACE, fg=MUTED,
                 font=self.f_head).pack(side="left", padx=6)
        if hf.IS_WINDOWS and not hf.is_admin():
            row = tk.Frame(c, bg=SURFACE)
            row.pack(fill="x", pady=(8, 0))
            tk.Label(row, text="Flashing needs administrator: Windows only lets programs reach the radio with it.",
                     bg=SURFACE, fg=WARN, font=self.f_body).pack(side="left")
            self._button(row, "RESTART AS ADMINISTRATOR", self.restart_as_admin).pack(side="right")

        # update
        c = self._card(fw, "UPDATE")
        row = tk.Frame(c, bg=SURFACE)
        row.pack(fill="x")
        opts = tk.Frame(row, bg=SURFACE)
        opts.pack(side="left", fill="x", expand=True)
        self.v_backup = tk.BooleanVar(value=True)
        self.v_reset = tk.BooleanVar(value=True)
        self._check(opts, f"Back up the whole flash first ({tilde(os.path.join(os.path.expanduser('~'), 'h9-backups'))})", self.v_backup).pack(anchor="w")
        self._check(opts, "Restart the radio when done", self.v_reset).pack(anchor="w")
        self.b_update = self._button(row, "UPDATE", self.on_update, primary=True)
        self.b_update.pack(side="right")
        prow = tk.Frame(c, bg=SURFACE)
        prow.pack(fill="x", pady=(10, 0))
        self.l_stage = tk.Label(prow, text="", bg=SURFACE, fg=ACCENT, font=self.f_head, width=14, anchor="w")
        self.l_stage.pack(side="left")
        self.pb = ttk.Progressbar(prow, style="Amber.Horizontal.TProgressbar", maximum=100)
        self.pb.pack(side="left", fill="x", expand=True)
        self.l_pct = tk.Label(prow, text="", bg=SURFACE, fg=TEXT, font=self.f_body, width=5, anchor="e")
        self.l_pct.pack(side="left")

        self.prog = h9prog_gui.ProgramPage(self, self.pages["program"])
        self.aprs = h9aprs_gui.AprsPage(self, self.pages["aprs"], FW_ROOTS)
        self.maps = h9maps_gui.MapsPage(self, self.pages["maps"])
        self.help = h9help_gui.HelpPage(self, self.pages["help"])

        # log (all tabs)
        lf = self.log_box = tk.Frame(self.root, bg=BG)
        lf.pack(fill="both", expand=True, padx=16, pady=(0, 14))
        tk.Label(lf, text="LOG", bg=BG, fg=MUTED, font=self.f_head).pack(anchor="w")
        box = tk.Frame(lf, bg=BG, highlightthickness=1, highlightbackground=BORDER)
        box.pack(fill="both", expand=True)
        self.t_log = tk.Text(box, bg=BG, fg=TEXT, font=self.f_log, relief="flat", bd=0, height=9,
                             insertbackground=TEXT, wrap="word", padx=8, pady=6, state="disabled")
        sb = ttk.Scrollbar(box, style="Dark.Vertical.TScrollbar", command=self.t_log.yview)
        self.t_log.configure(yscrollcommand=sb.set)
        sb.pack(side="right", fill="y")
        self.t_log.pack(side="left", fill="both", expand=True)
        for tag, col in (("ok", OK), ("err", RED), ("warn", WARN), ("muted", MUTED), ("accent", ACCENT)):
            self.t_log.tag_configure(tag, foreground=col)
        self.show_page(self.config.get("page", "firmware"))
        self.aprs.start()
        self.prog.start()

    # ---------------------------------------------------------------- helpers
    colors = {"BG": BG, "SURFACE": SURFACE, "BORDER": BORDER, "CHIP": CHIP, "TEXT": TEXT, "MUTED": MUTED,
              "OFF": OFF, "ACCENT": ACCENT, "OK": OK, "WARN": WARN, "RED": RED}

    def save_config(self):
        save_config(self.config)

    def show_page(self, key):
        key = key if key in self.pages else "firmware"
        for k, f in self.pages.items():
            f.pack_forget()
            self.tab_buttons[k].configure(bg=ACCENT if k == key else SURFACE, fg="#000000" if k == key else MUTED)
        # PROGRAM and HELP take the spare height; the log takes it everywhere else
        tall = key == "help" or key == "program" and bool(self.prog.python)
        self.pages_box.pack_configure(fill="both" if tall else "x", expand=tall)
        self.pages[key].pack(fill="both" if tall else "x", expand=tall)
        if getattr(self, "log_box", None):
            if key == "help":                           # nothing happens here to log
                self.log_box.pack_forget()
            else:
                self.log_box.pack(fill="x" if tall else "both", expand=not tall, padx=16, pady=(0, 14))
            self.t_log.configure(height=5 if tall else 9)
        self.page = key
        if self.config.get("page") != key:
            self.config["page"] = key
            save_config(self.config)

    def restart_as_admin(self):
        """Start this program again with administrator rights (Windows asks), then close this one."""
        if getattr(sys, "frozen", False):
            exe, params = sys.executable, ""
        else:
            exe, params = sys.executable, f'"{os.path.realpath(__file__)}"'
        r = ctypes.windll.shell32.ShellExecuteW(None, "runas", exe, params, None, 1)
        if r > 32:
            self._on_close()
        else:
            self.log("Windows didn't start it as administrator (cancelled?)", "warn")

    def log(self, text: str, tag: str = ""):
        self.t_log.configure(state="normal")
        self.t_log.insert("end", text.rstrip() + "\n", tag)
        self.t_log.see("end")
        self.t_log.configure(state="disabled")

    def _post(self, *msg):
        self.q.put(msg)

    def _refresh(self):
        idle = not self.busy and not self.picking
        have_radio = self.dev_path is not None
        fw_ok = self.fw is not None
        ok_radio = have_radio and not self.wrong_radio
        can_update = idle and ok_radio and fw_ok
        for b, on in ((self.b_open, idle), (self.b_probe, idle and have_radio),
                      (self.b_info, idle and have_radio), (self.b_backup, idle and ok_radio),
                      (self.b_update, can_update)):
            b.configure(state="normal" if on else "disabled")
        self.b_update.configure(bg=ACCENT if can_update else CHIP)
        for row in self._rows:
            row.configure(cursor="hand2" if idle else "watch")

    def _set_radio_state(self, title, color, hint=None):
        self.l_radio.configure(text=title)
        self.l_dot.configure(fg=color)
        if hint is not None:
            self.l_hint.configure(text=hint)

    def _clear_fields(self):
        for v in self.fields.values():
            v.configure(text="—", fg=TEXT)

    def _sgdev(self):
        if self.sg is None:
            self.sg = hf.Device(self.dev_path)
        return self.sg

    def _drop_radio(self):
        if self.sg is not None:
            try:
                self.sg.close()
            except OSError:
                pass
        self.sg, self.radio, self.identity_ok, self.wrong_radio = None, None, False, False

    # ---------------------------------------------------------------- background work
    def _run(self, title, fn, *args):
        if self.busy:
            return
        self.busy = True
        self.l_stage.configure(text="", fg=ACCENT)
        self.pb.configure(value=0)
        self.l_pct.configure(text="")
        self._refresh()
        self.log(f"> {title}", "accent")

        def work():
            try:
                fn(*args)
                self._post("done", title, None)
            except Exception as e:                       # shown in the log, never swallowed
                self._post("done", title, e)
        threading.Thread(target=work, daemon=True).start()

    def _pump(self):
        try:
            while True:
                m = self.q.get_nowait()
                kind = m[0]
                if kind == "log":
                    self.log(m[1], m[2])
                elif kind == "progress":
                    _, stage, done, total = m
                    pct = int(done * 100 / max(total, 1))
                    self.l_stage.configure(text=STAGES.get(stage, stage.upper()))
                    self.pb.configure(value=pct)
                    self.l_pct.configure(text=f"{pct}%")
                elif kind == "field":
                    self.fields[m[1]].configure(text=m[2], fg=m[3] if len(m) > 3 else TEXT)
                elif kind == "radio":
                    self._set_radio_state(*m[1:])
                elif kind == "fw":
                    self._show_fw(m[1], m[2])
                elif kind == "writing":
                    self.writing = m[1]
                elif kind == "wrong":
                    self.wrong_radio = m[1]
                elif kind == "recent":
                    self._got_recent(m[1])
                elif kind == "done":
                    self._done(m[1], m[2])
        except queue.Empty:
            pass
        self.root.after(80, self._pump)

    def _done(self, title, err):
        self.busy = False
        self.writing = False
        if err is None:
            self.log(f"  {title}: done", "ok")
            if title in ("update", "back up") and self.l_stage.cget("text"):
                self.l_stage.configure(text="DONE", fg=OK)
                self.pb.configure(value=100)
                self.l_pct.configure(text="100%")
        else:
            msg = str(err) if isinstance(err, hf.H9Error) else f"{type(err).__name__}: {err}"
            self.log(f"  {title} stopped: {msg}", "err")
            if isinstance(err, PermissionError):
                if hf.IS_WINDOWS:
                    self.log("  no permission for the radio's USB disk: click RESTART AS ADMINISTRATOR "
                             "(Firmware tab)", "warn")
                    self._set_radio_state("NO PERMISSION", RED, "Flashing needs administrator: use the button below.")
                    self._refresh()
                    return
                self.log("  no permission for the radio's USB device: run install.sh again (it fixes the "
                         "udev rule), then unplug and replug the radio", "warn")
                self._set_radio_state("NO PERMISSION", RED, "Run install.sh again, then unplug and replug the radio.")
            elif title in ("probe", "read info") and not self.wrong_radio:
                self._set_radio_state("STOPPED", RED, "See the log.")
        self._refresh()

    def _logcb(self, text):
        tag = "ok" if "verified" in text or "saved" in text else ""
        home = os.path.expanduser("~") + os.sep
        self._post("log", text.strip().replace(home, "~" + os.sep), tag)

    def _progcb(self, stage, done, total):
        self._post("progress", stage, done, total)

    # ---------------------------------------------------------------- radio watching
    def _watch(self):
        if not self.busy:
            try:
                path = hf.find_radio(None)
                self.watch_error = ""
            except hf.H9Error as e:
                path = None
                if "more than one" in str(e):
                    if self.watch_error != str(e):
                        self.log(str(e), "warn")
                    self.watch_error = str(e)
            if path != self.dev_path:
                self._drop_radio()
                self.dev_path = path
                self._clear_fields()
                if path is None:
                    self._set_radio_state("WAITING FOR UPDATE MODE", OFF, WAITING)
                    self.log("radio disconnected", "muted")
                else:
                    self._set_radio_state("RADIO FOUND", ACCENT, "Probing (name only)…")
                    self.log(f"radio found at {path}", "accent")
                    self._refresh()
                    self._run("probe", self._task_probe)
                self._refresh()
        self.root.after(1000, self._watch)

    # ---------------------------------------------------------------- tasks (worker thread)
    def _task_probe(self):
        info = hf.probe(self.dev_path, dev=self._sgdev())
        usb = hf.usb_text(info.get("usb"))
        self._post("field", "device", info["device"] + (f"  ({info['disk']})" if info.get("disk") else ""))
        self._post("field", "usb", usb)
        self._post("field", "reports", f"{info['vendor']} / {info['product']} / {info['rev']}",
                   TEXT if info["chip_ok"] else RED)
        self._post("field", "mode", info["mode"])
        for line in hf.probe_text(info).splitlines():
            self._post("log", "  " + line, "")
        if info["chip_ok"]:
            self._post("radio", f"{hf.CHIP_FAMILY} IN UPDATE MODE", ACCENT,
                       "Probe OK. Read info next (loader into RAM; nothing written to flash).")
        else:
            self._post("wrong", True)
            self._post("radio", "NOT A TD-H9?", RED, f"It reports {info['vendor']!r}, not {hf.CHIP_FAMILY}.")
            raise hf.H9Error(f"this device reports {info['vendor']!r}, the TD-H9 is {hf.CHIP_FAMILY}")

    def _ensure_radio(self):
        if self.radio is None:
            hf.ensure_loader(log=self._logcb)          # downloaded once, the first time it's needed
            r = hf.Radio(self._sgdev(), log=self._logcb)
            r.open()
            self.radio = r
            self._post("field", "mode", "loader running (RAM)", OK)
            self._post("field", "key", f"0x{r.key:04X}", OK if r.key == hf.CHIP_KEY else RED)
            size = r.flash_size()
            self._post("field", "flash", f"{size // 1024} KiB  (ID 0x{r.flash_id:08X})" if size else
                       f"unknown (ID 0x{r.flash_id:08X})", OK if size == hf.FLASH_SIZE else RED)
        try:
            self.radio.check_identity()
        except hf.H9Error:
            self._post("wrong", True)
            self._post("radio", "WRONG RADIO", RED, "Chip key or flash size doesn't match a TD-H9.")
            raise
        self.identity_ok = True
        self._post("radio", "TD-H9 READY", OK, "Chip key and flash size match. Back up or update.")
        return self.radio

    def _task_info(self):
        self._ensure_radio()

    def _task_backup(self, path):
        r = self._ensure_radio()
        hf.do_backup(r, path, log=self._logcb, progress=self._progcb)

    def _task_check_fw(self, path):
        try:
            fw = hf.Firmware(path)
        except hf.H9Error as e:
            self._post("fw", None, str(e))
            raise
        self._post("fw", fw, None)

    def _task_update(self, fw, backup_first, reset):
        r = self._ensure_radio()
        backup = None
        if backup_first:
            backup = hf.do_backup(r, hf.backup_path(), log=self._logcb, progress=self._progcb)
        self._post("writing", True)
        try:
            hf.do_flash(r, fw, backup, reset=reset, log=self._logcb, progress=self._progcb)
        finally:
            self._post("writing", False)
        if reset:
            self._post("radio", "RESTARTING", ACCENT, "Check Radio Info on the radio for the new version.")
            self.radio = None           # it restarts into the new firmware and leaves update mode

    # ---------------------------------------------------------------- buttons
    # ---------------------------------------------------------------- recent downloads
    def _scan(self):
        if not self.scanning:
            self.scanning = True
            extra = (self.config.get("last_dir", ""),)

            def work():
                try:
                    self._post("recent", find_firmware(extra))
                except Exception:                       # a folder vanishing mid-scan: try next time
                    self._post("recent", None)
            threading.Thread(target=work, daemon=True).start()
        self.root.after(SCAN_MS, self._scan)

    def _got_recent(self, files):
        self.scanning = False
        if files is None:
            return
        first = self.known is None
        new = [] if first else [f for f in files if f[0] not in self.known]
        self.known = (self.known or set()) | {f[0] for f in files}
        changed = [(p, m) for p, m, _ in files] != [(p, m) for p, m, _ in self.recent]
        self.recent = files
        if changed or first:
            self._draw_recent()
        pick = None
        if first and files and self.fw is None and not self.l_file.cget("text").endswith(".fw"):
            pick = files[0][0]
            self.log(f"loading the newest download: {os.path.basename(pick)} ({where(pick)})", "accent")
        elif new:
            pick = new[0][0]
            self.log(f"new download: {os.path.basename(pick)} ({where(pick)})", "accent")
        if pick and not self.busy and not self.picking:
            self._load_fw(pick)

    def _draw_recent(self):
        for w in self.recent_box.winfo_children():
            w.destroy()
        self._rows = []
        if not self.recent:
            text = ("no .fw files in Downloads, Desktop or ~/h9-firmware" if hf.IS_WINDOWS else
                    "no .fw files in Brave downloads, ~/Downloads or ~/h9-firmware")
            tk.Label(self.recent_box, text=text,
                     bg=SURFACE, fg=OFF, font=self.f_body, anchor="w").pack(fill="x")
            return
        loaded = self.fw.path if self.fw else None
        now = time.time()
        for path, mtime, size in self.recent:
            on = loaded is not None and os.path.realpath(path) == os.path.realpath(loaded)
            bg = CHIP if on else SURFACE
            row = tk.Frame(self.recent_box, bg=bg, cursor="hand2")
            row.pack(fill="x", pady=1)
            parts = [tk.Label(row, text="▶" if on else " ", bg=bg, fg=ACCENT, font=self.f_bold, width=2),
                     tk.Label(row, text=os.path.basename(path), bg=bg, fg=TEXT if on else ACCENT,
                              font=self.f_bold, anchor="w"),
                     tk.Label(row, text=f"{where(path)} · {age(mtime, now)} · {size // 1024} KiB",
                              bg=bg, fg=MUTED, font=self.f_body, anchor="e")]
            parts[0].pack(side="left")
            parts[1].pack(side="left", padx=(0, 12))
            parts[2].pack(side="right", padx=(0, 8))
            for w in [row] + parts:
                w.bind("<Button-1>", lambda e, p=path: self._click_recent(p))
                if not on:
                    w.bind("<Enter>", lambda e, r=row, ps=parts: self._hover(r, ps, BORDER))
                    w.bind("<Leave>", lambda e, r=row, ps=parts: self._hover(r, ps, SURFACE))
            self._rows.append(row)
        self._refresh()

    @staticmethod
    def _hover(row, parts, bg):
        row.configure(bg=bg)
        for p in parts:
            p.configure(bg=bg)

    def _click_recent(self, path):
        if self.busy or self.picking:
            return
        self._load_fw(path)

    def _load_fw(self, path):
        self.fw = None
        self.l_file.configure(text=os.path.basename(path), fg=TEXT)
        self.l_fwstat.configure(text="checking…", fg=MUTED)
        self._draw_recent()
        self._run(f"check {os.path.basename(path)}", self._task_check_fw, path)

    # ---------------------------------------------------------------- file windows
    def _pick(self, save, title, initial, done, types=FW_TYPES):
        """Ubuntu's file window (zenity), or Tk's if zenity isn't installed; done(path or None)."""
        zen = None if hf.IS_WINDOWS else shutil.which("zenity")
        if not zen:
            if save:
                path = filedialog.asksaveasfilename(parent=self.root, title=title, defaultextension=".bin",
                                                    initialdir=os.path.dirname(initial),
                                                    initialfile=os.path.basename(initial))
            else:
                path = filedialog.askopenfilename(parent=self.root, title=title,
                                                  initialdir=os.path.dirname(initial),
                                                  filetypes=list(types) + [("All files", "*")])
            done(path or None)
            return
        self.picking = True
        self._refresh()
        proc = subprocess.Popen(zenity_args(zen, save, title, initial, types), stdout=subprocess.PIPE,
                                stderr=subprocess.DEVNULL, stdin=subprocess.DEVNULL, text=True)

        def poll():
            if proc.poll() is None:
                self.root.after(100, poll)
                return
            out = (proc.stdout.read() or "").strip()
            self.picking = False
            self._refresh()
            done(out if proc.returncode == 0 and out else None)
        poll()

    def _start_dir(self):
        for d in (self.config.get("last_dir"),
                  os.path.dirname(self.recent[0][0]) if self.recent else None,
                  os.path.expanduser("~/Downloads")):
            if d and os.path.isdir(d):
                return d
        return os.path.expanduser("~")

    # ---------------------------------------------------------------- buttons
    def on_open(self):
        if self.busy or self.picking:
            return

        def done(path):
            if path:
                self.config["last_dir"] = os.path.dirname(path)
                save_config(self.config)
                self._load_fw(path)
        # "<folder>/*.fw": GTK opens inside the folder (a bare "<folder>/" opens its parent)
        self._pick(False, "TD-H9 firmware", os.path.join(self._start_dir(), "*.fw"), done)

    def _show_fw(self, fw, err):
        if fw is None:
            self.fw = None
            self.l_fwstat.configure(text=err, fg=RED)
        else:
            self.fw = fw
            fb = fw.entries["flash.bin"]
            self.l_fwstat.configure(
                text=f"✓ checks OK · chip {fw.chip} · flash.bin 0x{fb['size']:X} → 0x000000-0x{hf.FW_END - 1:06X}\n"
                     f"sha256 {hashlib.sha256(fw.raw).hexdigest()[:32]}…", fg=OK)
            self.log(fw.summary(), "")
        self._draw_recent()
        self._refresh()

    def on_probe(self):
        self._run("probe", self._task_probe)

    def on_info(self):
        self._run("read info", self._task_info)

    def on_backup(self):
        if self.busy or self.picking:
            return

        def done(path):
            if path:
                self._run("back up", self._task_backup, path)
        self._pick(True, "Save the radio's flash", hf.backup_path(), done)

    def on_update(self):
        if not self.fw:
            return
        msg = (f"Only the firmware area (0x000000-0x{hf.FW_END - 1:06X}) is written; channels and "
               f"settings stay.\n\n"
               + (f"The whole flash is backed up to {tilde(os.path.join(os.path.expanduser('~'), 'h9-backups'))} first.\n\n" if self.v_backup.get() else
                  "No backup first.\n\n")
               + "Everything is read back and compared.\n\n"
               "Don't unplug the cable or turn the radio off until it says done.")
        if self._ask("Update the radio", f"Write {os.path.basename(self.fw.path)}?", msg, "UPDATE"):
            self._run("update", self._task_update, self.fw, self.v_backup.get(), self.v_reset.get())

    def _ask(self, title, head, text, yes, no="CANCEL", danger=False, default_yes=True) -> bool:
        """A yes/no window in the same look as the main one."""
        w = tk.Toplevel(self.root, bg=BORDER)
        w.title(title)
        w.transient(self.root)
        w.resizable(False, False)
        box = tk.Frame(w, bg=SURFACE)
        box.pack(padx=1, pady=1)
        tk.Label(box, text=head, bg=SURFACE, fg=RED if danger else ACCENT, font=self.f_big, anchor="w",
                 justify="left", wraplength=520).pack(fill="x", padx=20, pady=(18, 8))
        tk.Label(box, text=text, bg=SURFACE, fg=TEXT, font=self.f_body, anchor="w", justify="left",
                 wraplength=520).pack(fill="x", padx=20)
        row = tk.Frame(box, bg=SURFACE)
        row.pack(fill="x", padx=20, pady=(18, 18))
        answer = {"v": False}

        def close(v):
            answer["v"] = v
            w.destroy()
        b_yes = self._button(row, yes, lambda: close(True), primary=True)
        if danger:
            b_yes.configure(bg=RED, activebackground="#FF6B63")
        b_no = self._button(row, no, lambda: close(False))
        b_yes.pack(side="right")
        b_no.pack(side="right", padx=(0, 10))
        w.bind("<Escape>", lambda e: close(False))
        w.bind("<Return>", lambda e: close(default_yes))
        w.protocol("WM_DELETE_WINDOW", lambda: close(False))
        w.update_idletasks()
        x = self.root.winfo_rootx() + (self.root.winfo_width() - w.winfo_reqwidth()) // 2
        y = self.root.winfo_rooty() + (self.root.winfo_height() - w.winfo_reqheight()) // 3
        w.geometry(f"+{max(x, 0)}+{max(y, 0)}")
        try:
            w.wait_visibility()
            w.grab_set()
        except tk.TclError:
            pass
        (b_yes if default_yes else b_no).focus_set()
        self.root.wait_window(w)
        return answer["v"]

    def _on_close(self):
        if getattr(self, "aprs", None) and self.aprs.working:
            if not self._ask("Updating the APRS chip", "The APRS chip is being updated right now.",
                             "Closing cuts it off part way: the APRS side won't work until the update is run "
                             "again (radio in APRS update mode, PTT + 7).", "CLOSE ANYWAY", "KEEP GOING",
                             danger=True, default_yes=False):
                return
            self.aprs.stop.set()
        elif getattr(self, "prog", None) and self.prog.working == "write":
            if not self._ask("Writing to the radio", "The radio is being programmed right now.",
                             "If you close, the write carries on in the background: leave the cable in for another "
                             "minute. You won't see whether it worked.", "CLOSE ANYWAY", "KEEP OPEN",
                             danger=True, default_yes=False):
                return
        elif self.writing:
            if not self._ask("Writing to the radio", "The radio is being written right now.",
                             "Closing can leave it without working firmware (fixable by running the update "
                             "again with the radio still in update mode).", "CLOSE ANYWAY", "KEEP WRITING",
                             danger=True, default_yes=False):
                return
        elif self.busy and not self._ask("Still working", "Stop and close?", "The current step is cut off.",
                                         "CLOSE"):
            return
        elif getattr(self, "maps", None) and self.maps.working:
            if not self._ask("Making maps", "Stop making maps and close?",
                             "Topo and satellite downloads carry on where they stopped next time; street and "
                             "terrain start again.", "CLOSE"):
                return
            self.maps.stop.set()
        self._drop_radio()
        self.root.destroy()


def selftest(out_path):
    """Start the window, let it scan for firmware and radios for a few seconds, close it and write
    what it saw: used by the Windows build to check the .exe really starts."""
    root = tk.Tk(className="h9flash")
    app = App(root)
    end = time.time() + 5
    while time.time() < end:
        root.update()
        time.sleep(0.05)
    try:
        radio = hf.find_radio(None)
    except hf.H9Error as e:
        radio = "none: " + str(e).splitlines()[0]
    app.show_page("maps")
    app.maps.v_place.set("37.87, -109.34")
    root.update()
    maps_ok = app.maps.area is not None and str(app.maps.b_make.cget("state")) == "normal"
    app.show_page("aprs")
    root.update()
    aprs = (f"aprs page ok: ports {[p for p, _ in app.aprs.ports]}, "
            f"file {os.path.basename(app.aprs.fw.path) if app.aprs.fw else 'none'}")
    app.show_page("firmware")
    try:                                         # the map servers, over HTTPS, from inside the .exe
        import h9maps as M
        e = M.estimate("street", M.area_around(37.87, -109.34, 1), 13)
        net = f"street map estimate ok: {e['tiles']} tiles, {M.human(e['bytes'])}"
    except Exception as ex:
        net = f"street map estimate FAILED: {type(ex).__name__}: {ex}"
    lines = [f"ok {APP} {VERSION} (flasher {hf.VERSION})", f"platform {sys.platform}", f"admin {hf.is_admin()}",
             f"maps page {'ok' if maps_ok else 'NOT READY'}: {app.maps.l_area.cget('text')}", aprs, net,
             f"title {root.title()}", f"radio {radio}", f"recent {len(app.recent)}",
             "log " + app.t_log.get("1.0", "end").strip().replace("\n", " | ")]
    root.destroy()
    with open(out_path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")


def main():
    if len(sys.argv) == 3 and sys.argv[1] == "--selftest":
        selftest(sys.argv[2])
        return
    if hf.IS_WINDOWS:
        try:                                    # sharp text on high-DPI screens
            ctypes.windll.shcore.SetProcessDpiAwareness(1)
        except (AttributeError, OSError):
            pass
    root = tk.Tk(className="h9flash")
    app = App(root)
    if hf.IS_WINDOWS:
        if not hf.is_admin():
            app.log("Not running as administrator: maps work; for flashing, use RESTART AS ADMINISTRATOR on "
                    "the Firmware tab.", "muted")
        app.log("If Windows offers to format the radio's disk in update mode, click Cancel.", "muted")
    root.mainloop()


if __name__ == "__main__":
    main()
