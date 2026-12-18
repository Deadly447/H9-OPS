"""The APRS CHIP tab of H9 OPS Desktop: update the TD-H9's APRS chip with TIDRADIO's APRS-x.y.z.bin.

Everything is done by h9aprs.py; this file is only the page. Linux only for now: on Windows the
page says to use TIDRADIO's own APRS updater.

The radio's USB serial port looks the same in normal mode and in APRS update mode (PTT + 7), so
the page can't tell them apart: the user ticks a box saying the radio was turned on with PTT + 7.
"""
from __future__ import annotations

import os
import queue
import stat
import sys
import threading
import time
import tkinter as tk

import h9aprs as A

HOW = "Radio off, USB-C cable in, hold PTT + 7 while turning it on (APRS update mode)."
# Sending is off on Linux (Windows sends): after an update from Linux the radio stayed at "APRS Info: Querying..." (the
# same file from Windows is fine), with identical USB traffic. Until that's understood, the tab
# checks the file and the Windows updater does the update. H9OPS_APRS_SEND=1 turns it on (testing).
SENDING = os.environ.get("H9OPS_APRS_SEND") == "1"
OFF_NOTE = ("Updating the APRS chip from Linux is off for now: after an update from Linux the radio stayed "
            "at \"APRS Info: Querying...\" (the same file from Windows is fine). Update it from Windows, with "
            "this tab in H9 OPS Desktop for Windows or with H9-APRS-Updater (tools/aprs-updater in H9 OPS). "
            "Here the tab checks the file and shows its SHA-256.")
TYPES = (("TD-H9 APRS firmware (APRS*.bin)", "APRS*.bin aprs*.bin *.bin *.BIN"),)
PORT_SCAN_MS = 2000


def find_aprs_bins(roots, extra_dirs=(), limit=3):
    """Newest APRS*.bin files first, as [(path, mtime, size)]: the same folders as the .fw list."""
    seen, found, budget = set(), [], 20000
    for root, depth in [(os.path.normpath(os.path.expanduser(r)), d) for r, d in roots] + \
            [(os.path.normpath(d), 1) for d in extra_dirs if d]:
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
                n = name.lower()
                if not (n.startswith("aprs") and n.endswith(".bin")):
                    continue
                path = os.path.join(dirpath, name)
                try:
                    st = os.lstat(path)
                except OSError:
                    continue
                if not stat.S_ISREG(st.st_mode) or not A.MIN_SIZE <= st.st_size <= A.MAX_SIZE:
                    continue
                if (st.st_dev, st.st_ino) in seen:
                    continue
                seen.add((st.st_dev, st.st_ino))
                found.append((st.st_mtime, path, st.st_size))
    found.sort(reverse=True)
    return [(p, m, n) for m, p, n in found[:limit]]


class AprsPage:
    def __init__(self, app, parent, roots=()):
        self.app = app
        self.c = app.colors
        self.roots = roots
        self.q: queue.Queue = queue.Queue()
        self.stop = threading.Event()
        self.working = False
        self.fw: A.AprsFirmware | None = None
        self.ports: list[tuple[str, str]] = []
        self.v_port = tk.StringVar(value="")         # the path
        self.v_show = tk.StringVar(value="")         # what the menu shows
        self.v_ready = tk.BooleanVar(value=False)
        self._build(parent)
        self.v_ready.trace_add("write", lambda *a: self._refresh())
        self.v_port.trace_add("write", lambda *a: (self.v_show.set(self._port_label()), self._refresh()))
        self.v_show.set(self._port_label())
        self._refresh()

    def start(self):
        """Once the window's log exists: find ports, load the newest APRS .bin, start watching."""
        app = self.app
        self.scan_ports()
        last = app.config.get("aprs_file")
        found = find_aprs_bins(self.roots, [app.config.get("aprs_dir")])
        pick = last if last and os.path.isfile(last) else (found[0][0] if found else None)
        if pick:
            self.load(pick, quiet=True)
        self._refresh()
        app.root.after(100, self._pump)
        app.root.after(PORT_SCAN_MS, self._watch)

    # ------------------------------------------------------------------ layout
    def _build(self, parent):
        a, C = self.app, self.c
        S, T, MU = C["SURFACE"], C["TEXT"], C["MUTED"]

        c = a._card(parent, "APRS FIRMWARE")
        row = tk.Frame(c, bg=S)
        row.pack(fill="x")
        self.b_open = a._button(row, "OPEN…", self.on_open)
        self.b_open.pack(side="left")
        self.l_file = tk.Label(row, text="no file", bg=S, fg=MU, font=a.f_bold, anchor="w")
        self.l_file.pack(side="left", padx=12, fill="x", expand=True)
        self.l_stat = tk.Label(c, text="TIDRADIO's APRS-x.y.z.bin (not a .fw: that's the main firmware, "
                                       "on the FIRMWARE tab)", bg=S, fg=MU, font=a.f_body, anchor="w",
                               justify="left", wraplength=760)
        self.l_stat.pack(fill="x", pady=(6, 0))

        c = a._card(parent, "RADIO")
        if not self.supported:
            tk.Label(c, text=OFF_NOTE, bg=S, fg=C["WARN"], font=a.f_body, anchor="w", justify="left",
                     wraplength=760).pack(fill="x", pady=(0, 6))
        tk.Label(c, text=HOW, bg=S, fg=MU, font=a.f_body, anchor="w").pack(fill="x", pady=(0, 6))
        row = tk.Frame(c, bg=S)
        row.pack(fill="x")
        tk.Label(row, text="PORT", bg=S, fg=MU, font=a.f_head, width=9, anchor="w").pack(side="left")
        self.m_port = tk.OptionMenu(row, self.v_show, "")
        self.m_port.configure(bg=C["CHIP"], fg=T, activebackground=C["BORDER"], activeforeground=T, relief="flat",
                              bd=0, highlightthickness=0, font=a.f_body, width=44, anchor="w")
        self.m_port["menu"].configure(bg=C["CHIP"], fg=T, activebackground=C["ACCENT"],
                                      activeforeground="#000000", font=a.f_body)
        self.m_port.pack(side="left")
        self.b_rescan = a._button(row, "REFRESH", self.scan_ports)
        self.b_rescan.pack(side="left", padx=(8, 0))
        self.c_ready = a._check(c, "The radio was turned on holding PTT + 7 (APRS update mode)", self.v_ready)
        self.c_ready.pack(anchor="w", pady=(8, 0))
        tk.Label(c, text="Normal mode uses the same USB port, so the window can't tell: tick this once the "
                         "radio is in APRS update mode.", bg=S, fg=MU, font=a.f_head, anchor="w",
                 justify="left", wraplength=760).pack(fill="x", pady=(2, 0))

        c = a._card(parent, "UPDATE APRS CHIP")
        row = tk.Frame(c, bg=S)
        row.pack(fill="x")
        tk.Label(row, text="Sends the file in 128-byte blocks; the radio answers each one.\n"
                           "The main firmware and the radio's settings are not touched.",
                 bg=S, fg=MU, font=a.f_body, anchor="w", justify="left").pack(side="left", fill="x", expand=True)
        self.b_stop = a._button(row, "STOP", self.on_stop)
        self.b_stop.pack(side="right", padx=(8, 0))
        self.b_update = a._button(row, "UPDATE", self.on_update, primary=True)
        self.b_update.pack(side="right")
        prow = tk.Frame(c, bg=S)
        prow.pack(fill="x", pady=(10, 0))
        self.l_stage = tk.Label(prow, text="", bg=S, fg=C["ACCENT"], font=a.f_head, width=14, anchor="w")
        self.l_stage.pack(side="left")
        from tkinter import ttk
        self.pb = ttk.Progressbar(prow, style="Amber.Horizontal.TProgressbar", maximum=100)
        self.pb.pack(side="left", fill="x", expand=True)
        self.l_pct = tk.Label(prow, text="", bg=S, fg=T, font=a.f_body, width=5, anchor="e")
        self.l_pct.pack(side="left")

    # ------------------------------------------------------------------ state
    @property
    def supported(self):
        return sys.platform == "win32" or SENDING

    def can_update(self):
        return (self.supported and not self.working and not self.app.busy and self.fw is not None
                and bool(self.v_port.get()) and self.v_ready.get())

    def _refresh(self):
        ok = self.can_update()
        idle = not self.working
        self.b_update.configure(state="normal" if ok else "disabled", bg=self.c["ACCENT"] if ok else self.c["CHIP"])
        self.b_stop.configure(state="normal" if self.working else "disabled")
        for w in (self.b_open, self.b_rescan, self.m_port, self.c_ready):
            w.configure(state="normal" if idle else "disabled")

    def scan_ports(self):
        if self.working or not self.supported:
            return
        ports = A.find_ports()
        if ports == self.ports:
            return
        gone = {p for p, _ in self.ports} - {p for p, _ in ports}
        new = [p for p in ports if p not in self.ports]
        self.ports = ports
        menu = self.m_port["menu"]
        menu.delete(0, "end")
        for path, label in ports:
            menu.add_command(label=label, command=lambda p=path: self.v_port.set(p))
        cur = self.v_port.get()
        if cur not in [p for p, _ in ports]:
            self.v_port.set(ports[0][0] if ports else "")
            if cur in gone:
                self.v_ready.set(False)                  # unplugged or turned off: ask again
        self.v_show.set(self._port_label())
        for path, label in new:
            self.app.log(f"serial port: {label}", "muted")

    def _port_label(self):
        return dict(self.ports).get(self.v_port.get(), "no serial port: plug the radio in")

    def _watch(self):
        try:
            self.scan_ports()
            self._refresh()
        except tk.TclError:
            return
        self.app.root.after(PORT_SCAN_MS, self._watch)

    # ------------------------------------------------------------------ file
    def on_open(self):
        if self.working:
            return
        d = self.app.config.get("aprs_dir")
        if not (d and os.path.isdir(d)):
            d = os.path.dirname(self.fw.path) if self.fw else os.path.expanduser("~/Downloads")
        if not os.path.isdir(d):
            d = os.path.expanduser("~")

        def done(path):
            if path:
                self.app.config["aprs_dir"] = os.path.dirname(path)
                self.load(path)
        self.app._pick(False, "TD-H9 APRS firmware", os.path.join(d, "APRS*.bin"), done, TYPES)

    def load(self, path, quiet=False):
        try:
            fw = A.AprsFirmware(path)
        except A.AprsError as e:
            self.fw = None
            self.l_file.configure(text=os.path.basename(path), fg=self.c["RED"])
            self.l_stat.configure(text=str(e), fg=self.c["RED"])
            self.app.log(f"{os.path.basename(path)}: {e}", "err")
        else:
            self.fw = fw
            self.l_file.configure(text=os.path.basename(path), fg=self.c["TEXT"])
            self.l_stat.configure(text=f"{fw.size:,} bytes · {fw.blocks} blocks · checks OK\n"
                                       f"sha256 {fw.sha256}", fg=self.c["OK"])
            self.app.config["aprs_file"] = path
            self.app.save_config()
            self.app.log(("APRS firmware loaded: " if quiet else "") + fw.summary(), "muted" if quiet else "")
        self._refresh()

    # ------------------------------------------------------------------ update
    def on_stop(self):
        self.stop.set()
        self.app.log("stopping after this block…", "warn")

    def on_update(self):
        if not self.can_update():
            return
        port, fw = self.v_port.get(), self.fw
        if not self.app._ask("Update the APRS chip", f"Send {os.path.basename(fw.path)} to the APRS chip?",
                             f"On {port}. The radio must be in APRS update mode (turned on holding PTT + 7). "
                             "Don't unplug it until the window says done.", "UPDATE"):
            return
        self.working = True
        self.app.busy = True                             # the FIRMWARE tab waits
        self.app._refresh()
        self.stop.clear()
        self.pb.configure(value=0)
        self.l_pct.configure(text="")
        self.l_stage.configure(text="SENDING", fg=self.c["ACCENT"])
        self._refresh()
        self.app.log(f"> APRS chip: {os.path.basename(fw.path)} → {port}", "accent")
        self.app.log(f"  sha256 {fw.sha256}", "muted")
        threading.Thread(target=self._work, args=(port, fw), daemon=True).start()

    def _post(self, *m):
        self.q.put(m)

    def _work(self, path, fw):
        t0 = time.monotonic()
        try:
            port = A.open_port(path, log=lambda t: self._post("log", "  " + t, "muted"))
            try:
                A.flash(port, fw, log=lambda t: self._post("log", "  " + t, ""),
                        progress=lambda d, t: self._post("progress", d, t), stop=self.stop)
            finally:
                port.close()
            self._post("log", f"  APRS chip updated in {time.monotonic() - t0:.0f} s", "ok")
            self._post("done", True)
        except A.Stopped as e:
            self._post("log", f"  stopped: {e}", "warn")
            self._post("done", False)
        except (A.AprsError, PermissionError) as e:
            self._post("log", f"  {e}", "err")
            self._post("done", False)
        except Exception as e:                           # shown, never swallowed
            self._post("log", f"  {type(e).__name__}: {e}", "err")
            self._post("done", False)

    def _pump(self):
        try:
            while True:
                m = self.q.get_nowait()
                if m[0] == "log":
                    self.app.log(m[1], m[2])
                elif m[0] == "progress":
                    pct = int(m[1] * 100 / max(m[2], 1))
                    self.pb.configure(value=pct)
                    self.l_pct.configure(text=f"{pct}%")
                elif m[0] == "done":
                    self.working = False
                    self.app.busy = False
                    self.v_ready.set(False)              # the chip restarts: next time, PTT + 7 again
                    self.l_stage.configure(text="DONE" if m[1] else ("STOPPED" if self.stop.is_set() else "FAILED"),
                                           fg=self.c["OK"] if m[1] else self.c["RED"])
                    self.app._refresh()
                    self._refresh()
        except queue.Empty:
            pass
        except tk.TclError:
            return
        self.app.root.after(100, self._pump)
