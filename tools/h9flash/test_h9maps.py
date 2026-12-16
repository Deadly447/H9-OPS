"""h9maps against a made-up world map and a made-up USGS server (no network)."""
import datetime as dt
import gzip
import json
import os
import sqlite3
import sys
import threading

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import h9maps as M          # noqa: E402
import pmtiles_tile as pt   # noqa: E402


# --- a made-up world PMTiles file, served by byte ranges ------------------------------------------
def make_world(maxzoom=8, sea_every=5):
    """Every tile z0..maxzoom; every `sea_every`-th tile id is 'sea' (one shared content, like the
    real map's ocean), the rest unique. Big enough to need leaf directories."""
    entries, blob, sea_off = [], bytearray(), None
    contents = {}
    n = sum(4 ** z for z in range(maxzoom + 1))
    for tid in range(n):
        if tid % sea_every == 0:
            data = b"SEA" * 10
            if sea_off is None:
                sea_off = len(blob)
                blob += data
            last = entries[-1] if entries else None
            if last and last.offset == sea_off and tid == last.tile_id + last.run_length:
                last.run_length += 1
            else:
                entries.append(pt.Entry(tid, sea_off, len(data), 1))
        else:
            data = f"tile-{tid}-".encode() * (10 + tid % 37)
            entries.append(pt.Entry(tid, len(blob), len(data), 1))
            blob += data
        contents[tid] = data
    root, leaves, _ = pt.optimize_directories(entries, 16384 - 127)
    meta = gzip.compress(json.dumps({"name": "test world", "vector_layers": []}).encode(), mtime=0)
    h = {"root_offset": 127, "root_length": len(root), "metadata_offset": 127 + len(root),
         "metadata_length": len(meta), "leaf_directory_offset": 127 + len(root) + len(meta),
         "leaf_directory_length": len(leaves), "tile_data_offset": 127 + len(root) + len(meta) + len(leaves),
         "tile_data_length": len(blob), "addressed_tiles_count": n, "tile_entries_count": len(entries),
         "tile_contents_count": n, "clustered": True, "internal_compression": pt.Compression.GZIP,
         "tile_compression": pt.Compression.GZIP, "tile_type": pt.TileType.MVT, "min_zoom": 0,
         "max_zoom": maxzoom, "center_zoom": 0}
    data = pt.serialize_header(h) + root + meta + leaves + bytes(blob)
    return data, contents, len(leaves)


class Server:
    """get(url, start, length) like http_get, from in-memory files; counts what was asked."""

    def __init__(self, files):
        self.files = files
        self.ranges = []
        self.lock = threading.Lock()
        self.flip = None                    # (url, offset): corrupt one byte there once

    def __call__(self, url, start=None, length=None, stop=None, **kw):
        if stop is not None and stop.is_set():
            raise M.Stopped("stopped")
        f = self.files.get(url)
        if f is None:
            return None
        if callable(f):
            return f()
        with self.lock:
            self.ranges.append((url, start, length))
        assert start is not None, "a whole world file must never be downloaded"
        out = bytearray(f[start:start + length])
        if self.flip and self.flip[0] == url and start <= self.flip[1] < start + length:
            out[self.flip[1] - start] ^= 0xFF
            self.flip = None
        return bytes(out)


WORLD = "https://build.protomaps.com/20261215.pmtiles"
AREA = M.Area(-112.0, 36.0, -106.0, 40.0)


@pytest.fixture(scope="module")
def world():
    return make_world()


def test_the_made_up_world_needs_leaf_directories(world):
    assert world[2] > 0


def test_extract_takes_exactly_the_area_and_checks_it(world, tmp_path):
    data, contents, _ = world
    srv = Server({WORLD: data})
    out = str(tmp_path / "s.pmtiles")
    est = M.extract(WORLD, AREA, 0, 7, None, get=srv)
    srv.ranges.clear()
    r = M.extract(WORLD, AREA, 0, 7, out, get=srv, log=lambda *a: None)
    want = set(M.tile_ids(AREA, 0, 7))
    assert r["tiles"] == est["tiles"] == len(want) == r["checked"]
    # only a small part of the world was fetched
    assert sum(n for _, _, n in srv.ranges) < len(data) / 4
    # every tile in the new file is the world's tile, and nothing else is there
    f = open(out, "rb").read()
    h = pt.deserialize_header(f[:127])
    got = {}

    def walk(o, n):
        for e in pt.deserialize_directory(f[o:o + n]):
            if e.run_length == 0:
                walk(h["leaf_directory_offset"] + e.offset, e.length)
            else:
                body = f[h["tile_data_offset"] + e.offset:h["tile_data_offset"] + e.offset + e.length]
                for i in range(e.run_length):
                    got[e.tile_id + i] = body
    walk(h["root_offset"], h["root_length"])
    assert set(got) == want and all(got[t] == contents[t] for t in want)
    assert h["tile_contents_count"] < h["addressed_tiles_count"]      # sea stored once
    assert h["min_lon_e7"] == -112 * 10 ** 7 and h["max_lat_e7"] == 40 * 10 ** 7
    assert h["tile_type"] == pt.TileType.MVT and h["clustered"]


def test_maxzoom_is_honoured(world, tmp_path):
    srv = Server({WORLD: world[0]})
    r = M.extract(WORLD, AREA, 0, 5, str(tmp_path / "s.pmtiles"), get=srv, log=lambda *a: None)
    assert r["tiles"] == len(M.tile_ids(AREA, 0, 5))
    h = pt.deserialize_header(open(tmp_path / "s.pmtiles", "rb").read(127))
    assert h["max_zoom"] == 5


def test_a_damaged_file_is_caught(world, tmp_path):
    srv = Server({WORLD: world[0]})
    out = str(tmp_path / "s.pmtiles")
    M.extract(WORLD, AREA, 0, 6, out, get=srv, log=lambda *a: None)
    ids = M.tile_ids(AREA, 0, 6)
    expect = {t: M.zlib.crc32(world[1][t]) for t in ids}
    assert M.verify_pmtiles(out, expect) == len(ids)
    b = bytearray(open(out, "rb").read())
    b[-3] ^= 0xFF                                                   # one byte of the last tile
    open(out, "wb").write(b)
    with pytest.raises(M.MapError, match="doesn't match"):
        M.verify_pmtiles(out, expect)


def test_no_file_is_left_when_the_check_fails(world, tmp_path, monkeypatch):
    def bad(path, expect=None):
        raise M.MapError("tile doesn't match")
    monkeypatch.setattr(M, "verify_pmtiles", bad)
    out = tmp_path / "s.pmtiles"
    with pytest.raises(M.MapError):
        M.extract(WORLD, AREA, 0, 6, str(out), get=Server({WORLD: world[0]}), log=lambda *a: None)
    assert not out.exists() and not (tmp_path / "s.pmtiles.part").exists()


def test_stop_stops(world, tmp_path):
    srv = Server({WORLD: world[0]})
    stop = threading.Event()
    stop.set()
    with pytest.raises(M.Stopped):
        M.extract(WORLD, AREA, 0, 7, str(tmp_path / "s.pmtiles"), get=srv, stop=stop)


def test_street_url_takes_the_newest_build_that_answers(world):
    srv = Server({"https://build.protomaps.com/20261213.pmtiles": world[0]})
    url = M.street_url(srv, today=dt.date(2026, 12, 16))
    assert url.endswith("20261213.pmtiles")
    with pytest.raises(M.MapError, match="recent Protomaps"):
        M.street_url(Server({}), today=dt.date(2026, 12, 16))


# --- areas -----------------------------------------------------------------------------------------
@pytest.mark.parametrize("text,miles,how", [
    ("pmtiles extract https://build.protomaps.com/20261122.pmtiles h9-map.pmtiles --bbox=-109.8,37.5,-108.9,38.2",
     None, "H9 OPS command"),
    ("-109.8,37.5,-108.9,38.2", None, "box"),
    ("37.87, -109.34", 15, "point"),
    ("-109.34, 37.87", 15, "point"),                               # lon, lat: swapped back
    ("https://www.google.com/maps/@37.87,-109.34,13z", 15, "Google"),
    ("https://www.openstreetmap.org/#map=13/37.87/-109.34", 15, "OpenStreetMap link"),
    ("https://www.openstreetmap.org/?mlat=37.87&mlon=-109.34#map=13/37.87/-109.34", 15, "OpenStreetMap"),
])
def test_areas_are_read_from_what_people_paste(text, miles, how):
    a, said = M.parse_area(text, miles)
    assert how in said
    if miles:
        assert abs(a.width_mi - 30) < 0.5 and abs(a.height_mi - 30) < 0.5
        assert abs((a.south + a.north) / 2 - 37.87) < 1e-6
    else:
        assert (a.west, a.south, a.east, a.north) == (-109.8, 37.5, -108.9, 38.2)


@pytest.mark.parametrize("text,miles,msg", [
    ("", 15, "enter a place"), ("hello", 15, "couldn't read"), ("37.87,-109.34", None, "miles each way"),
    ("-108,37,-109,38", None, "west < east"), ("37.87,-109.34", 0, "between"),
])
def test_bad_areas_say_why(text, miles, msg):
    with pytest.raises(M.MapError, match=msg):
        M.parse_area(text, miles)


def test_file_names_are_safe():
    assert M.file_name("Abajos / Blue Mtn", "street") == "Abajos-Blue-Mtn-street.pmtiles"
    assert M.file_name("../../x", "topo") == "x-topo.mbtiles"
    assert M.file_name("", "terrain") == "h9-map-terrain.pmtiles"


# --- USGS picture maps -------------------------------------------------------------------------------
JPEG = b"\xff\xd8\xff" + b"j" * 500


def usgs_server(missing=frozenset()):
    calls = []

    def get(url, start=None, length=None, stop=None, **kw):
        if stop is not None and stop.is_set():
            raise M.Stopped("stopped")
        calls.append(url)
        z, y, x = (int(v) for v in url.rsplit("/", 3)[1:])
        return None if (z, x, y) in missing else JPEG + f"{z}/{x}/{y}".encode()
    get.calls = calls
    return get


SMALL = M.area_around(37.87, -109.34, 1)


MID = M.area_around(37.87, -109.34, 5)


def test_usgs_download_resumes_and_writes_mbtiles(tmp_path):
    out = str(tmp_path / "t.mbtiles")
    srv = usgs_server()
    n = M.tile_count(MID, 10, 15)
    stop = threading.Event()
    seen = []

    def prog(stage, done, total):
        seen.append(done)
        if done >= 100:
            stop.set()
    M.THREADS = 1
    with pytest.raises(M.Stopped):
        M.usgs_download("topo", MID, 10, 15, out, progress=prog, log=lambda *a: None, stop=stop, get=srv)
    first = len(srv.calls)
    log = []
    r = M.usgs_download("topo", MID, 10, 15, out, log=log.append, get=srv)
    M.THREADS = 4
    assert r["tiles"] == n and len(srv.calls) - first < n                 # carried on, didn't restart
    assert any("already saved" in line for line in log)
    db = sqlite3.connect(out)
    meta = dict(db.execute("SELECT * FROM metadata"))
    assert meta["format"] == "jpg" and meta["name"] == "USGS Topo" and meta["maxzoom"] == "15"
    z, x, y = 15, *M.tile_range(MID, 15)[0:3:2]
    row = db.execute("SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?",
                     (z, x, 2 ** z - 1 - y)).fetchone()
    assert row[0].endswith(f"{z}/{x}/{y}".encode())                       # TMS rows, as MBTiles wants


def test_usgs_outside_the_us_is_refused():
    everything = {(z, x, y) for z, x, y in M._jobs(SMALL, 10, 16)}
    with pytest.raises(M.MapError, match="United States only"):
        M.usgs_estimate("satellite", SMALL, 10, 15, get=usgs_server(everything))


def test_usgs_estimate_from_samples():
    e = M.usgs_estimate("topo", SMALL, 10, 15, get=usgs_server())
    assert e["tiles"] == M.tile_count(SMALL, 10, 15) and 500 * e["tiles"] < e["bytes"] < 600 * e["tiles"]
