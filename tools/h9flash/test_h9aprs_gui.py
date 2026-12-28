"""The APRS CHIP tab, updating a simulated APRS chip on a pseudo-terminal."""
import os
import sys

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

tk = pytest.importorskip("tkinter")
if not os.environ.get("DISPLAY") and sys.platform != "win32":
    pytest.skip("no display", allow_module_level=True)

import h9aprs as A          # noqa: E402
import h9aprs_gui as AG     # noqa: E402
import test_h9aprs as TA    # noqa: E402
import test_h9flash_gui as TG  # noqa: E402

app = TG.app
loader = TG.loader
spin = TG.spin
log_text = TG.log_text
G = TG.G
linux_only = pytest.mark.skipif(sys.platform == "win32", reason="the APRS tab updates on Linux")


@pytest.fixture
def aprs_bin(tmp_path):
    d = tmp_path / "Downloads"
    d.mkdir(exist_ok=True)
    (d / "APRS-1.0.14.bin").write_bytes(TA.make_bin(seed=2))
    os.utime(d / "APRS-1.0.14.bin", (1_700_000_000, 1_700_000_000))
    p = d / "APRS-1.0.15.bin"
    p.write_bytes(TA.make_bin())
    return str(p)


def plug(app, monkeypatch, **chip_kw):
    monkeypatch.setattr(A, "SETTLE", 0.3)
    monkeypatch.setattr(AG, "SENDING", True)                # off in releases; these test the sending path
    chip, path, slave = TA.radio(**chip_kw)
    monkeypatch.setattr(A, "find_ports", lambda: [(path, f"{path}  (USB 4c4a:4155, TD-H9)")])
    app.aprs.scan_ports()
    return chip, path, slave


def test_tab_sits_between_firmware_and_maps_and_loads_the_newest_bin(aprs_bin, app):
    names = [b.cget("text") for b in app.tab_buttons.values()]
    assert names == ["FIRMWARE", "PROGRAM", "APRS CHIP", "MAPS", "HELP"]
    app.show_page("aprs")
    assert app.pages["aprs"].winfo_manager() and G.load_config()["page"] == "aprs"
    p = app.aprs
    assert p.fw is not None and p.fw.path == aprs_bin and p.l_file.cget("text") == "APRS-1.0.15.bin"
    assert "checks OK" in p.l_stat.cget("text") and p.fw.sha256 in p.l_stat.cget("text")
    assert str(p.b_update.cget("state")) == "disabled"


def test_a_fw_file_is_refused_with_a_reason(app, tmp_path):
    f = tmp_path / "TD-H9-V1.0.38.P2.4.fw"
    f.write_bytes(TA.make_bin())
    app.aprs.load(str(f))
    assert app.aprs.fw is None and "main-firmware" in app.aprs.l_stat.cget("text")


@linux_only
def test_update_needs_a_port_and_the_ptt7_tick_then_updates(aprs_bin, app, monkeypatch):
    p = app.aprs
    app.show_page("aprs")
    assert str(p.b_update.cget("state")) == "disabled"             # no port yet
    chip, path, slave = plug(app, monkeypatch)
    assert p.v_port.get() == path and "TD-H9" in p.v_show.get()
    assert str(p.b_update.cget("state")) == "disabled"             # not ticked
    p.v_ready.set(True)
    assert str(p.b_update.cget("state")) == "normal"
    p.on_update()
    assert app.busy and str(app.b_probe.cget("state")) == "disabled"   # the firmware tab waits
    spin(app, lambda: not p.working, 30)
    os.close(slave)
    chip.join(2)
    assert not chip.errors and chip.exited and bytes(chip.image) == p.fw.data
    assert p.l_stage.cget("text") == "DONE" and p.l_pct.cget("text") == "100%"
    assert "took the finish" in log_text(app) and "APRS chip updated" in log_text(app)
    assert not app.busy and not p.v_ready.get()                    # next time: PTT + 7 again
    assert str(p.b_update.cget("state")) == "disabled"


@linux_only
def test_radio_not_in_update_mode_is_explained(aprs_bin, app, monkeypatch):
    p = app.aprs
    chip, path, slave = plug(app, monkeypatch, ignore=True)
    monkeypatch.setattr(A, "REPLY_TIMEOUT", 0.3)
    p.v_ready.set(True)
    p.on_update()
    spin(app, lambda: not p.working, 30)
    os.close(slave)
    assert p.l_stage.cget("text") == "FAILED" and "Nothing was written" in log_text(app)
    assert not app.busy


@linux_only
def test_unplugging_clears_the_tick(aprs_bin, app, monkeypatch):
    p = app.aprs
    chip, path, slave = plug(app, monkeypatch)
    p.v_ready.set(True)
    monkeypatch.setattr(A, "find_ports", lambda: [])
    p.scan_ports()
    os.close(slave)
    assert p.v_port.get() == "" and not p.v_ready.get() and "no serial port" in p.v_show.get()


@linux_only
def test_sending_is_off_and_the_tab_says_where_to_update(aprs_bin, app, monkeypatch):
    """Linux updates left the radio at APRS Info: Querying...; the tab checks, Windows updates."""
    p = app.aprs
    monkeypatch.setattr(A, "find_ports", lambda: [("/dev/ttyACM0", "/dev/ttyACM0  (USB 4c4a:4155, TD-H9)")])
    p.scan_ports()
    p.v_ready.set(True)
    assert not AG.SENDING and p.fw is not None and "checks OK" in p.l_stat.cget("text")
    assert str(p.b_update.cget("state")) == "disabled"
    p.on_update()
    assert not p.working
    texts = [w.cget("text") for w in p.c_ready.master.winfo_children() if isinstance(w, tk.Label)]
    assert any("H9-APRS-Updater" in t and "Querying" in t for t in texts)


@pytest.mark.skipif(sys.platform != "win32", reason="Windows page")
def test_windows_tab_sends(aprs_bin, app, monkeypatch):
    p = app.aprs
    monkeypatch.setattr(A, "find_ports", lambda: [("COM5", "COM5  (TD-H9)")])
    p.scan_ports()
    assert p.supported and p.v_port.get() == "COM5" and "TD-H9" in p.v_show.get()
    assert str(p.b_update.cget("state")) == "disabled"
    p.v_ready.set(True)
    assert str(p.b_update.cget("state")) == "normal"
