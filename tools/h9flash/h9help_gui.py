"""The HELP tab of H9 OPS Desktop: sections on the left, a search box, and the text (h9help.py)."""
from __future__ import annotations

import re
import tkinter as tk
from tkinter import ttk

import h9help as H


class HelpPage:
    def __init__(self, app, parent):
        self.app, self.c = app, app.colors
        a, C = app, self.c
        S, T, MU = C["SURFACE"], C["TEXT"], C["MUTED"]
        c = a._card(parent, "HELP")
        c.pack_configure(fill="both", expand=True)
        c.master.pack_configure(fill="both", expand=True)
        row = tk.Frame(c, bg=S)
        row.pack(fill="x", pady=(0, 8))
        tk.Label(row, text="Search", bg=S, fg=MU, font=a.f_body).pack(side="left", padx=(0, 8))
        self.v_find = tk.StringVar()
        self.e_find = tk.Entry(row, textvariable=self.v_find, bg=C["CHIP"], fg=T, font=a.f_body, relief="flat",
                               insertbackground=T, width=30)
        self.e_find.pack(side="left", ipady=4)
        tk.Label(row, text="a setting, or words from an error, such as  scan  or  cable", bg=S, fg=MU,
                 font=a.f_log).pack(side="left", padx=10)
        body = tk.Frame(c, bg=S)
        body.pack(fill="both", expand=True)
        left = tk.Frame(body, bg=S)
        left.pack(side="left", fill="y", padx=(0, 12))
        self.buttons = {}
        for title, _ in H.SECTIONS:
            b = a._button(left, title, lambda t=title: self.show(t))
            b.configure(anchor="w", width=19, padx=10, pady=2)
            b.pack(fill="x", pady=(0, 3))
            self.buttons[title] = b
        self.text = tk.Text(body, bg=C["BG"], fg=T, font=a.f_body, relief="flat", bd=0, wrap="word", padx=16, pady=10,
                            height=10, width=40, spacing2=2, cursor="arrow", highlightthickness=1,
                            highlightbackground=C["BORDER"], highlightcolor=C["BORDER"], selectbackground=C["BORDER"],
                            selectforeground=T)
        sb = ttk.Scrollbar(body, style="Dark.Vertical.TScrollbar", command=self.text.yview)
        self.text.configure(yscrollcommand=sb.set)
        sb.pack(side="right", fill="y")
        self.text.pack(side="left", fill="both", expand=True)
        self.text.tag_configure("head", foreground=C["ACCENT"], font=a.f_bold, spacing1=14, spacing3=4)
        self.text.tag_configure("first", spacing1=0)
        self.text.tag_configure("where", foreground=MU, font=a.f_log)
        self.text.tag_configure("hit", background=C["CHIP"])
        self.text.bind("<Key>", self._key)
        self.v_find.trace_add("write", lambda *_: self._search())
        self.show(H.SECTIONS[0][0])

    @staticmethod
    def _key(e):
        """Reading and copying only."""
        if e.state & 4 and e.keysym.lower() in ("c", "a") or e.keysym in ("Up", "Down", "Prior", "Next", "Home", "End"):
            return None
        return "break"

    def _write(self, entries, words=(), sections=False):
        t = self.text
        t.delete("1.0", "end")
        self.marks = {}
        for i, (section, name, head, text) in enumerate(entries):
            self.marks[name] = t.index("end-1c")
            t.insert("end", head, ("head", "first") if not i else "head")
            t.insert("end", (f"   {section}" if sections else "") + "\n", "where")
            t.insert("end", text + "\n")
        for w in words:
            at = "1.0"
            while True:
                at = t.search(w, at, "end", nocase=True)
                if not at:
                    break
                end = f"{at}+{len(w)}c"
                t.tag_add("hit", at, end)
                at = end
        t.yview_moveto(0)

    def show(self, title, name=""):
        """A section, scrolled to one of its settings if it's named."""
        if self.v_find.get():
            self.v_find.set("")
        self._light(title)
        self._write([(title, n, h, x) for n, h, x in dict(H.SECTIONS)[title]])
        if name in self.marks and name:
            self.text.update_idletasks()
            self.text.yview(self.marks[name])

    def _light(self, title):
        for t, b in self.buttons.items():
            b.configure(bg=self.c["ACCENT" if t == title else "CHIP"], fg="#000000" if t == title else self.c["TEXT"])

    def _search(self):
        words = self.v_find.get().strip()
        if not words:
            if not self._lit():
                self.show(H.SECTIONS[0][0])
            return
        self._light(None)
        found = H.find(words)
        self._write(found or [("", "", "Nothing found", f"No help mentions \"{words}\". Try one word, such as cable, "
                                                         "tone or offset.")], re.split(r"\s+", words), bool(found))

    def _lit(self):
        return any(b.cget("bg") == self.c["ACCENT"] for b in self.buttons.values())

    def about(self, name):
        """Open the tab at a setting (clicking its name on the PROGRAM tab)."""
        section = H.place(name)
        if section:
            self.app.show_page("help")
            self.show(section, H.entry(name))
