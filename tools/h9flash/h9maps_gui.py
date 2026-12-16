"""The Maps tab of H9 OPS Desktop: pick an area and map types, see the sizes, make the files.

Everything is done by h9maps.py; this file is only the page. The files go to a folder on this
computer (default ~/h9-maps); copy them to the phone and choose them in H9 OPS.
"""
from __future__ import annotations

import os
import queue
import shutil
import subprocess
import sys
import threading
import tkinter as tk
import webbrowser
from tkinter import filedialog

import h9maps as M

MILES = ("15", "40", "100")
INFO = {
    "street": "roads, trails, places · worldwide",
    "terrain": "shading, contours · worldwide",
    "topo": "USGS topo sheets · US only",
    "satellite": "aerial photos · US only",
}
DETAIL = {13: "less detail", 14: "more detail", 15: "most detail", 16: "sharpest (big)",
          10: "less detail", 11: "more detail", 12: "most detail"}
BIG = 2_000_000_000          # warn above this


class MapsPage:
    def __init__(self, app, parent):
        self.app = app
        self.c = app.colors
        self.q: queue.Queue = queue.Queue()
        self.stop = threading.Event()
        self.working = False
        self.area = None
        self.made: list[str] = []
        cfg = app.config.get("maps_last", {})
        self.v_place = tk.StringVar(value=cfg.get("place", ""))
        self.v_miles = tk.StringVar(value=cfg.get("miles", "40"))
        self.v_name = tk.StringVar(value=cfg.get("name", "h9-map"))
        self.v_folder = tk.StringVar(value=cfg.get("folder", os.path.join(os.path.expanduser("~"), "h9-maps")))
        self.v_kind = {k: tk.BooleanVar(value=k in cfg.get("kinds", ["street", "terrain"])) for k in M.KINDS}
        self.v_zoom = {k: tk.StringVar(value=str(cfg.get("zooms", {}).get(k, M.DEFAULT_ZOOM[k]))) for k in M.KINDS}
        self.v_preset = tk.StringVar(value="—")
        self._build(parent)
        for v in [self.v_place, self.v_miles] + list(self.v_kind.values()) + list(self.v_zoom.values()):
            v.trace_add("write", lambda *a: self._changed())
        self._changed()
        app.root.after(100, self._pump)

    # ------------------------------------------------------------------ layout
    def _build(self, parent):
        a, C = self.app, self.c
        S, T, MU = C["SURFACE"], C["TEXT"], C["MUTED"]

        c = a._card(parent, "AREA")
        row = tk.Frame(c, bg=S)
        row.pack(fill="x")
        tk.Label(row, text="Place", bg=S, fg=MU, font=a.f_head, width=7, anchor="w").pack(side="left")
        self.e_place = tk.Entry(row, textvariable=self.v_place, bg=C["BG"], fg=T, insertbackground=T,
                                relief="flat", font=a.f_body, highlightthickness=1,
                                highlightbackground=C["BORDER"], highlightcolor=C["ACCENT"])
        self.e_place.pack(side="left", fill="x", expand=True, ipady=4)
        self.b_pick = a._button(row, "PICK ON A MAP…", self.on_pick)
        self.b_pick.pack(side="left", padx=(8, 0))
        tk.Label(c, text="coordinates (lat, lon), a box (west,south,east,north), a Google Maps or "
                         "OpenStreetMap link, or the text from H9 OPS → Get a map for your area",
                 bg=S, fg=MU, font=a.f_head, anchor="w", justify="left", wraplength=720).pack(fill="x", pady=(4, 6))
        row = tk.Frame(c, bg=S)
        row.pack(fill="x")
        tk.Label(row, text="Size", bg=S, fg=MU, font=a.f_head, width=7, anchor="w").pack(side="left")
        for m in MILES:
            tk.Radiobutton(row, text=f"{m} mi", value=m, variable=self.v_miles, indicatoron=0, bg=C["CHIP"],
                           fg=T, selectcolor=C["ACCENT"], activebackground=C["BORDER"], font=a.f_bold,
                           relief="flat", bd=0, padx=10, pady=3, highlightthickness=0,
                           cursor="hand2").pack(side="left", padx=(0, 6))
        tk.Label(row, text="or", bg=S, fg=MU, font=a.f_body).pack(side="left", padx=(4, 6))
        self.e_miles = tk.Entry(row, textvariable=self.v_miles, width=5, bg=C["BG"], fg=T, insertbackground=T,
                                relief="flat", font=a.f_body, highlightthickness=1, highlightbackground=C["BORDER"])
        self.e_miles.pack(side="left", ipady=3)
        tk.Label(row, text="miles each way from a point", bg=S, fg=MU, font=a.f_body).pack(side="left", padx=6)
        self.l_area = tk.Label(c, text="", bg=S, fg=MU, font=a.f_bold, anchor="w", justify="left")
        self.l_area.pack(fill="x", pady=(8, 0))

        c = a._card(parent, "MAPS")
        grid = tk.Frame(c, bg=S)
        grid.pack(fill="x")
        self.l_size = {}
        self.m_zoom = {}
        for i, k in enumerate(M.KINDS):
            a._check(grid, M.LABEL[k], self.v_kind[k]).grid(row=i, column=0, sticky="w", pady=2)
            opts = [str(z) for z in M.ZOOMS[k]]
            om = tk.OptionMenu(grid, self.v_zoom[k], *opts)
            om.configure(bg=C["CHIP"], fg=T, activebackground=C["BORDER"], activeforeground=T, relief="flat",
                         bd=0, highlightthickness=0, font=a.f_body, width=3)
            om["menu"].configure(bg=C["CHIP"], fg=T, activebackground=C["ACCENT"], activeforeground="#000000",
                                 font=a.f_body)
            om.grid(row=i, column=1, sticky="w", padx=(10, 4))
            self.m_zoom[k] = om
            tk.Label(grid, text="zoom", bg=S, fg=MU, font=a.f_head).grid(row=i, column=2, sticky="w")
            tk.Label(grid, text=INFO[k], bg=S, fg=MU, font=a.f_body, anchor="w").grid(row=i, column=3, sticky="w",
                                                                                     padx=(10, 10))
            self.l_size[k] = tk.Label(grid, text="", bg=S, fg=T, font=a.f_body, anchor="e")
            self.l_size[k].grid(row=i, column=4, sticky="e")
        grid.columnconfigure(3, weight=1)
        row = tk.Frame(c, bg=S)
        row.pack(fill="x", pady=(8, 0))
        self.b_estimate = a._button(row, "ESTIMATE SIZES", self.on_estimate)
        self.b_estimate.pack(side="left")
        self.l_total = tk.Label(row, text="", bg=S, fg=T, font=a.f_bold, anchor="w")
        self.l_total.pack(side="left", padx=12)
        tk.Label(c, text="On the phone: street map → Map file · terrain, topo or satellite → Terrain (one at a time)",
                 bg=S, fg=MU, font=a.f_head, anchor="w").pack(fill="x", pady=(6, 0))

        c = a._card(parent, "MAKE")
        row = tk.Frame(c, bg=S)
        row.pack(fill="x")
        tk.Label(row, text="Name", bg=S, fg=MU, font=a.f_head, width=7, anchor="w").pack(side="left")
        tk.Entry(row, textvariable=self.v_name, width=18, bg=C["BG"], fg=T, insertbackground=T, relief="flat",
                 font=a.f_body, highlightthickness=1, highlightbackground=C["BORDER"]).pack(side="left", ipady=3)
        tk.Label(row, text="Folder", bg=S, fg=MU, font=a.f_head).pack(side="left", padx=(14, 6))
        tk.Entry(row, textvariable=self.v_folder, bg=C["BG"], fg=T, insertbackground=T, relief="flat",
                 font=a.f_body, highlightthickness=1, highlightbackground=C["BORDER"]).pack(
            side="left", fill="x", expand=True, ipady=3)
        self.b_folder = a._button(row, "CHOOSE…", self.on_folder)
        self.b_folder.pack(side="left", padx=(8, 0))
        row = tk.Frame(c, bg=S)
        row.pack(fill="x", pady=(8, 0))
        tk.Label(row, text="Preset", bg=S, fg=MU, font=a.f_head, width=7, anchor="w").pack(side="left")
        self.m_preset = tk.OptionMenu(row, self.v_preset, "")
        self.m_preset.configure(bg=C["CHIP"], fg=T, activebackground=C["BORDER"], activeforeground=T,
                                relief="flat", bd=0, highlightthickness=0, font=a.f_body, width=16)
        self.m_preset["menu"].configure(bg=C["CHIP"], fg=T, activebackground=C["ACCENT"],
                                        activeforeground="#000000", font=a.f_body)
        self.m_preset.pack(side="left")
        self.b_save_preset = a._button(row, "SAVE AS PRESET", self.on_save_preset)
        self.b_save_preset.pack(side="left", padx=(8, 0))
        self.b_del_preset = a._button(row, "DELETE", self.on_delete_preset)
        self.b_del_preset.pack(side="left", padx=(8, 0))
        self.b_make = a._button(row, "MAKE MAPS", self.on_make, primary=True)
        self.b_make.pack(side="right")
        self.b_stop = a._button(row, "STOP", self.on_stop)
        self.b_stop.pack(side="right", padx=(0, 8))
        prow = tk.Frame(c, bg=S)
        prow.pack(fill="x", pady=(10, 0))
        self.l_stage = tk.Label(prow, text="", bg=S, fg=C["ACCENT"], font=a.f_head, width=22, anchor="w")
        self.l_stage.pack(side="left")
        from tkinter import ttk
        self.pb = ttk.Progressbar(prow, style="Amber.Horizontal.TProgressbar", maximum=100)
        self.pb.pack(side="left", fill="x", expand=True)
        self.l_pct = tk.Label(prow, text="", bg=S, fg=T, font=a.f_body, width=5, anchor="e")
        self.l_pct.pack(side="left")
        self.b_show = a._button(prow, "SHOW IN FOLDER", self.on_show)
        self.b_show.pack(side="left", padx=(10, 0))
        self._fill_presets()

    # ------------------------------------------------------------------ state
    def _changed(self):
        try:
            miles = float(self.v_miles.get())
        except ValueError:
            miles = None
        try:
            self.area, how = M.parse_area(self.v_place.get(), miles)
            self.l_area.configure(text=f"✓ {self.area.describe()}\n  read as: {how}", fg=self.c["OK"])
        except M.MapError as e:
            self.area = None
            self.l_area.configure(text=str(e), fg=self.c["MUTED"] if not self.v_place.get().strip() else self.c["RED"])
        for k in M.KINDS:
            self.l_size[k].configure(text="")
        self.l_total.configure(text="")
        self._refresh()

    def kinds(self):
        return [(k, int(self.v_zoom[k].get())) for k in M.KINDS if self.v_kind[k].get()]

    def _refresh(self):
        ready = self.area is not None and bool(self.kinds()) and not self.working
        for b, on in ((self.b_estimate, ready), (self.b_make, ready), (self.b_stop, self.working),
                      (self.b_pick, not self.working), (self.b_folder, not self.working),
                      (self.b_show, bool(self.made) or os.path.isdir(self.v_folder.get()))):
            b.configure(state="normal" if on else "disabled")
        self.b_make.configure(bg=self.c["ACCENT"] if ready else self.c["CHIP"])

    def _remember(self):
        self.app.config["maps_last"] = self._settings()
        self.app.save_config()

    def _settings(self):
        return {"place": self.v_place.get(), "miles": self.v_miles.get(), "name": self.v_name.get(),
                "folder": self.v_folder.get(), "kinds": [k for k in M.KINDS if self.v_kind[k].get()],
                "zooms": {k: int(self.v_zoom[k].get()) for k in M.KINDS}}

    def _apply(self, s):
        self.v_place.set(s.get("place", ""))
        self.v_miles.set(s.get("miles", "40"))
        self.v_name.set(s.get("name", "h9-map"))
        if s.get("folder"):
            self.v_folder.set(s["folder"])
        for k in M.KINDS:
            self.v_kind[k].set(k in s.get("kinds", []))
            self.v_zoom[k].set(str(s.get("zooms", {}).get(k, M.DEFAULT_ZOOM[k])))

    # ------------------------------------------------------------------ presets
    def _presets(self):
        return self.app.config.setdefault("map_presets", {})

    def _fill_presets(self):
        menu = self.m_preset["menu"]
        menu.delete(0, "end")
        names = sorted(self._presets())
        for n in names:
            menu.add_command(label=n, command=lambda n=n: self.load_preset(n))
        if not names:
            menu.add_command(label="(none yet)", state="disabled")
        if self.v_preset.get() not in names:
            self.v_preset.set("—")

    def load_preset(self, name):
        s = self._presets().get(name)
        if s:
            self.v_preset.set(name)
            self._apply(s)
            self.app.log(f"preset {name!r} loaded", "muted")

    def on_save_preset(self):
        name = self.v_name.get().strip() or "h9-map"
        self._presets()[name] = self._settings()
        self.app.save_config()
        self.v_preset.set(name)
        self._fill_presets()
        self.app.log(f"preset {name!r} saved (named after the map name)", "ok")

    def on_delete_preset(self):
        name = self.v_preset.get()
        if name and name in self._presets():
            del self._presets()[name]
            self.app.save_config()
            self._fill_presets()
            self.app.log(f"preset {name!r} deleted", "muted")

    # ------------------------------------------------------------------ buttons
    def on_pick(self):
        webbrowser.open("https://bboxfinder.com")
        self.app.log("Draw a box on bboxfinder.com, copy the Box numbers (west,south,east,north) and paste "
                     "them into Place.", "muted")

    def on_folder(self):
        start = self.v_folder.get() if os.path.isdir(self.v_folder.get()) else os.path.expanduser("~")
        zen = None if sys.platform == "win32" else shutil.which("zenity")
        if zen:
            r = subprocess.run([zen, "--file-selection", "--directory", "--title=Folder for the maps",
                                f"--filename={start}{os.sep}"], capture_output=True, text=True)
            path = r.stdout.strip() if r.returncode == 0 else ""
        else:
            path = filedialog.askdirectory(parent=self.app.root, initialdir=start, title="Folder for the maps")
        if path:
            self.v_folder.set(os.path.normpath(path))
            self._remember()
            self._refresh()

    def on_show(self):
        folder = self.v_folder.get()
        os.makedirs(folder, exist_ok=True)
        if sys.platform == "win32":
            os.startfile(folder)                       # noqa: E1101 (Windows only)
        else:
            subprocess.Popen(["xdg-open", folder], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def on_stop(self):
        self.stop.set()
        self.app.log("stopping… (topo and satellite carry on where they stopped next time)", "warn")

    def on_estimate(self):
        self._start("estimate")

    def on_make(self):
        self._start("make")

    # ------------------------------------------------------------------ work (thread)
    def _start(self, what):
        if self.working or self.area is None:
            return
        self._remember()
        self.working = True
        self.stop.clear()
        self.pb.configure(value=0)
        self.l_pct.configure(text="")
        self._refresh()
        area, kinds = self.area, self.kinds()
        folder, name = self.v_folder.get(), self.v_name.get()
        self.app.log(f"> {'sizes' if what == 'estimate' else 'make maps'}: {area.describe()}", "accent")
        threading.Thread(target=self._work, args=(what, area, kinds, folder, name), daemon=True).start()

    def _post(self, *m):
        self.q.put(m)

    def _work(self, what, area, kinds, folder, name):
        total = 0
        try:
            for k, z in kinds:
                if self.stop.is_set():
                    raise M.Stopped("stopped")
                label = f"{M.LABEL[k]} (zoom {z})"
                prog = (lambda s, d, t, label=label: self._post("progress", f"{label}: {s}", d, t))
                try:
                    if what == "estimate":
                        self._post("size", k, "…")
                        e = M.estimate(k, area, z, stop=self.stop, progress=prog)
                        total += e["bytes"]
                        self._post("size", k, f"{e['tiles']:,} tiles · about {M.human(e['bytes'])}",
                                   e["bytes"] > BIG)
                    else:
                        out = os.path.join(folder, M.file_name(name, k))
                        self._post("log", f"{label} → {out}", "")
                        r = M.make(k, area, z, out, progress=prog, log=lambda t: self._post("log", t, "muted"),
                                   stop=self.stop)
                        total += r["file_bytes"]
                        self._post("made", out)
                        self._post("size", k, f"✓ {M.human(r['file_bytes'])}")
                        self._post("log", f"  saved {out}: {r['tiles']:,} tiles, {M.human(r['file_bytes'])}, "
                                          "checked", "ok")
                except M.Stopped:
                    raise
                except M.MapError as e:
                    self._post("size", k, "failed")
                    self._post("log", f"  {label}: {e}", "err")
            if what == "estimate":
                self._post("total", f"all together about {M.human(total)}", total > BIG)
            else:
                home = os.path.expanduser("~")
                shown = "~" + folder[len(home):] if folder.startswith(home + os.sep) else folder
                self._post("total", f"done: {M.human(total)} in {shown}", False)
                self._post("log", "Copy the files to the phone, then in H9 OPS: ⋮ → Map file… (street map) "
                                  "and → Terrain (terrain, topo or satellite).", "accent")
        except M.Stopped:
            self._post("log", "  stopped", "warn")
        except Exception as e:                           # shown, never swallowed
            self._post("log", f"  {type(e).__name__}: {e}", "err")
        finally:
            self._post("done")

    def _pump(self):
        try:
            while True:
                m = self.q.get_nowait()
                kind = m[0]
                if kind == "log":
                    self.app.log(m[1], m[2])
                elif kind == "progress":
                    _, stage, d, t = m
                    pct = int(d * 100 / max(t, 1))
                    self.l_stage.configure(text=stage[:40].upper())
                    self.pb.configure(value=pct)
                    self.l_pct.configure(text=f"{pct}%")
                elif kind == "size":
                    big = len(m) > 3 and m[3]
                    self.l_size[m[1]].configure(text=m[2], fg=self.c["WARN"] if big else self.c["TEXT"])
                elif kind == "total":
                    self.l_total.configure(text=m[1] + ("  · big: less detail or a smaller area?" if m[2] else ""),
                                           fg=self.c["WARN"] if m[2] else self.c["OK"])
                elif kind == "made":
                    self.made.append(m[1])
                elif kind == "done":
                    self.working = False
                    self.l_stage.configure(text="DONE" if not self.stop.is_set() else "STOPPED")
                    self._refresh()
        except queue.Empty:
            pass
        self.app.root.after(100, self._pump)
