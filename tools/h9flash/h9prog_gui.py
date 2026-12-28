"""The PROGRAM tab of H9 OPS Desktop: the TD-H9's channels and P2 settings over USB-C (or a K1 cable).

Everything is done by h9prog_worker.py, run with CHIRP's own Python (the pipx one chirp/install.sh
sets up) because it uses CHIRP and our driver; this file is only the page. Linux only for now.

Changes collect on the page and nothing reaches the radio until WRITE TO RADIO, which first saves
the radio as it is, then writes, reads it back and compares.
"""
from __future__ import annotations

import glob
import json
import os
import queue
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import tkinter as tk
from tkinter import ttk

import h9aprs as A                                  # its serial port finder: the same USB port

HERE = os.path.dirname(os.path.realpath(__file__))
WORKER = os.path.join(HERE, "h9prog_worker.py")
RESULT, PROGRESS = "@@RESULT@@ ", "@@P@@ "
BACKUPS = "~/h9-backups"
HOW = "Radio on normally (not update mode), USB-C cable in."
WIN_NOTE = "Programming from here is Linux only for now. On Windows, use CHIRP with the H9 OPS driver (tdh8.py)."
NO_CHIRP = "This tab uses CHIRP, and it wasn't found. Install it with chirp/install.sh, then start this again."
IMG_TYPES = (("CHIRP image (*.img)", "*.img *.IMG"),)
CSV_TYPES = (("Channels (*.csv)", "*.csv *.CSV"),)
COLS = (("number", "CH", 40), ("name", "NAME", 90), ("rx", "RX MHz", 90), ("tx", "TX MHz", 90),
        ("txtone", "TX TONE", 70), ("rxtone", "RX TONE", 70), ("mode", "MODE", 50), ("power", "POWER", 55),
        ("scan", "SCAN", 50), ("pttid", "PTT ID", 60), ("bcl", "BUSY LOCK", 80), ("freqhop", "HOP RX", 60),
        ("scramble", "SCRAMBLE", 75))
PORT_SCAN_MS = 2000


def chirp_python():
    """The Python CHIRP is installed in, or None. H9OPS_CHIRP_PYTHON overrides."""
    chirp = shutil.which("chirp") or os.path.expanduser("~/.local/bin/chirp")
    share = os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share")
    beside = os.path.join(os.path.dirname(os.path.realpath(chirp)), "python") if os.path.exists(chirp) else None
    for p in [os.environ.get("H9OPS_CHIRP_PYTHON"), os.path.join(share, "pipx/venvs/chirp/bin/python"),
              os.path.expanduser("~/.local/pipx/venvs/chirp/bin/python"), beside]:
        if p and os.access(p, os.X_OK) and (p != beside or glob.glob(os.path.join(
                os.path.dirname(os.path.dirname(p)), "lib/python3*/site-packages/chirp"))):
            return p
    return None


class SettingsList:
    """Settings in titled groups, as many across as fit, in a card that scrolls."""

    def __init__(self, page, parent, title):
        self.page, self.groups = page, []
        a, C = page.app, page.c
        c = a._card(parent, title + " · click a name to see what it does")
        c.pack_configure(fill="both", expand=True)
        c.master.pack_configure(fill="both", expand=True)
        row = tk.Frame(c, bg=C["SURFACE"])
        row.pack(fill="x", pady=(0, 6))
        tk.Label(row, text="Find", bg=C["SURFACE"], fg=C["MUTED"], font=a.f_body).pack(side="left", padx=(0, 8))
        self.v_find = tk.StringVar()
        tk.Entry(row, textvariable=self.v_find, width=24, bg=C["CHIP"], fg=C["TEXT"], font=a.f_body, relief="flat",
                 insertbackground=C["TEXT"]).pack(side="left")
        self.v_find.trace_add("write", lambda *_: (self.flow(self.canvas.winfo_width()), self.canvas.yview_moveto(0)))
        cv = self.canvas = tk.Canvas(c, bg=C["SURFACE"], highlightthickness=0, height=200)
        sb = ttk.Scrollbar(c, style="Dark.Vertical.TScrollbar", command=cv.yview)
        cv.configure(yscrollcommand=sb.set)
        sb.pack(side="right", fill="y")
        cv.pack(side="left", fill="both", expand=True)
        self.box = tk.Frame(cv, bg=C["SURFACE"])
        win = cv.create_window(0, 0, window=self.box, anchor="nw")
        cv.bind("<Configure>", lambda e: (cv.itemconfigure(win, width=e.width), self.flow(e.width)))
        self.box.bind("<Configure>", lambda e: cv.configure(scrollregion=(0, 0, 1, max(
            self.box.winfo_reqheight(), cv.winfo_height()))))

    def fill(self, groups):
        S, C, a = self.page.c["SURFACE"], self.page.c, self.page.app
        for w in self.box.winfo_children():
            w.destroy()
        self.groups = []
        if not groups:
            tk.Label(self.box, text="Read the radio to see them.", bg=S, fg=C["MUTED"], font=a.f_body).grid(sticky="w")
        for i, g in enumerate(groups):
            f = tk.Frame(self.box, bg=S)
            f.grid(row=i, column=0, sticky="we", pady=(0, 8))
            tk.Label(f, text=g["title"], bg=S, fg=C["TEXT"], font=a.f_head, anchor="w").pack(fill="x")
            grid = tk.Frame(f, bg=S)
            grid.pack(fill="x")
            if not g["items"]:
                tk.Label(grid, text="This radio's firmware has none (they came with P2.1).", bg=S, fg=C["MUTED"],
                         font=a.f_body).grid(sticky="w")
            cells = [self.page._cell(grid, x, 15, 13) for x in g["items"]]
            for cell, x in zip(cells, g["items"]):
                cell.words = f"{g['title']} {x['label']}".lower()
            self.groups.append((f, grid, cells))
        self.flow(self.canvas.winfo_width())
        self.wheel(self.box)
        self.canvas.yview_moveto(0)

    def wheel(self, w):
        for ev, step in (("<Button-4>", -2), ("<Button-5>", 2)):
            w.bind(ev, lambda e, s=step: self.canvas.yview_scroll(s, "units"))
        for child in w.winfo_children():
            self.wheel(child)

    def flow(self, width):
        unit = max((c.winfo_reqwidth() for *_, cells in self.groups for c in cells if not c.wide), default=0) + 20
        across = max(1, width // unit)                  # the same columns in every group
        find = self.v_find.get().lower().split()
        for f, grid, cells in self.groups:
            for c in cells:
                c.grid_forget()
            cells = [c for c in cells if all(w in c.words for w in find)]
            if find and not cells:
                f.grid_remove()
                continue
            f.grid()
            for i in range(grid.grid_size()[0]):
                grid.columnconfigure(i, minsize=0)
            for i in range(across):
                grid.columnconfigure(i, minsize=unit)
            row = col = 0
            for c in cells:
                if c.wide and col:
                    row, col = row + 1, 0
                c.grid(row=row, column=col, columnspan=across if c.wide else 1, sticky="w", pady=2)
                col += across if c.wide else 1
                if col >= across:
                    row, col = row + 1, 0


class ChannelWindow:
    """Edit one channel, add one, or change several at once (old: a list; what's left on KEEP stays as it is).
    SAVE puts it in the image on the page, not in the radio."""
    KEEP = "(keep)"
    TX = (("", "Same as RX"), ("+", "RX + offset"), ("-", "RX − offset"), ("split", "Own frequency"),
          ("off", "Receive only"))

    def __init__(self, page, ch, old):
        self.page, self.old = page, old
        a, C, k = page.app, page.c, page.choices
        S, T, MU = C["SURFACE"], C["TEXT"], C["MUTED"]
        w = self.w = tk.Toplevel(a.root, bg=C["BORDER"])
        many = self.many = isinstance(old, list)
        w.title(f"Change {len(old)} channels" if many else f"Channel {old}" if old else "New channel")
        w.transient(a.root)
        w.resizable(False, False)
        box = tk.Frame(w, bg=S)
        box.pack(padx=1, pady=1)
        tk.Label(box, text=w.title().upper(), bg=S, fg=C["ACCENT"], font=a.f_big, anchor="w").pack(
            fill="x", padx=20, pady=(16, 8))
        g = tk.Frame(box, bg=S)
        g.pack(fill="x", padx=20)
        st = ttk.Style(a.root)
        st.configure("H9.TCombobox", fieldbackground=C["CHIP"], background=C["CHIP"], foreground=T, arrowcolor=MU,
                     bordercolor=C["CHIP"], lightcolor=C["CHIP"], darkcolor=C["CHIP"], insertcolor=T,
                     selectbackground=C["BORDER"], selectforeground=T)
        for key, val in (("background", C["CHIP"]), ("foreground", T), ("font", a.f_body)):
            w.option_add(f"*TCombobox*Listbox.{key}", val)
        self.v = {x: tk.StringVar(value=str(ch[x])) for x in
                  ("number", "name", "rx", "shift", "txtone", "rxtone", "mode", "power", "scan")
                  + tuple(x[0] for x in k["extra"])}
        self.v["tx"] = tk.StringVar(value=self.KEEP if many else dict(self.TX)[ch["duplex"]])
        keep = [self.KEEP] if many else []
        tones = ["Off"] + k["tones"] + [d + p for d in k["dcs"] for p in "NI"]
        for x in ("txtone", "rxtone"):
            self.v[x].set(ch[x] or "Off")
        if many:
            for x, v in self.v.items():
                v.set("" if x == "shift" else self.KEEP)
        self.w_ = {}

        def field(r, c, key, label, values=None):
            if many and key in ("number", "name", "rx"):
                return
            values = keep + list(values) if values else None
            lab = tk.Label(g, text=label, bg=S, fg=MU, font=a.f_body, width=10, anchor="w")
            lab.grid(row=r, column=c * 2, sticky="w", pady=4)
            if key in ("txtone", "rxtone"):
                e = ttk.Combobox(g, textvariable=self.v[key], values=values, width=12, font=a.f_body,
                                 style="H9.TCombobox")
            elif values:
                e = page._menu(g, self.v[key], values)
                e.configure(width=12)
            else:
                e = tk.Entry(g, textvariable=self.v[key], width=14, bg=C["CHIP"], fg=T, font=a.f_body, relief="flat",
                             insertbackground=T, disabledbackground=S, highlightthickness=1,
                             highlightbackground=C["CHIP"], highlightcolor=C["ACCENT"])
            e.grid(row=r, column=c * 2 + 1, sticky="we", padx=(0, 24 if c == 0 else 0), pady=4)
            self.w_[key] = (lab, e)
        field(0, 0, "number", "Channel")
        field(0, 1, "name", "Name")
        field(1, 0, "rx", "RX MHz")
        field(1, 1, "mode", "Mode", k["modes"])
        field(2, 0, "tx", "Transmit", [t for d, t in self.TX if not (many and d == "split")])
        field(2, 1, "shift", "Offset")
        field(3, 0, "txtone", "TX tone", tones)
        field(3, 1, "rxtone", "RX tone", tones)
        field(4, 0, "power", "Power", k["powers"])
        field(4, 1, "scan", "Scan it", ["Yes", "No"])
        for i, (name, label, values, _) in enumerate(k["extra"]):
            field(5 + i // 2, i % 2, name, label, values)
        tk.Label(box, text="Tones: 127.3, or DCS as D023N / D023I (inverted). Pick or type.", bg=S, fg=MU,
                 font=a.f_log, anchor="w").pack(fill="x", padx=20, pady=(6, 0))
        self.l_err = tk.Label(box, text="", bg=S, fg=C["RED"], font=a.f_body, anchor="w", justify="left",
                              wraplength=500)
        self.l_err.pack(fill="x", padx=20, pady=(6, 0))
        row = tk.Frame(box, bg=S)
        row.pack(fill="x", padx=20, pady=(8, 18))
        self.b_save = a._button(row, "SAVE", self.save, primary=True)
        self.b_save.pack(side="right")
        a._button(row, "CANCEL", w.destroy).pack(side="right", padx=(0, 10))
        w.bind("<Escape>", lambda e: w.destroy())
        w.bind("<Return>", lambda e: self.save())
        self.v["tx"].trace_add("write", self._tx_changed)
        self.v["rx"].trace_add("write", self._tx_changed)
        self._tx_changed()
        w.update_idletasks()
        x = a.root.winfo_rootx() + (a.root.winfo_width() - w.winfo_reqwidth()) // 2
        y = a.root.winfo_rooty() + (a.root.winfo_height() - w.winfo_reqheight()) // 3
        w.geometry(f"+{max(x, 0)}+{max(y, 0)}")
        try:
            w.wait_visibility()
            w.grab_set()
        except tk.TclError:
            pass
        self.w_["mode" if many else "name" if old else "rx"][1].focus_set()

    def duplex(self):
        return next((d for d, t in self.TX if t == self.v["tx"].get()), None)

    def _tx_changed(self, *_):
        """Show the offset / TX frequency box only when it means something, with a usual offset in it."""
        d, (lab, e) = self.duplex(), self.w_["shift"]
        lab.configure(text={"split": "TX MHz"}.get(d, "Offset") if d in ("+", "-", "split") else "")
        e.configure(state="normal" if d in ("+", "-", "split") else "disabled")
        try:
            rx = float(self.page.channels[self.old[0]]["rx"] if self.many else self.v["rx"].get())
            now = float(self.v["shift"].get() or 0)
        except ValueError:
            return
        usual = "0.60000" if rx < 300 else "5.00000"
        if d in ("+", "-") and rx >= 100 and (not 0 < now < 100 or now in (0.6, 5.0) and now != float(usual)):
            self.v["shift"].set(usual)                    # the other band's usual offset follows the band
        elif d == "split" and now < 100 <= rx:
            self.v["shift"].set(f"{rx:.5f}")
        elif d in ("", "off", None):
            self.v["shift"].set("")

    def save(self):
        if self.page.working:
            return
        ch = {k: v.get().strip() for k, v in self.v.items() if k != "tx"}
        if self.many:
            ch = {k: x for k, x in ch.items() if x != self.KEEP and k != "shift"}
            if self.duplex() is not None:
                ch.update(duplex=self.duplex(), shift=self.v["shift"].get().strip())
            if not ch:
                self.w.destroy()
                return
            ops, select = [{"change": ch, "numbers": self.old}], self.old
        else:
            ch.update(duplex=self.duplex(), old=self.old)
            ops, select = [{"set": ch}], [int(ch["number"])] if ch["number"].isdigit() else []
        self.l_err.configure(text="")
        self.b_save.configure(state="disabled")

        def failed(error):
            if self.w.winfo_exists():
                self.l_err.configure(text=error[:1].upper() + error[1:])
                self.b_save.configure(state="normal")
        self.page.edit(ops, select, self.w.destroy, failed)


class ProgramPage:
    def __init__(self, app, parent):
        self.app, self.c = app, app.colors
        self.q: queue.Queue = queue.Queue()
        self.python = None if sys.platform == "win32" else chirp_python()
        self.working = ""                           # the command running, or ""
        self.base = None                            # the radio as last read or written
        self.img = None                             # what WRITE sends (before the P2 settings on the page)
        self.edited = False
        self.past, self.future = [], []             # for undo and redo: (image, edited, what the worker said)
        self.said: dict = {}
        self.clip = None                            # copied channels: (image, [numbers])
        self.tmp = tempfile.TemporaryDirectory(prefix="h9ops-", ignore_cleanup_errors=True)
        self.edits = 0
        self.channels: dict = {}                    # number -> channel, as the worker describes it
        self.choices: dict = {}
        self.ports: list = []
        self.shape = None
        self.quiet = False
        self.p2: dict = {}                          # every setting on the page that isn't a channel's: name -> (value when loaded, variable)
        self.v_port, self.v_show = tk.StringVar(), tk.StringVar()
        self.v_clear = tk.BooleanVar(value=False)
        self._build(parent)
        self._refresh()

    def start(self):
        if self.python:
            self._watch()
            self._pump()

    # ------------------------------------------------------------------ layout
    def _menu(self, parent, var, values=("",)):
        a, C = self.app, self.c
        m = tk.OptionMenu(parent, var, *values)
        m.configure(bg=C["CHIP"], fg=C["TEXT"], activebackground=C["BORDER"], activeforeground=C["TEXT"],
                    font=a.f_body, relief="flat", bd=0, highlightthickness=0, anchor="w",
                    disabledforeground=C["OFF"])
        m["menu"].configure(bg=C["CHIP"], fg=C["TEXT"], font=a.f_body, bd=0)
        return m

    def _build(self, parent):
        a, C = self.app, self.c
        S, T, MU = C["SURFACE"], C["TEXT"], C["MUTED"]
        c = a._card(parent, "RADIO")
        self.buttons = {}
        if not self.python:
            tk.Label(c, text=WIN_NOTE if sys.platform == "win32" else NO_CHIRP, bg=S, fg=C["WARN"], font=a.f_body,
                     anchor="w", justify="left", wraplength=760).pack(fill="x")
            return

        def button(row, key, text, cmd, primary=False):
            b = self.buttons[key] = a._button(row, text, cmd, primary)
            b.pack(side="left", padx=(0, 8))
        row = tk.Frame(c, bg=S)
        row.pack(fill="x")
        button(row, "read", "READ RADIO", self.on_read, True)
        button(row, "write", "WRITE TO RADIO", self.on_write, True)
        button(row, "open", "OPEN .IMG…", self.on_open)
        button(row, "save", "SAVE .IMG…", self.on_save)
        button(row, "import", "IMPORT CSV…", self.on_import)
        button(row, "export", "EXPORT CSV…", self.on_export)
        for key in ("open", "save", "import", "export"):
            self.buttons[key].configure(padx=9)
        row = tk.Frame(c, bg=S)
        row.pack(fill="x", pady=(8, 0))
        self.m_port = self._menu(row, self.v_show)
        self.m_port.configure(width=26)
        self.m_port.pack(side="right")
        self.l_state = tk.Label(row, text=HOW, bg=S, fg=MU, font=a.f_body, anchor="w")
        self.l_state.pack(side="left")
        self.pb = ttk.Progressbar(row, style="Amber.Horizontal.TProgressbar", maximum=100)
        self.pb.pack(side="right", fill="x", expand=True, padx=(8, 10))
        self.l_stage = tk.Label(row, text="", bg=S, fg=C["ACCENT"], font=a.f_head, anchor="e")
        self.l_stage.pack(side="right", padx=(8, 0))

        tabs = tk.Frame(parent, bg=C["BG"])
        tabs.pack(fill="x", padx=16, pady=(0, 8))
        self.views, self.view_buttons = {}, {}
        for key, text in (("channels", "CHANNELS"), ("radio", "RADIO SETTINGS"), ("aprs", "APRS SETTINGS")):
            b = self.view_buttons[key] = a._button(tabs, text, lambda k=key: self.show_view(k))
            b.pack(side="left", padx=(0, 6))
            self.views[key] = tk.Frame(parent, bg=C["BG"])
        self.lists = {k: SettingsList(self, self.views[k], title) for k, title in (
            ("radio", "RADIO SETTINGS"), ("aprs", "APRS AND GPS"))}
        parent = self.views["channels"]

        c = a._card(parent, "CHANNELS")
        c.pack_configure(fill="both", expand=True)
        c.master.pack_configure(fill="both", expand=True)      # this card takes the window's spare height
        row = tk.Frame(c, bg=S)
        row.pack(fill="x")
        for key, text, cmd in (("edit", "EDIT…", self.on_edit), ("add", "ADD…", self.on_add),
                               ("delete", "DELETE", self.on_delete), ("copy", "COPY", self.on_copy),
                               ("paste", "PASTE", self.on_paste), ("up", "▲", lambda: self.on_move(-1)),
                               ("down", "▼", lambda: self.on_move(1)), ("sort", "SORT…", self.on_sort),
                               ("undo", "UNDO", self.on_undo), ("redo", "REDO", self.on_redo)):
            button(row, key, text, cmd)
            self.buttons[key].configure(padx=11)
        st = ttk.Style(a.root)
        st.configure("H9.Treeview", background=C["BG"], fieldbackground=C["BG"], foreground=T, borderwidth=0,
                     font=a.f_log, rowheight=22)
        st.configure("H9.Treeview.Heading", background=C["CHIP"], foreground=MU, font=a.f_head, relief="flat")
        st.map("H9.Treeview.Heading", background=[("active", C["CHIP"])])
        st.map("H9.Treeview", background=[("selected", C["BORDER"])], foreground=[("selected", T)])
        box = tk.Frame(c, bg=S)
        box.pack(fill="both", expand=True, pady=(8, 0))
        self.tv = ttk.Treeview(box, columns=[k for k, _, _ in COLS], show="headings", height=7, style="H9.Treeview",
                               selectmode="extended")
        for key, head, width in COLS:
            self.tv.heading(key, text=head, anchor="w")
            self.tv.column(key, width=width, minwidth=35, anchor="w", stretch=True)
        sb = ttk.Scrollbar(box, style="Dark.Vertical.TScrollbar", command=self.tv.yview)
        self.tv.configure(yscrollcommand=sb.set)
        sb.pack(side="right", fill="y")
        self.tv.pack(side="left", fill="both", expand=True)
        self.tv.bind("<<TreeviewSelect>>", self._refresh)
        self.tv.bind("<Double-1>", lambda e: self.on_edit() if self.tv.identify_row(e.y) else None)
        for keys, cmd in (("<Return>", self.on_edit), ("<Delete>", self.on_delete), ("<Control-c>", self.on_copy),
                          ("<Control-v>", self.on_paste), ("<Control-z>", self.on_undo), ("<Control-y>", self.on_redo),
                          ("<Control-Shift-Z>", self.on_redo), ("<Alt-Up>", lambda: self.on_move(-1)),
                          ("<Alt-Down>", lambda: self.on_move(1)),
                          ("<Control-a>", lambda: self.tv.selection_set(self.tv.get_children()))):
            self.tv.bind(keys, lambda e, c=cmd: (c(), "break")[1])
        row = tk.Frame(c, bg=S)
        row.pack(fill="x", pady=(4, 0))
        tk.Label(row, text="Double-click to edit. Ctrl/Shift-click several to EDIT them together.", bg=S, fg=MU, font=a.f_log).pack(side="left")
        a._check(row, "IMPORT clears channels not in the CSV", self.v_clear).pack(side="right")

        self._show_settings(None)
        self.show_view("channels")

    def show_view(self, key):
        for k, f in self.views.items():
            f.pack_forget()
            self.view_buttons[k].configure(bg=self.c["ACCENT" if k == key else "CHIP"],
                                           fg="#000000" if k == key else self.c["TEXT"])
        self.views[key].pack(fill="both", expand=True)

    # ------------------------------------------------------------------ state
    def p2_changes(self):
        return {k: v.get().rstrip() for k, (was, v) in self.p2.items() if v.get().rstrip() != was}

    def _refresh(self, *_):
        if not self.python or self.quiet:
            return
        idle, port, img = not self.working and not self.app.picking, bool(self.v_port.get()), bool(self.img)
        pending = self.edited or bool(self.p2_changes())
        for key, on in (("read", idle and port), ("write", idle and port and img and pending), ("open", idle),
                        ("save", idle and img), ("export", idle and img), ("import", idle and img),
                        ("add", idle and img), ("sort", idle and img), ("undo", idle and bool(self.past)),
                        ("redo", idle and bool(self.future)), ("paste", idle and img and bool(self.clip)),
                        *((k, idle and img and bool(self.tv.selection()))
                          for k in ("edit", "delete", "copy", "up", "down"))):
            self.buttons[key].configure(state="normal" if on else "disabled")
        for key in ("read", "write"):
            lit = str(self.buttons[key].cget("state")) == "normal" and (key == "write") == pending
            self.buttons[key].configure(bg=self.c["ACCENT" if lit else "CHIP"], fg="#000000" if lit else self.c["TEXT"])
        if img:
            self.l_state.configure(
                text="Changes here are not in the radio yet: WRITE TO RADIO sends them." if pending
                else f"This is what's in the radio. {self.said.get('model', '')}", fg=self.c["ACCENT" if pending else "OK"])

    def _show(self, r, select=()):
        self.said = r
        top = self.tv.yview()[0]
        self.tv.delete(*self.tv.get_children())
        self.channels, self.choices = {c["number"]: c for c in r["channels"]}, r["choices"]
        for n, ch in self.channels.items():
            self.tv.insert("", "end", iid=str(n), values=[str(ch.get(k, "")) for k, _, _ in COLS])
        self.tv.yview_moveto(top)
        select = [str(n) for n in select if n in self.channels]
        if select:
            self.tv.selection_set(select)
            self.tv.focus(select[0])
            self.tv.see(select[-1])
            self.tv.see(select[0])
        self._show_settings(r)

    def _show_settings(self, r):
        """Draw the settings, or just put the values in if they're the same ones as before."""
        views = {"radio": r["radio"], "aprs": r["aprs"]} if r else {"radio": [], "aprs": []}
        shape = {k: [(g["title"], [dict(x, value=0) for x in g["items"]]) for g in v] for k, v in views.items()}
        self.quiet = True                               # one refresh at the end, not one per setting
        try:
            if r and shape == self.shape:
                for x in (x for v in views.values() for g in v for x in g["items"]):
                    var = self.p2[x["name"]][1]
                    self.p2[x["name"]] = (x["value"], var)
                    var.set(x["value"])
                return
            self.shape, self.p2 = shape, {}
            for k, v in views.items():
                self.lists[k].fill(v)
        finally:
            self.quiet = False

    def _cell(self, parent, x, label_width, width):
        """One setting: its label (amber once changed) and a menu or a box."""
        a, C = self.app, self.c
        var = tk.StringVar(value=x["value"])
        self.p2[x["name"]] = (x["value"], var)
        cell = tk.Frame(parent, bg=C["SURFACE"])
        lab = tk.Label(cell, text=x["label"], bg=C["SURFACE"], fg=C["MUTED"], font=a.f_body, width=label_width,
                       anchor="w")
        lab.pack(side="left")
        lab.configure(cursor="question_arrow")
        lab.bind("<Button-1>", lambda e: a.help.about(x["name"]))
        if x["options"]:
            w = self._menu(cell, var, x["options"])
            w.configure(width=width)
        else:
            w = tk.Entry(cell, textvariable=var, width=max(width + 2, x.get("max", 0)) if x.get("max", 0) > 20
                         else width + 2, bg=C["CHIP"], fg=C["TEXT"], font=a.f_body, insertbackground=C["TEXT"],
                         relief="flat")
        w.pack(side="left")
        cell.wide = x.get("max", 0) > 20

        def changed(*_):
            was = self.p2.get(x["name"], ("",))[0]
            if lab.winfo_exists():
                lab.configure(fg=C["ACCENT"] if var.get().rstrip() != was else C["MUTED"])
            self._refresh()
        var.trace_add("write", changed)
        if x.get("by"):                                 # the symbols: other names when the table changes
            table, lists, now = self.p2[x["by"]][1], x["lists"], [x["options"]]

            def other(*_):
                new = lists.get(table.get())
                if new and new != now[0] and w.winfo_exists():
                    i = now[0].index(var.get()) if var.get() in now[0] else 0
                    now[0] = new
                    w["menu"].delete(0, "end")
                    for text in new:
                        w["menu"].add_command(label=text, command=lambda t=text: var.set(t))
                    var.set(new[i])
            table.trace_add("write", other)
        if x["options"] and len(x["options"]) > 40:     # a long menu, in columns
            for i in range(0, len(x["options"]), 24):
                if i:
                    w["menu"].entryconfigure(i, columnbreak=True)
        return cell

    # ------------------------------------------------------------------ ports
    def _watch(self):
        if not self.working:
            ports = A.find_ports()
            if ports != self.ports:
                self.ports = ports
                menu = self.m_port["menu"]
                menu.delete(0, "end")
                for path, label in ports:
                    menu.add_command(label=label, command=lambda p=path: self._use_port(p))
                if self.v_port.get() not in [p for p, _ in ports]:
                    self._use_port(ports[0][0] if ports else "")
            elif not ports and not self.v_show.get():
                self._use_port("")
        self.app.root.after(PORT_SCAN_MS, self._watch)

    def _use_port(self, path):
        self.v_port.set(path)
        self.v_show.set(dict(self.ports).get(path, "no radio found"))
        self._refresh()

    # ------------------------------------------------------------------ buttons
    def _file(self, what):
        d = os.path.expanduser(BACKUPS)
        os.makedirs(d, exist_ok=True)
        return os.path.join(d, f"TD-H9-{time.strftime('%Y%m%d-%H%M%S')}-{what}.img")

    def _temp(self):
        self.edits += 1
        return os.path.join(self.tmp.name, f"{self.edits}.img")

    def _forget(self):
        self.past, self.future = [], []

    def _pick(self, save, title, name, types, done):
        """The app's file window, opened where the last file was."""
        cfg = self.app.config
        d = cfg.get("prog_dir")
        if not (d and os.path.isdir(d)):
            d = next((p for p in map(os.path.expanduser, ("~/Downloads", "~")) if os.path.isdir(p)))

        def got(path):
            if path:
                ext = os.path.splitext(name)[1]
                if save and not path.lower().endswith(ext):
                    path += ext
                cfg["prog_dir"] = os.path.dirname(path)
                self.app.save_config()
                done(path)
            self._refresh()
        self.app._pick(save, title, os.path.join(d, name), got, types)
        self._refresh()

    def _discard_ok(self):
        return not (self.edited or self.p2_changes()) or self.app._ask(
            "Changes not written", "Drop the changes on this page?", "They haven't been written to the radio.", "DROP")

    def on_read(self):
        if not self._discard_ok():
            return
        out = self._file("read")

        def done(r):
            self.base = self.img = out
            self.edited = False
            self._forget()
            self._show(r)
            self.app.log(f"{r['model']}: read {len(r['channels'])} channels, saved as {out}", "ok")
        self._run("read", ["--port", self.v_port.get(), "--out", out], done)

    def on_open(self):
        if not self._discard_ok():
            return

        def picked(path):
            def done(r):
                self.base, self.img, self.edited = None, path, True
                self._forget()
                self._show(r)
                self.app.log(f"opened {path}: {len(r['channels'])} channels", "ok")
            self._run("show", ["--img", path], done)
        self._pick(False, "Open a radio image", "*.img", IMG_TYPES, picked)

    def on_save(self):
        def picked(path):
            changes = self.p2_changes()
            self._run("save", ["--img", self.img, "--out", path, "--ops",
                               json.dumps([{"settings": changes}] if changes else [])],
                      lambda r: self.app.log(f"saved {path}", "ok"))
        self._pick(True, "Save the radio image", "TD-H9.img", IMG_TYPES, picked)

    def on_export(self):
        def picked(path):
            self._run("export-csv", ["--img", self.img, "--out", path],
                      lambda r: self.app.log(f"exported {r['count']} channels to {path}", "ok"))
        self._pick(True, "Export the channels", "TD-H9-channels.csv", CSV_TYPES, picked)

    def _changed(self, r, out, p2, select=()):
        """The page now holds `out`, not written yet. P2 changes made on the page before this stay."""
        self.past.append((self.img, self.edited, self.said))
        self.future = []
        self._hold(out, True, r, p2, select)

    def _hold(self, img, edited, r, p2, select=()):
        self.img, self.edited = img, edited
        self._show(r, select)
        for name, value in p2.items():
            self.p2[name][1].set(value)

    def _step(self, back, ahead, word):
        if back and not self.working:
            ahead.append((self.img, self.edited, self.said))
            sel = self.selected()
            self._hold(*back.pop(), self.p2_changes(), sel)
            self._refresh()
            self.app.log(word, "muted")

    def on_undo(self):
        self._step(self.past, self.future, "undone")

    def on_redo(self):
        self._step(self.future, self.past, "redone")

    def edit(self, ops, select, ok=lambda: None, failed=None):
        out, p2 = self._temp(), self.p2_changes()

        def done(r):
            self._changed(r, out, p2, select)
            ok()
        self._run("edit", ["--img", self.img, "--out", out, "--ops", json.dumps(ops)], done, failed)

    def selected(self):
        return sorted(int(x) for x in self.tv.selection())

    def _can(self, key):
        return str(self.buttons[key].cget("state")) == "normal"

    def on_edit(self):
        sel = self.selected()
        if sel and not self.working:
            ChannelWindow(self, self.channels[sel[0]], sel[0] if len(sel) == 1 else sel)

    def on_add(self):
        lo, hi = self.choices["bounds"]
        free = next((n for n in range(lo, hi + 1) if n not in self.channels), None)
        if free is None:
            self.app.log("every channel is used", "warn")
            return
        ChannelWindow(self, {"number": free, "name": "", "rx": "", "duplex": "", "shift": "", "txtone": "",
                             "rxtone": "", "mode": "NFM", "power": self.choices["powers"][-1], "scan": "Yes",
                             **{name: first for name, _, _, first in self.choices["extra"]}}, None)

    def on_delete(self):
        sel = self.selected()
        if sel and self._can("delete"):
            what = f"channel {sel[0]} {self.channels[sel[0]]['name']}".strip() if len(sel) == 1 \
                else f"{len(sel)} channels"
            self.edit([{"delete": sel}], (), lambda: self.app.log(f"deleted {what} (UNDO brings it back)", "ok"))

    def on_copy(self):
        sel = self.selected()
        if sel and self._can("copy"):
            self.clip = (self.img, sel)
            self.app.log(f"copied {len(sel)} channel{'s' * (len(sel) > 1)}", "muted")
            self._refresh()

    def on_paste(self):
        """Into the free channels after the selected one: never over a channel."""
        if not self._can("paste"):
            return
        img, copied = self.clip
        lo, hi = self.choices["bounds"]
        start = max(self.selected() or [lo - 1]) + 1
        free = [n for n in list(range(start, hi + 1)) + list(range(lo, start)) if n not in self.channels]
        if len(free) < len(copied):
            self.app.log(f"only {len(free)} free channels left, {len(copied)} copied", "warn")
            return
        to = free[:len(copied)]
        self.edit([{"layout": dict(zip(to, copied)), "from": img}], to,
                  lambda: self.app.log(f"pasted into channel{'s' * (len(to) > 1)} {', '.join(map(str, to))}", "ok"))

    def on_move(self, step):
        """Swap each selected channel with its neighbour (used or not)."""
        if not self._can("up"):
            return
        lo, hi = self.choices["bounds"]
        sel, holds = set(self.selected()), {n: n for n in self.channels}
        for n in sorted(sel, reverse=step > 0):
            to = n + step
            if lo <= to <= hi and to not in sel:
                holds[to], holds[n] = holds.get(n), holds.get(to)
                sel = sel - {n} | {to}
        layout = {n: frm for n, frm in holds.items() if frm != (n if n in self.channels else None)}
        if layout:
            self.edit([{"layout": layout}], sorted(sel))

    def on_sort(self):
        a, C = self.app, self.c
        m = tk.Menu(a.root, tearoff=0, bg=C["CHIP"], fg=C["TEXT"], font=a.f_body, bd=0)
        for text, key in (("By name", lambda c: (not c["name"], c["name"].lower())),
                          ("By frequency", lambda c: float(c["rx"]))):
            m.add_command(label=text, command=lambda k=key: self.sort(k))
        b = self.buttons["sort"]
        m.tk_popup(b.winfo_rootx(), b.winfo_rooty() + b.winfo_height())

    def sort(self, key):
        """The selected channels (all, unless several are selected) in order, in the same channel numbers."""
        slots = self.selected()
        slots = slots if len(slots) > 1 else sorted(self.channels)
        layout = {n: frm for n, frm in zip(slots, sorted(slots, key=lambda n: key(self.channels[n]))) if n != frm}
        if layout:
            self.edit([{"layout": layout}], (), lambda: self.app.log(
                f"sorted {len(slots)} channels (UNDO puts them back)", "ok"))

    def on_import(self):
        def picked(path):
            out, keep = self._temp(), self.p2_changes()

            def done(r):
                self.app.log(f"{os.path.basename(path)}: {r['changed']} channels changed, {r['same']} the same, "
                             f"{r['cleared']} cleared, {r['skipped']} not used", "warn" if r["skipped"] else "ok")
                if not (r["changed"] or r["cleared"]):
                    return
                self._changed(r, out, keep)
            self._run("import-csv", ["--img", self.img, "--csv", path, "--out", out]
                      + (["--clear-others"] if self.v_clear.get() else []), done)
        self._pick(False, "Import channels", "*.csv", CSV_TYPES, picked)

    def on_write(self, force=False):
        if not force and not self.app._ask(
                "Write to the radio", "Write these channels and settings to the radio?",
                "The radio is read and saved first, then written, read back and compared. Leave the cable in "
                "until it says it's done.", "WRITE"):
            return
        backup, after = self._file("before-write"), self._file("written")

        def done(r):
            if r.get("asked"):
                if self.app._ask("The radio changed", "The radio isn't as it was when you read it.",
                                 "Something was changed on it since. Writing replaces that with what's on this page. "
                                 f"What's in it now is saved as {os.path.basename(backup)}.", "WRITE ANYWAY",
                                 danger=True, default_yes=False):
                    self.app.root.after(10, lambda: self.on_write(force=True))
                return
            if r.get("nothing"):
                self.app.log("nothing written: the radio already holds this", "ok")
                self.base = self.img = backup
            else:
                self.base = self.img = after
                self._show(r)
                self.app.log("write: done, read back and it matches. The radio as it was: " + backup, "ok")
            self.edited = False
            self._forget()
            self.p2 = {k: (v.get().rstrip(), v) for k, (_, v) in self.p2.items()}
            self.quiet = True
            for _, v in self.p2.values():
                v.set(v.get())                          # nothing is marked as changed any more
            self.quiet = False
        args = ["--port", self.v_port.get(), "--img", self.img, "--backup", backup, "--out", after]
        if self.base:
            args += ["--base", self.base]
        if force:
            args.append("--force")
        if self.p2_changes():
            args += ["--settings", json.dumps(self.p2_changes())]
        self._run("write", args, done)

    # ------------------------------------------------------------------ running the worker
    def _run(self, cmd, args, done, failed=None):
        if self.working:
            return
        self.working = cmd
        self._refresh()
        if cmd != "edit":
            self.app.log(f"> {cmd}", "accent")

        def work():
            res = None
            try:
                chatter = os.path.expanduser("~/.config/h9flash/program.log")   # CHIRP's own messages
                os.makedirs(os.path.dirname(chatter), exist_ok=True)
                errors = open(chatter, "w")
                p = subprocess.Popen([self.python, "-W", "ignore", WORKER, {"save": "edit"}.get(cmd, cmd)] + args, stdin=subprocess.DEVNULL,
                                     stdout=subprocess.PIPE, stderr=errors, text=True, errors="replace",
                                     start_new_session=True)     # closing the window doesn't cut a write short
                for line in p.stdout:
                    if line.startswith(RESULT):
                        res = json.loads(line[len(RESULT):])
                    else:
                        self.q.put(("line", line.rstrip()))
                p.wait()
            except (OSError, ValueError) as e:
                res = {"ok": False, "error": str(e)}
            self.q.put(("done", res or {"ok": False, "error": "it stopped without saying why "
                                                               "(see ~/.config/h9flash/program.log)"}, done, failed))
        threading.Thread(target=work, daemon=True).start()

    def _pump(self):
        try:
            while True:
                m = self.q.get_nowait()
                if m[0] == "line":
                    if m[1].startswith(PROGRESS):
                        pct, what = m[1][len(PROGRESS):].split(" ", 1)
                        self.l_stage.configure(text=what.upper())
                        self.pb.configure(value=int(pct))
                    elif m[1]:
                        self.app.log(m[1], "warn" if m[1].startswith(("not used", "note:")) else "muted")
                    continue
                _, res, done, failed = m
                cmd, self.working = self.working, ""
                self.l_stage.configure(text="")
                self.pb.configure(value=0)
                if res.get("ok"):
                    done(res)
                elif failed:
                    failed(res.get("error", ""))
                else:
                    self.app.log(f"{cmd}: {res.get('error')}", "err")
                self._refresh()
        except queue.Empty:
            pass
        self.app.root.after(100, self._pump)
