"""Drive the H9 Flash window against the simulated radio from test_h9flash.py.

Needs a display (run under xvfb-run on a headless machine); skipped otherwise.
Set H9FLASH_SHOTS=/some/dir to save screenshots of each step (needs ImageMagick `import`).
"""
import os
import shutil
import subprocess
import sys
import time

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

tk = pytest.importorskip("tkinter")
if not os.environ.get("DISPLAY") and sys.platform != "win32":
    pytest.skip("no display", allow_module_level=True)

import test_h9flash as T  # noqa: E402  (FakeRadio, make_fw, image; also registers h9flash)
import h9flash_gui as G   # noqa: E402

hf = G.hf


class FakeSg:
    """Stands in for the USB device (SgDevice or WinScsiDevice), talking to a FakeRadio."""
    radio = None

    def __init__(self, path):
        self.inquiry = FakeSg.radio.inquiry

    def execute(self, cdb, data_out=None, data_in_len=0, timeout_ms=0):
        if cdb[:2] == b"\xfb\x04":
            time.sleep(0.001)                 # slow writes a little, like a real radio
        return FakeSg.radio.execute(cdb, data_out, data_in_len, timeout_ms)

    def close(self):
        pass


@pytest.fixture
def app(tmp_path, monkeypatch, loader):
    monkeypatch.setenv("HOME", str(tmp_path))
    monkeypatch.setenv("USERPROFILE", str(tmp_path))
    monkeypatch.setenv("APPDATA", str(tmp_path / "AppData"))
    monkeypatch.setattr(hf, "LOADER_PATH", loader)
    monkeypatch.setattr(hf.Radio.open, "__defaults__", (loader,))
    monkeypatch.setattr(hf, "Device", FakeSg)
    monkeypatch.setattr(hf, "_usb_ids", lambda p: (0x4C4A, 0x4123))
    state = {"path": None}

    def find(explicit=None):
        if state["path"] is None:
            raise hf.H9Error("no TD-H9 in update mode found.")
        return state["path"]
    monkeypatch.setattr(hf, "find_radio", find)
    monkeypatch.setattr(G.App, "_ask", lambda self, *a, **k: True)
    root = new_root()
    root.geometry("820x760+0+0")
    a = G.App(root)
    a._state = state
    yield a
    try:
        root.destroy()
    except tk.TclError:
        pass


loader = T.loader


def new_root():
    """tk.Tk(), retried: on Windows a new Tk right after another was destroyed now and then fails
    with 'invalid command name "tcl_findLibrary"' (a Tk quirk, not the flasher's)."""
    for _ in range(5):
        try:
            return tk.Tk()
        except tk.TclError:
            time.sleep(0.5)
    return tk.Tk()


def spin(app, cond, timeout=120):
    end = time.time() + timeout
    while time.time() < end:
        app.root.update()
        if cond():
            for _ in range(5):
                app.root.update()
                time.sleep(0.02)
            return
        time.sleep(0.02)
    raise AssertionError("timed out")


def shot(app, name):
    d = os.environ.get("H9FLASH_SHOTS")
    if d and shutil.which("import"):
        app.root.update()
        time.sleep(0.2)
        app.root.update()
        subprocess.run(["import", "-window", str(app.root.winfo_id()), os.path.join(d, name + ".png")],
                       check=False)


def log_text(app):
    return app.t_log.get("1.0", "end")


def test_whole_flow_in_the_window(app, tmp_path):
    shot(app, "1-start")
    fake = T.FakeRadio()
    FakeSg.radio = fake

    fw = tmp_path / "TD-H9-V1.0.38.P2.fw"
    fw.write_bytes(T.make_fw(T.image(3)))
    app._run("check TD-H9-V1.0.38.P2.fw", app._task_check_fw, str(fw))
    app.l_file.configure(text=fw.name)
    spin(app, lambda: not app.busy and app.fw is not None)
    assert "checks OK" in app.l_fwstat.cget("text")
    assert str(app.b_update.cget("state")) == "disabled"            # no radio yet

    app._state["path"] = "/dev/sg9"                                   # radio put in update mode
    spin(app, lambda: app.dev_path and not app.busy and app.fields["reports"].cget("text") != "—")
    assert "BR23 / UBOOT1.00" in app.fields["reports"].cget("text")
    assert fake.loader_jumps == 0 and fake.mode == "uboot"            # probe = name only
    assert str(app.b_update.cget("state")) == "normal"
    shot(app, "2-probed")

    app.on_info()
    spin(app, lambda: not app.busy)
    assert app.identity_ok and app.fields["key"].cget("text") == "0xF181"
    assert "1024 KiB" in app.fields["flash"].cget("text")
    assert app.l_radio.cget("text") == "TD-H9 READY"
    assert app.fields["mode"].cget("text") == "loader running (RAM)"
    shot(app, "3-info")

    app.on_update()
    spin(app, lambda: app.busy)
    seen_writing = False
    end = time.time() + 120
    while app.busy and time.time() < end:
        app.root.update()
        seen_writing |= app.writing
        if app.l_stage.cget("text") == "WRITING" and not os.environ.get("_SHOT_WRITING_DONE"):
            shot(app, "4-writing")
            os.environ["_SHOT_WRITING_DONE"] = "1"
        time.sleep(0.01)
    spin(app, lambda: not app.busy)
    assert seen_writing, log_text(app)
    assert bytes(fake.flash[:hf.FW_END]) == T.image(3)
    assert bytes(fake.flash[hf.FW_END:]) == fake.original[hf.FW_END:]
    assert fake.touched_outside() == [] and fake.resets == 1 and fake.loader_jumps == 1
    assert "written and verified" in log_text(app) and "update: done" in log_text(app)
    assert len(os.listdir(tmp_path / "h9-backups")) == 1
    assert app.l_stage.cget("text") == "DONE" and f"~{os.sep}h9-backups{os.sep}" in log_text(app)
    shot(app, "5-done")

    app._state["path"] = None                                         # radio restarts, leaves update mode
    spin(app, lambda: app.dev_path is None)
    assert app.l_radio.cget("text") == "WAITING FOR UPDATE MODE"


def test_wrong_radio_is_refused_in_the_window(app, tmp_path):
    fake = T.FakeRadio(key=0x1234)
    FakeSg.radio = fake
    fw = tmp_path / "x.fw"
    fw.write_bytes(T.make_fw(T.image()))
    app._run("check", app._task_check_fw, str(fw))
    app.l_file.configure(text=fw.name)
    spin(app, lambda: not app.busy and app.fw is not None)
    app._state["path"] = "/dev/sg9"
    spin(app, lambda: app.dev_path and not app.busy and app.fields["reports"].cget("text") != "—")
    app.on_update()
    spin(app, lambda: app.busy)
    spin(app, lambda: not app.busy)
    assert "Nothing was written" in log_text(app)
    assert app.l_radio.cget("text") == "WRONG RADIO"
    assert not fake.erases and not fake.writes
    assert str(app.b_update.cget("state")) == "disabled" and str(app.b_backup.cget("state")) == "disabled"
    shot(app, "6-wrong-radio")


def test_bad_file_is_shown_and_update_stays_off(app, tmp_path):
    FakeSg.radio = T.FakeRadio()
    bad = tmp_path / "bad.fw"
    bad.write_bytes(T.make_fw(T.image(), break_entry="flash.bin"))
    app._run("check", app._task_check_fw, str(bad))
    spin(app, lambda: not app.busy)
    assert app.fw is None and "damaged" in app.l_fwstat.cget("text")
    app._state["path"] = "/dev/sg9"
    spin(app, lambda: app.dev_path and not app.busy)
    assert str(app.b_update.cget("state")) == "disabled"


def test_closing_while_writing_asks_first(app, monkeypatch):
    asked = []
    monkeypatch.setattr(G.App, "_ask", lambda self, *a, **k: asked.append(a[0]) or False)
    app.writing = True
    app._on_close()
    assert asked == ["Writing to the radio"]
    assert app.root.winfo_exists()                                    # still open


def test_permission_problem_is_shown_in_the_radio_card(app, monkeypatch):
    def denied(path):
        raise PermissionError(13, "Permission denied", path)
    monkeypatch.setattr(hf, "Device", denied)
    app._state["path"] = "/dev/sg2"
    spin(app, lambda: app.dev_path and not app.busy and "probe stopped" in log_text(app))
    assert app.l_radio.cget("text") == "NO PERMISSION"
    assert ("RESTART AS ADMINISTRATOR" if sys.platform == "win32" else "unplug and replug") in log_text(app)
    shot(app, "7-no-permission")


def _fw_file(path, n=3, when=None):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(T.make_fw(T.image(n)))
    if when is not None:
        os.utime(path, (when, when))
    return path


def test_find_firmware_looks_in_download_folders_only(tmp_path, monkeypatch):
    monkeypatch.setenv("HOME", str(tmp_path))
    monkeypatch.setenv("USERPROFILE", str(tmp_path))
    monkeypatch.setenv("APPDATA", str(tmp_path / "AppData"))
    now = time.time()
    brave = _fw_file(tmp_path / "snap/brave/612/Downloads/TD-H9-V1.0.38.P2.4.fw", when=now - 60)
    links = True
    try:
        (tmp_path / "snap/brave/current").symlink_to("612")        # same file again via the link
    except OSError:                                               # Windows without symlink rights
        links = False
    dl = _fw_file(tmp_path / "Downloads/old.fw", when=now - 86400)
    _fw_file(tmp_path / "snap/brave/612/.config/BraveSoftware/cache.fw")   # hidden folder: skipped
    _fw_file(tmp_path / "Downloads/a/b/c/too-deep.fw")                   # deeper than looked
    outside = _fw_file(tmp_path / "elsewhere/secret.fw")
    if links:
        (tmp_path / "Downloads/link.fw").symlink_to(outside)             # link out: skipped
    (tmp_path / "Downloads/notes.txt").write_text("x")
    (tmp_path / "Downloads/empty.fw").write_bytes(b"")
    big = tmp_path / "Downloads/big.fw"
    big.write_bytes(b"\0" * (G.FW_MAX_SIZE + 1))
    got = G.find_firmware()
    assert [p for p, _, _ in got] == [str(brave), str(dl)]
    assert G.where(str(brave)) == "Brave downloads" and G.where(str(dl)) == "Downloads"
    assert str(outside) in [p for p, _, _ in G.find_firmware((str(tmp_path / "elsewhere"),))]  # last opened


def test_zenity_window_arguments():
    a = G.zenity_args("/usr/bin/zenity", False, "TD-H9 firmware", "/home/x/Downloads/*.fw")
    assert a[:2] == ["/usr/bin/zenity", "--file-selection"] and "--save" not in a
    assert "--filename=/home/x/Downloads/*.fw" in a and any("*.fw" in x for x in a)
    b = G.zenity_args("/usr/bin/zenity", True, "Save", "/home/x/h9-backups/f.bin")
    assert "--save" in b and not any("*.fw" in x for x in b)


def test_newest_download_is_loaded_and_new_ones_follow(app, tmp_path):
    FakeSg.radio = T.FakeRadio()
    G.SCAN_MS = 300
    first = _fw_file(tmp_path / "snap/brave/612/Downloads/TD-H9-V1.0.38.P2.3.fw", 2, time.time() - 7200)
    spin(app, lambda: app.fw is not None and not app.busy, 30)
    assert app.fw.path == str(first) and app.l_file.cget("text") == first.name
    assert "newest download" in log_text(app) or "new download" in log_text(app)
    shot(app, "8-recent")
    newer = _fw_file(tmp_path / "snap/brave/612/Downloads/TD-H9-V1.0.38.P2.4.fw", 3)
    spin(app, lambda: app.fw is not None and app.fw.path == str(newer) and not app.busy, 30)
    assert "new download: TD-H9-V1.0.38.P2.4.fw (Brave downloads)" in log_text(app)
    assert [p for p, _, _ in app.recent] == [str(newer), str(first)] and len(app._rows) == 2
    app._click_recent(str(first))                                     # pick the older one by hand
    spin(app, lambda: app.fw is not None and app.fw.path == str(first) and not app.busy, 30)
    assert "checks OK" in app.l_fwstat.cget("text")
    shot(app, "9-picked-older")
