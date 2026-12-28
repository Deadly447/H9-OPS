"""The PROGRAM tab in the real window, its worker talking to a simulated radio over a pseudo-terminal.
Needs a display (xvfb-run), Linux, and CHIRP: CHIRP_SRC=~/chirp-src, H9_TEST_CHIRP_PYTHON to run the worker."""
import os
import sys
import threading
import time

import pytest

if sys.platform == "win32" or not os.environ.get("DISPLAY"):
    pytest.skip("Linux with a display only", allow_module_level=True)
pytest.importorskip("tkinter")
SRC = os.environ.get("CHIRP_SRC", os.path.expanduser("~/chirp-src"))
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [SRC, os.path.join(HERE, "..", "..", "chirp"), os.path.join(HERE, "..", "chirp-h9")]
pytest.importorskip("chirp")
import test_tdh8_h9 as S          # noqa: E402
import test_h9flash_gui as TG     # noqa: E402
from test_h9prog import CSV, RW   # noqa: E402
G, spin, shot, log_text, loader = TG.G, TG.spin, TG.shot, TG.log_text, TG.loader
app = TG.app


class PtyRadio(S.FakeP21):
    def __init__(self, image, **kw):
        import tty
        super().__init__(image, **kw)
        self.fd, slave = os.openpty()
        tty.setraw(slave)
        self.path = os.ttyname(slave)
        os.close(slave)                            # or the worker finds this program holding the port
        threading.Thread(target=self._serve, daemon=True).start()

    def _serve(self):
        while True:
            try:
                self.write(os.read(self.fd, 256))
                if self.out:
                    os.write(self.fd, self.read(len(self.out)))
            except OSError:                        # nobody has it open
                time.sleep(0.005)


@pytest.fixture
def radio(monkeypatch):
    monkeypatch.setenv("PYTHONPATH", SRC)
    monkeypatch.setenv("H9OPS_CHIRP_PYTHON", os.environ.get("H9_TEST_CHIRP_PYTHON", sys.executable))
    img = bytearray(S.synthetic_image())
    for i in range(12):
        img[0x48 + 16 * i:0x58 + 16 * i] = S.chan(146000000 + 25000 * i, S.bcd(146600000 + 25000 * i))
    r = PtyRadio(bytes(img), rw=RW, p24=True, p26=True)
    monkeypatch.setattr(G.h9prog_gui.A, "find_ports", lambda: [(r.path, r.path + "  (TD-H9)")])
    return r


def test_read_import_write(radio, app, tmp_path, monkeypatch):
    p = app.prog
    app.show_page("program")
    asked = []
    monkeypatch.setattr(G.App, "_ask", lambda self, title, *a, **k: asked.append(title) or True)
    state = lambda k: str(p.buttons[k].cget("state"))
    spin(app, lambda: state("read") == "normal")
    assert state("write") == state("export") == "disabled"
    shot(app, "prog-1-start")
    p.buttons["read"].invoke()
    spin(app, lambda: not p.working, 60)
    assert len(p.tv.get_children()) == 15, log_text(app)
    assert state("write") == "disabled" and not asked
    shot(app, "prog-2-read")

    p.p2["p2_speed"][1].set("Fast")
    assert state("write") == "normal"
    (tmp_path / "in.csv").write_text(CSV)
    monkeypatch.setattr(G.App, "_pick", lambda self, save, title, init, done, types: done(str(tmp_path / "in.csv")))
    p.buttons["import"].invoke()
    spin(app, lambda: not p.working, 60)
    assert "3 channels changed" in log_text(app) and "ZERO goes in channel 16" in log_text(app), log_text(app)
    assert p.p2["p2_speed"][1].get() == "Fast" and not radio.writes
    shot(app, "prog-3-imported")

    p.tv.selection_set("5")                                            # edit a channel in its window
    app.root.update()
    windows = lambda: [w for w in app.root.winfo_children() if isinstance(w, G.tk.Toplevel)]
    made = []
    real = G.h9prog_gui.ChannelWindow
    monkeypatch.setattr(G.h9prog_gui, "ChannelWindow", lambda *a: made.append(real(*a)) or made[-1])
    p.buttons["edit"].invoke()
    e = made[-1]
    e.v["name"].set("Mancos")
    e.v["rx"].set("462.725")
    e.v["tx"].set("RX + offset")
    e.v["txtone"].set("162.x")
    e.save()
    spin(app, lambda: not p.working, 60)
    assert windows() and "TX tone" in e.l_err.cget("text")             # stays open and says why
    shot(app, "prog-3b-under")
    d = os.environ.get("H9FLASH_SHOTS")
    if d:
        import subprocess
        app.root.update()
        subprocess.run(["import", "-window", str(e.w.winfo_id()), d + "/prog-3c-edit.png"], check=False)
    e.v["txtone"].set("162.2")
    e.save()
    spin(app, lambda: not p.working and not windows(), 60)
    assert p.tv.item("5")["values"][1:5] == ["Mancos", "462.72500", "467.72500", "162.2"], p.tv.item("5")
    assert p.p2["p2_speed"][1].get() == "Fast" and not radio.writes
    p.buttons["add"].invoke()
    assert made[-1].v["number"].get() == "17"
    made[-1].v["rx"].set("146.52")
    made[-1].save()
    spin(app, lambda: not p.working and not windows(), 60)
    p.tv.selection_set("6", "7")
    app.root.update()
    p.buttons["delete"].invoke()
    spin(app, lambda: not p.working, 60)

    def go(key):
        app.root.update()
        assert state(key) == "normal", key
        p.buttons[key].invoke()
        spin(app, lambda: not p.working, 60)
    rx = lambda n: p.channels.get(n, {}).get("rx")
    before = dict(p.channels)
    go("undo")
    assert {6, 7} <= set(p.channels)
    go("redo")
    assert p.channels == before
    p.tv.selection_set("2", "5")                                       # copy, paste: into free channels, never over
    go("copy")
    go("paste")
    assert p.selected() == [6, 7] and (rx(6), rx(7)) == (rx(2), rx(5)) and p.channels[7]["name"] == "Mancos"
    go("down")
    go("down")
    assert p.selected() == [8, 9] and p.channels[9]["name"] == "Mancos" and rx(6) == before[8]["rx"]
    p.buttons["edit"].invoke()                                         # several at once
    m = made[-1]
    assert m.many
    m.v["power"].set("Low")
    m.v["bcl"].set("On")
    if os.environ.get("H9FLASH_SHOTS"):
        import subprocess
        app.root.update()
        subprocess.run(["import", "-window", str(m.w.winfo_id()), os.environ["H9FLASH_SHOTS"] + "/prog-3f-many.png"])
    m.save()
    spin(app, lambda: not p.working and not windows(), 60)
    assert [(p.channels[n]["power"], p.channels[n]["bcl"], p.channels[n]["name"]) for n in (8, 9)] == \
        [("Low", "On", "RPT"), ("Low", "On", "Mancos")]
    p.tv.selection_set("1")
    p.sort(lambda c: float(c["rx"]))
    spin(app, lambda: not p.working, 60)
    f = [float(c["rx"]) for c in p.channels.values()]
    assert f == sorted(f)
    for _ in range(5):
        go("undo")
    assert p.channels == before and p.p2["p2_speed"][1].get() == "Fast"
    assert "17" in p.tv.get_children() and not {"6", "7"} & set(p.tv.get_children())
    shot(app, "prog-3d-edited")
    if os.environ.get("H9FLASH_SHOTS"):
        app.root.geometry("1800x980")
        for _ in range(20):
            app.root.update()
        shot(app, "prog-3e-wide")
    app.root.geometry("1060x920")
    p.show_view("radio")
    p.p2["settings_squelch"][1].set("4")
    p.p2["poweron_msg_msg1"][1].set("  FOUR CORNERS")
    for _ in range(20):
        app.root.update()
    shot(app, "prog-6-radio")
    app.root.geometry("1800x980")
    for _ in range(20):
        app.root.update()
    shot(app, "prog-6b-radio-wide")
    p.lists["radio"].v_find.set("bt gain")
    app.root.update()
    seen = [c.words for *_, cells in p.lists["radio"].groups for c in cells if c.winfo_ismapped()]
    assert seen == ["bluetooth bt mic gain", "bluetooth bt speaker gain"]
    p.lists["radio"].v_find.set("")
    app.help.about("fm.7")
    app.root.update()
    assert app.help.text.get("1.0", "end").count("Presets 1 to 25") == 1
    shot(app, "prog-6c-help")
    app.show_page("program")
    p.show_view("aprs")
    app.root.geometry("1060x920")
    for _ in range(20):
        app.root.update()
    v = lambda name: p.p2[name][1]
    for name, value in (("aprs_on", "On"), ("aprs_call", "N0CALL"), ("aprs_ssid", "7"), ("aprs_icon", "k Truck"),
                        ("aprs_custinfo", "Four Corners")):
        v(name).set(value)
    v("aprs_ssidsymbol").set("\\ Alternate")
    assert v("aprs_icon").get() == "k SUV"                             # the same symbol, as the other table names it
    p.tv.selection_set("1")
    go("copy")
    go("paste")                                                        # editing channels keeps settings not written yet
    assert v("aprs_call").get() == "N0CALL" and v("aprs_icon").get() == "k SUV" and len(p.p2_changes()) == 9
    go("undo")
    assert v("aprs_icon").get() == "k SUV" and len(p.p2_changes()) == 9
    shot(app, "prog-3g-aprs")
    app.root.geometry("1800x980")
    for _ in range(20):
        app.root.update()
    shot(app, "prog-3h-aprs-wide")
    app.help.about("aprs_route1")
    app.root.update()
    assert app.page == "help" and app.help.text.get("@0,0", "@0,0 lineend").startswith("Route 1")
    app.help.show("Radio not found")
    app.root.geometry("1060x920")
    for _ in range(20):
        app.root.update()
    shot(app, "prog-5-help")
    app.help.v_find.set("cable")
    shot(app, "prog-5b-search")
    app.help.show("Channel settings")
    shot(app, "prog-5c-channels")
    app.show_page("program")
    monkeypatch.setattr(G.App, "_pick", lambda self, save, title, init, done, types: done(str(tmp_path / "s.img")))
    go("save")
    assert b"N0CALL\x07\x5c" in (tmp_path / "s.img").read_bytes()
    asked.clear()
    p.buttons["write"].invoke()
    spin(app, lambda: not p.working, 90)
    assert "read back and it matches" in log_text(app), log_text(app)
    assert bytes(radio.mem[0x307D:0x3085]) == b"N0CALL\x07\x5c" and v("aprs_custinfo").get() == "Four Corners"
    assert not p.p2_changes()
    assert radio.rw[0x80000] == 2 and asked == ["Write to the radio"]
    assert state("write") == "disabled" and p.p2["p2_speed"][1].get() == "Fast"
    shot(app, "prog-4-written")

    radio.mem[0x400:0x410] = S.chan(146520000, S.bcd(146520000))      # someone programs the radio by hand
    p.p2["p2_speed"][1].set("Slow")
    p.buttons["write"].invoke()
    spin(app, lambda: "The radio changed" in asked and radio.rw[0x80000] == 0 and not p.working, 90)


def test_without_chirp_the_tab_says_so(app, monkeypatch):
    monkeypatch.setattr(G.h9prog_gui, "chirp_python", lambda: None)
    page = G.h9prog_gui.ProgramPage(app, G.tk.Frame(app.root))
    page.start()
