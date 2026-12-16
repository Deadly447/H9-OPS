"""The Maps tab, with h9maps' downloads replaced by fakes (no network)."""
import os
import sys
import time

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

tk = pytest.importorskip("tkinter")
if not os.environ.get("DISPLAY") and sys.platform != "win32":
    pytest.skip("no display", allow_module_level=True)

import h9maps as M          # noqa: E402
import test_h9flash_gui as TG  # noqa: E402  (fixture helpers: the app with a simulated radio)

app = TG.app
loader = TG.loader
spin = TG.spin
log_text = TG.log_text


@pytest.fixture
def fake_maps(monkeypatch):
    calls = []

    def estimate(kind, area, maxzoom, stop=None, progress=None, **kw):
        calls.append(("estimate", kind, maxzoom))
        if progress:
            progress("reading the index", 1, 1)
        if kind == "satellite":
            raise M.MapError("no Satellite there: USGS maps cover the United States only")
        return {"tiles": 1000 * maxzoom, "bytes": 3_000_000_000 if kind == "topo" else 5_000_000}

    def make(kind, area, maxzoom, out, progress=None, log=None, stop=None, **kw):
        calls.append(("make", kind, maxzoom, out))
        for i in range(5):
            if stop is not None and stop.is_set():
                raise M.Stopped("stopped")
            progress("downloading", i + 1, 5)
            time.sleep(0.3)
        os.makedirs(os.path.dirname(out), exist_ok=True)
        open(out, "wb").write(b"x" * 1234)
        return {"tiles": 42, "bytes": 1234, "file": out, "file_bytes": 1234}
    monkeypatch.setattr(M, "estimate", estimate)
    monkeypatch.setattr(M, "make", make)
    return calls


def test_maps_tab_estimates_and_makes_files(app, fake_maps, tmp_path):
    m = app.maps
    app.show_page("maps")
    assert str(m.b_make.cget("state")) == "disabled"                  # no area yet
    m.v_place.set("37.87, -109.34")
    m.v_miles.set("15")
    assert m.area is not None and "30 × 30 mi" in m.l_area.cget("text")
    for k in M.KINDS:
        m.v_kind[k].set(k in ("street", "topo", "satellite"))
    m.v_zoom["street"].set("14")
    m.v_folder.set(str(tmp_path / "maps"))
    m.v_name.set("Abajos test")
    m.on_estimate()
    spin(app, lambda: not m.working, 30)
    assert m.l_size["street"].cget("text") == "14,000 tiles · about 5.0 MB"
    assert "3.0 GB" in m.l_size["topo"].cget("text") and m.l_size["satellite"].cget("text") == "failed"
    assert "big" in m.l_total.cget("text")                            # over 2 GB: a hint
    assert "United States only" in log_text(app)
    TG.shot(app, "10-maps-estimate")
    fake_maps.clear()
    m.on_make()
    spin(app, lambda: not m.working, 30)
    made = sorted(os.listdir(tmp_path / "maps"))
    assert made == ["Abajos-test-satellite.mbtiles", "Abajos-test-street.pmtiles", "Abajos-test-topo.mbtiles"]
    assert ("make", "street", 14, str(tmp_path / "maps" / "Abajos-test-street.pmtiles")) in fake_maps
    assert "Copy the files to the phone" in log_text(app) and m.l_stage.cget("text") == "DONE"
    TG.shot(app, "11-maps-made")


def test_stop_stops_making_maps(app, fake_maps, tmp_path):
    m = app.maps
    m.v_place.set("-109.8,37.5,-108.9,38.2")
    for k in M.KINDS:
        m.v_kind[k].set(k == "street")
    m.v_folder.set(str(tmp_path))
    m.on_make()
    spin(app, lambda: m.l_pct.cget("text") not in ("", "100%"), 10)
    m.on_stop()
    spin(app, lambda: not m.working, 10)
    assert m.l_stage.cget("text") == "STOPPED" and "stopped" in log_text(app)
    assert not os.path.exists(tmp_path / "h9-map-street.pmtiles")


def test_presets_and_settings_are_remembered(app, fake_maps):
    m = app.maps
    m.v_place.set("37.87, -109.34")
    m.v_miles.set("40")
    m.v_name.set("abajos")
    m.v_kind["terrain"].set(True)
    m.v_zoom["terrain"].set("11")
    m.on_save_preset()
    m.v_place.set("40, -105")
    m.v_zoom["terrain"].set("12")
    m.load_preset("abajos")
    assert m.v_place.get() == "37.87, -109.34" and m.v_zoom["terrain"].get() == "11"
    assert G.load_config()["map_presets"]["abajos"]["miles"] == "40"
    m.on_delete_preset()
    assert "abajos" not in G.load_config()["map_presets"]


def test_tabs_switch_and_are_remembered(app):
    app.show_page("maps")
    assert app.pages["maps"].winfo_manager() and not app.pages["firmware"].winfo_manager()
    app.show_page("firmware")
    assert app.pages["firmware"].winfo_manager() and G.load_config()["page"] == "firmware"


def test_bad_place_is_explained(app):
    app.maps.v_place.set("somewhere nice")
    assert app.maps.area is None and "couldn't read" in app.maps.l_area.cget("text")
    assert str(app.maps.b_make.cget("state")) == "disabled"


G = TG.G
