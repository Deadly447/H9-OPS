#!/usr/bin/env python3
"""h9maps: make offline map files for H9 OPS (the Maps tab of H9 OPS Desktop).

    h9maps --area "37.87,-109.34" --miles 40 --street 15 --terrain 12 --name abajos
    h9maps --area "--bbox=-109.8,37.5,-108.9,38.2" --topo 15 --estimate

Map types (any combination):
  street     roads, trails, tracks, water, places: Protomaps' daily world map, built from
             OpenStreetMap (vector PMTiles), worldwide
  terrain    elevation for hill shading, contours and the elevation readout: Mapterhorn (PMTiles),
             worldwide
  topo       USGS topographic map (picture MBTiles), US only, public domain
  satellite  USGS imagery (picture MBTiles), US only, public domain

Street and terrain are cut out of the big world files with HTTP range requests: only the
directory pages and tiles inside the area are downloaded, then written as a new PMTiles file
and read back to check every tile. Topo and satellite are downloaded square by square (four at
a time) into MBTiles; an interrupted download carries on where it stopped.

Copy the files to the phone and choose them in H9 OPS: Map file... (street), Terrain (terrain,
topo or satellite).
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import math
import os
import re
import sqlite3
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request
import zlib
from concurrent.futures import ThreadPoolExecutor

sys.path.insert(0, os.path.dirname(os.path.realpath(__file__)))
import pmtiles_tile as pt  # noqa: E402  (vendored from Protomaps' pmtiles package, BSD-3)

AGENT = "H9-OPS-Desktop/0.5 (offline maps for H9 OPS; github.com/Deadly447/H9-OPS)"
STREET_URL = "https://build.protomaps.com/{date}.pmtiles"
TERRAIN_URL = "https://download.mapterhorn.com/planet.pmtiles"
USGS_URL = {
    "topo": "https://basemap.nationalmap.gov/arcgis/rest/services/USGSTopo/MapServer/tile/{z}/{y}/{x}",
    "satellite": "https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/{z}/{y}/{x}",
}
USGS_NAME = {"topo": ("USGS Topo", "USGS topographic map (The National Map)"),
             "satellite": ("USGS Imagery", "USGS orthoimagery (The National Map)")}
THREADS = 4                 # be polite to the map servers

KINDS = ("street", "terrain", "topo", "satellite")
LABEL = {"street": "Street map", "terrain": "Terrain", "topo": "USGS topo", "satellite": "Satellite"}
ZOOMS = {"street": (13, 14, 15), "terrain": (10, 11, 12), "topo": (13, 14, 15, 16), "satellite": (13, 14, 15, 16)}
DEFAULT_ZOOM = {"street": 15, "terrain": 12, "topo": 15, "satellite": 15}
MIN_ZOOM = {"street": 0, "terrain": 0, "topo": 10, "satellite": 10}
EXT = {"street": "pmtiles", "terrain": "pmtiles", "topo": "mbtiles", "satellite": "mbtiles"}

MI_PER_DEG_LAT = 69.0


class MapError(Exception):
    """Something h9maps can't go on with; the message says why."""


class Stopped(MapError):
    pass


# --- the area ----------------------------------------------------------------------------------
class Area:
    def __init__(self, west: float, south: float, east: float, north: float):
        if not (-180 <= west < east <= 180 and -85 <= south < north <= 85):
            raise MapError("the box must be west < east and south < north, inside -180..180, -85..85")
        self.west, self.south, self.east, self.north = west, south, east, north

    @property
    def width_mi(self) -> float:
        mid = math.radians((self.south + self.north) / 2)
        return (self.east - self.west) * MI_PER_DEG_LAT * math.cos(mid)

    @property
    def height_mi(self) -> float:
        return (self.north - self.south) * MI_PER_DEG_LAT

    @property
    def bbox(self) -> str:
        return f"{self.west:.4f},{self.south:.4f},{self.east:.4f},{self.north:.4f}"

    def describe(self) -> str:
        return f"{self.bbox} (west,south,east,north) · {self.width_mi:.0f} × {self.height_mi:.0f} mi"

    def __eq__(self, o):
        return isinstance(o, Area) and self.bbox == o.bbox


def area_around(lat: float, lon: float, miles: float) -> Area:
    """A box `miles` each way from a point (the app's 15/40/100-mile boxes)."""
    if not (-85 <= lat <= 85 and -180 <= lon <= 180):
        raise MapError(f"{lat}, {lon} isn't a place on the map")
    if not 0.5 <= miles <= 500:
        raise MapError("pick between 0.5 and 500 miles each way")
    dlat = miles / MI_PER_DEG_LAT
    dlon = miles / (MI_PER_DEG_LAT * max(0.05, math.cos(math.radians(lat))))
    return Area(max(-180.0, lon - dlon), max(-85.0, lat - dlat), min(180.0, lon + dlon), min(85.0, lat + dlat))


_NUM = r"[-+]?\d+(?:\.\d+)?"


def parse_area(text: str, miles: float | None = None) -> tuple[Area, str]:
    """Anything a person is likely to paste: a box (west,south,east,north, as bboxfinder and the
    app's pmtiles command give it), a point (lat, lon) with `miles`, or a map link. Returns the
    area and a few words on how the text was read."""
    t = (text or "").strip()
    if not t:
        raise MapError("enter a place: a box, coordinates or a map link")
    m = re.search(r"--bbox[= ]\s*(" + _NUM + r")\s*,\s*(" + _NUM + r")\s*,\s*(" + _NUM + r")\s*,\s*(" + _NUM + r")", t)
    if m:
        return Area(*map(float, m.groups())), "box from the H9 OPS command"
    point = None
    m = re.search(r"@(" + _NUM + r"),(" + _NUM + r")", t)                       # Google Maps .../@lat,lon,12z
    if m:
        point = (float(m[1]), float(m[2])), "Google Maps link"
    if not point:
        m = re.search(r"#map=\d+(?:\.\d+)?/(" + _NUM + r")/(" + _NUM + r")", t)   # openstreetmap.org/#map=z/lat/lon
        if m:
            point = (float(m[1]), float(m[2])), "OpenStreetMap link"
    if not point:
        m = re.search(r"mlat=(" + _NUM + r").*?mlon=(" + _NUM + r")", t)
        if m:
            point = (float(m[1]), float(m[2])), "OpenStreetMap marker link"
    if not point:
        nums = [float(v) for v in re.findall(_NUM, t)]
        if len(nums) == 4:
            return Area(*nums), "box (west, south, east, north)"
        if len(nums) == 2:
            a, b = nums
            if abs(a) > 90 >= abs(b):                                          # lon, lat
                a, b = b, a
            point = (a, b), "point (latitude, longitude)"
        else:
            raise MapError("couldn't read that: give a box (west,south,east,north), coordinates "
                           "(latitude, longitude) or a map link")
    (lat, lon), how = point
    if miles is None:
        raise MapError("that's a point: pick how many miles each way")
    return area_around(lat, lon, miles), f"{how}, {miles:g} mi each way"


# --- tiles in an area ------------------------------------------------------------------------
def tile_range(area: Area, z: int) -> tuple[int, int, int, int]:
    n = 2 ** z

    def tx(lon):
        return min(n - 1, max(0, int((lon + 180) / 360 * n)))

    def ty(lat):
        r = math.radians(lat)
        return min(n - 1, max(0, int((1 - math.log(math.tan(r) + 1 / math.cos(r)) / math.pi) / 2 * n)))

    return tx(area.west), tx(area.east), ty(area.north), ty(area.south)


def tile_count(area: Area, minzoom: int, maxzoom: int) -> int:
    total = 0
    for z in range(minzoom, maxzoom + 1):
        x0, x1, y0, y1 = tile_range(area, z)
        total += (x1 - x0 + 1) * (y1 - y0 + 1)
    return total


def tile_ids(area: Area, minzoom: int, maxzoom: int) -> list[int]:
    ids = []
    for z in range(minzoom, maxzoom + 1):
        x0, x1, y0, y1 = tile_range(area, z)
        ids += [pt.zxy_to_tileid(z, x, y) for x in range(x0, x1 + 1) for y in range(y0, y1 + 1)]
    ids.sort()
    return ids


# --- HTTP ------------------------------------------------------------------------------------
def http_get(url: str, start: int | None = None, length: int | None = None, stop=None,
             tries: int = 4, timeout: int = 60) -> bytes | None:
    """GET (a byte range of) url. None for 404 (no map there). Retries timeouts and dropped
    connections; refuses a server that ignores the range (it would send the whole world)."""
    headers = {"User-Agent": AGENT}
    if start is not None:
        headers["Range"] = f"bytes={start}-{start + length - 1}"
    err = None
    for attempt in range(tries):
        if stop is not None and stop.is_set():
            raise Stopped("stopped")
        try:
            req = urllib.request.Request(url, headers=headers)
            with urllib.request.urlopen(req, timeout=timeout) as r:
                if start is not None and r.status != 206:
                    raise MapError(f"{url} doesn't send parts of the file (HTTP {r.status})")
                data = r.read()
                if start is not None and len(data) != length:
                    raise OSError(f"short read: {len(data)} of {length} bytes")
                return data
        except urllib.error.HTTPError as e:
            if e.code == 404:
                return None
            if e.code == 416:
                raise MapError(f"{url}: asked for bytes past the end of the file")
            err = e
        except MapError:
            raise
        except Exception as e:                       # timeouts, resets, short reads
            err = e
        time.sleep(2 * (attempt + 1))
    raise MapError(f"couldn't download {url} ({err}). Check the internet connection and try again.")


def merge_ranges(ranges, gap: int = 256 * 1024, cap: int = 4 * 1024 * 1024):
    """(offset, length) pieces -> fewer, bigger requests: neighbours closer than `gap` bytes share
    one request, up to `cap` bytes. Returns [(start, length, [pieces])], pieces sorted."""
    out = []
    for off, n in sorted(set(ranges)):
        if out:
            s, l, parts = out[-1]
            if off - (s + l) <= gap and off + n - s <= cap:
                out[-1] = (s, max(l, off + n - s), parts + [(off, n)])
                continue
        out.append((off, n, [(off, n)]))
    return out


# --- cutting an area out of a remote PMTiles file ----------------------------------------------
class RemotePMTiles:
    def __init__(self, url: str, get=http_get, stop=None):
        self.url, self._get, self.stop = url, get, stop
        head = self.get(0, 16384)
        if head is None:
            raise MapError(f"{url} isn't there")
        try:
            self.header = pt.deserialize_header(head[:127])
        except Exception:
            raise MapError(f"{url} isn't a PMTiles map file")
        h = self.header
        if h["internal_compression"] not in (pt.Compression.GZIP, pt.Compression.NONE):
            raise MapError(f"{url}: directory compression {h['internal_compression']} isn't supported")
        ro, rl = h["root_offset"], h["root_length"]
        root = head[ro:ro + rl] if ro + rl <= len(head) else self.get(ro, rl)
        self.root = self._dir(root)
        meta = self.get(h["metadata_offset"], h["metadata_length"]) if h["metadata_length"] else b"{}"
        if h["internal_compression"] == pt.Compression.GZIP and h["metadata_length"]:
            import gzip
            meta = gzip.decompress(meta)
        self.metadata = json.loads(meta or b"{}")

    def get(self, start, length):
        return self._get(self.url, start, length, stop=self.stop)

    def _dir(self, raw):
        if self.header["internal_compression"] == pt.Compression.NONE:
            import gzip
            raw = gzip.compress(raw)                   # deserialize_directory expects gzip
        return pt.deserialize_directory(raw)

    def lookup(self, ids: list[int], progress=None) -> dict[int, tuple[int, int]]:
        """tile id -> (offset in the tile data, length) for every id the file has."""
        found: dict[int, tuple[int, int]] = {}
        todo = [(self.root, ids)]
        depth = 0
        while todo:
            depth += 1
            if depth > 4:
                raise MapError("the map file's directories are nested too deep")
            leaves: dict[tuple[int, int], list[int]] = {}
            for entries, want in todo:
                for tid in want:
                    e = pt.find_tile(entries, tid)
                    if e is None:
                        continue
                    if e.run_length == 0:
                        leaves.setdefault((e.offset, e.length), []).append(tid)
                    else:
                        found[tid] = (e.offset, e.length)
            todo = []
            if not leaves:
                break
            base = self.header["leaf_directory_offset"]
            batches = merge_ranges(list(leaves))
            for i, (start, n, parts) in enumerate(batches):
                blob = self.get(base + start, n)
                for off, ln in parts:
                    todo.append((self._dir(blob[off - start:off - start + ln]), leaves[(off, ln)]))
                if progress:
                    progress("reading the index", i + 1, len(batches))
        return found


def extract(url: str, area: Area, minzoom: int, maxzoom: int, out_path: str | None,
            progress=None, log=print, stop=None, get=http_get) -> dict:
    """Cut `area` (zooms minzoom..maxzoom) out of the PMTiles file at url. With out_path None,
    only measure: how many tiles and bytes it would be (nothing but the index is downloaded)."""
    progress = progress or (lambda *a: None)
    src = RemotePMTiles(url, get=get, stop=stop)
    h = src.header
    minzoom = max(minzoom, h["min_zoom"])
    maxzoom = min(maxzoom, h["max_zoom"])
    if minzoom > maxzoom:
        raise MapError(f"{url} has zooms {h['min_zoom']}-{h['max_zoom']} only")
    ids = tile_ids(area, minzoom, maxzoom)
    found = src.lookup(ids, progress)
    unique = sorted(set(found.values()))
    size = sum(n for _, n in unique)
    info = {"tiles": len(found), "bytes": size, "minzoom": minzoom, "maxzoom": maxzoom,
            "tile_type": h["tile_type"].name}
    if out_path is None:
        return info
    if not found:
        raise MapError("the map has no tiles in that area")

    # 1. the tile contents, in big range requests, into a scratch file
    base = h["tile_data_offset"]
    batches = merge_ranges(unique)
    where: dict[tuple[int, int], tuple[int, int]] = {}      # source (off, len) -> scratch position, crc
    scratch = tempfile.TemporaryFile()
    got = 0

    def fetch(b):
        start, n, _ = b
        return src.get(base + start, n)
    with ThreadPoolExecutor(THREADS) as pool:
        for (start, n, parts), blob in zip(batches, pool.map(fetch, batches)):
            for off, ln in parts:
                piece = blob[off - start:off - start + ln]
                where[(off, ln)] = (scratch.tell(), zlib.crc32(piece))
                scratch.write(piece)
                got += ln
            progress("downloading", got, size)

    # 2. a new PMTiles file: tile data in tile order, duplicates stored once (like the source)
    tmp = out_path + ".part"
    tiles = tempfile.TemporaryFile()
    entries: list[pt.Entry] = []
    new_off: dict[tuple[int, int], int] = {}
    expect: dict[int, int] = {}
    for tid in sorted(found):
        src_key = found[tid]
        pos, crc = where[src_key]
        expect[tid] = crc
        if src_key not in new_off:
            new_off[src_key] = tiles.tell()
            scratch.seek(pos)
            tiles.write(scratch.read(src_key[1]))
        off = new_off[src_key]
        last = entries[-1] if entries else None
        if last and last.offset == off and tid == last.tile_id + last.run_length:
            last.run_length += 1
        else:
            entries.append(pt.Entry(tid, off, src_key[1], 1))
    scratch.close()
    root, leaves, _ = pt.optimize_directories(entries, 16384 - 127)
    import gzip
    meta = dict(src.metadata)
    meta["h9ops"] = {"source": url, "bbox": area.bbox, "made": dt.datetime.now().isoformat(timespec="seconds")}
    meta_bytes = gzip.compress(json.dumps(meta).encode(), mtime=0)
    nh = dict(h)
    nh.update({
        "addressed_tiles_count": len(found), "tile_entries_count": len(entries),
        "tile_contents_count": len(new_off), "clustered": True,
        "internal_compression": pt.Compression.GZIP,
        "min_zoom": pt.tileid_to_zxy(entries[0].tile_id)[0],
        "max_zoom": max(pt.tileid_to_zxy(e.tile_id + e.run_length - 1)[0] for e in entries[-50:]),
        "min_lon_e7": int(area.west * 1e7), "min_lat_e7": int(area.south * 1e7),
        "max_lon_e7": int(area.east * 1e7), "max_lat_e7": int(area.north * 1e7),
        "center_lon_e7": int((area.west + area.east) / 2 * 1e7),
        "center_lat_e7": int((area.south + area.north) / 2 * 1e7),
        "center_zoom": max(minzoom, min(maxzoom, 10)),
        "root_offset": 127, "root_length": len(root),
    })
    nh["metadata_offset"] = 127 + len(root)
    nh["metadata_length"] = len(meta_bytes)
    nh["leaf_directory_offset"] = nh["metadata_offset"] + len(meta_bytes)
    nh["leaf_directory_length"] = len(leaves)
    nh["tile_data_offset"] = nh["leaf_directory_offset"] + len(leaves)
    nh["tile_data_length"] = tiles.tell()
    with open(tmp, "wb") as f:
        f.write(pt.serialize_header(nh))
        f.write(root)
        f.write(meta_bytes)
        f.write(leaves)
        tiles.seek(0)
        while True:
            chunk = tiles.read(1 << 20)
            if not chunk:
                break
            f.write(chunk)
    tiles.close()

    # 3. read the new file back: every tile there and exactly as downloaded
    progress("checking", 0, 1)
    try:
        checked = verify_pmtiles(tmp, expect)
    except BaseException:
        os.remove(tmp)
        raise
    os.replace(tmp, out_path)
    progress("checking", 1, 1)
    info.update({"file": out_path, "file_bytes": os.path.getsize(out_path), "checked": checked})
    return info


def verify_pmtiles(path: str, expect: dict[int, int] | None = None) -> int:
    """Walk the whole file: header, directories, every tile. With `expect` (tile id -> crc32),
    every tile must be there with exactly that content. Returns the number of tiles."""
    with open(path, "rb") as f:
        data = f.read()

    def get(o, n):
        return data[o:o + n]
    h = pt.deserialize_header(get(0, 127))
    seen = 0

    def walk(off, n, depth):
        nonlocal seen
        if depth > 4:
            raise MapError(f"{path}: directories nested too deep")
        for e in pt.deserialize_directory(get(off, n)):
            if e.run_length == 0:
                walk(h["leaf_directory_offset"] + e.offset, e.length, depth + 1)
                continue
            body = get(h["tile_data_offset"] + e.offset, e.length)
            if len(body) != e.length:
                raise MapError(f"{path}: a tile runs past the end of the file")
            crc = zlib.crc32(body)
            for i in range(e.run_length):
                tid = e.tile_id + i
                if expect is not None and expect.get(tid) != crc:
                    raise MapError(f"{path}: tile {pt.tileid_to_zxy(tid)} doesn't match what was downloaded")
                seen += 1
    walk(h["root_offset"], h["root_length"], 0)
    if expect is not None and seen != len(expect):
        raise MapError(f"{path}: {seen} tiles written, {len(expect)} expected")
    return seen


def street_url(get=http_get, today: dt.date | None = None, stop=None) -> str:
    """Protomaps builds a new world map every day and keeps the last week or so: the newest that
    answers (yesterday first: today's may still be building)."""
    today = today or dt.date.today()
    for back in range(1, 10):
        url = STREET_URL.format(date=(today - dt.timedelta(days=back)).strftime("%Y%m%d"))
        try:
            head = get(url, 0, 127, stop=stop)
        except Stopped:
            raise
        except MapError:
            continue
        if head and head[:7] == b"PMTiles":
            return url
    raise MapError("couldn't find a recent Protomaps world map at build.protomaps.com")


# --- USGS picture maps (MBTiles) ----------------------------------------------------------------
def _usgs_fetch(kind, z, x, y, stop=None, get=http_get):
    return get(USGS_URL[kind].format(z=z, x=x, y=y), stop=stop)


def _jobs(area, minzoom, maxzoom):
    for z in range(minzoom, maxzoom + 1):
        x0, x1, y0, y1 = tile_range(area, z)
        for x in range(x0, x1 + 1):
            for y in range(y0, y1 + 1):
                yield z, x, y


def usgs_estimate(kind: str, area: Area, minzoom: int, maxzoom: int, stop=None, get=http_get,
                  samples: int = 9) -> dict:
    """Tile count, and size from a few sample tiles spread over the area at the top zoom."""
    count = tile_count(area, minzoom, maxzoom)
    x0, x1, y0, y1 = tile_range(area, maxzoom)
    k = max(1, int(math.sqrt(samples)))
    sizes = []
    for i in range(k):
        for j in range(k):
            x = x0 + (x1 - x0) * (2 * i + 1) // (2 * k)
            y = y0 + (y1 - y0) * (2 * j + 1) // (2 * k)
            d = _usgs_fetch(kind, maxzoom, x, y, stop, get)
            if d:
                sizes.append(len(d))
    if not sizes:
        raise MapError(f"no {LABEL[kind]} there: USGS maps cover the United States only")
    return {"tiles": count, "bytes": int(count * sum(sizes) / len(sizes)), "minzoom": minzoom, "maxzoom": maxzoom}


def _kind_of(b: bytes):
    if b[:3] == b"\xff\xd8\xff":
        return "jpg"
    if b[:4] == b"\x89PNG":
        return "png"
    return None


def usgs_download(kind: str, area: Area, minzoom: int, maxzoom: int, out_path: str, progress=None,
                  log=print, stop=None, get=http_get) -> dict:
    progress = progress or (lambda *a: None)
    jobs = list(_jobs(area, minzoom, maxzoom))
    db = sqlite3.connect(out_path, check_same_thread=False)
    try:
        db.execute("CREATE TABLE IF NOT EXISTS metadata (name TEXT, value TEXT)")
        db.execute("CREATE TABLE IF NOT EXISTS tiles (zoom_level INTEGER, tile_column INTEGER, "
                   "tile_row INTEGER, tile_data BLOB)")
        db.execute("CREATE UNIQUE INDEX IF NOT EXISTS tile_index ON tiles (zoom_level, tile_column, tile_row)")
        have = set(db.execute("SELECT zoom_level, tile_column, tile_row FROM tiles"))
        todo = [(z, x, y) for (z, x, y) in jobs if (z, x, (2 ** z - 1) - y) not in have]
        if len(todo) < len(jobs):
            log(f"  {len(jobs) - len(todo)} of {len(jobs)} squares already saved: carrying on")
        fmt = db.execute("SELECT value FROM metadata WHERE name='format'").fetchone()
        fmt = fmt[0] if fmt else None
        done = len(jobs) - len(todo)
        try:
            with ThreadPoolExecutor(THREADS) as pool:
                for (z, x, y), data in zip(todo, pool.map(lambda j: _usgs_fetch(kind, *j, stop=stop, get=get), todo)):
                    if stop is not None and stop.is_set():
                        raise Stopped("stopped")
                    done += 1
                    if data:
                        fmt = fmt or _kind_of(data)
                        db.execute("INSERT OR REPLACE INTO tiles VALUES (?, ?, ?, ?)", (z, x, (2 ** z - 1) - y, data))
                    if done % 100 == 0 or done == len(jobs):
                        db.commit()
                        progress("downloading", done, len(jobs))
        except BaseException:
            db.commit()                     # keep what was saved: the next run carries on from there
            raise
        name, desc = USGS_NAME[kind]
        meta = {"name": name, "type": "baselayer", "version": "1", "format": fmt or "jpg",
                "description": desc, "attribution": "USGS The National Map",
                "bounds": f"{area.west},{area.south},{area.east},{area.north}",
                "minzoom": str(minzoom), "maxzoom": str(maxzoom)}
        db.execute("DELETE FROM metadata")
        db.executemany("INSERT INTO metadata VALUES (?, ?)", meta.items())
        db.commit()
        progress("checking", 0, 1)
        ok = db.execute("PRAGMA integrity_check").fetchone()[0]
        if ok != "ok":
            raise MapError(f"{out_path}: the file is damaged ({ok}); delete it and make it again")
        n, total = db.execute("SELECT COUNT(*), SUM(LENGTH(tile_data)) FROM tiles").fetchone()
        progress("checking", 1, 1)
    finally:
        db.close()
    if not n:
        raise MapError(f"no {LABEL[kind]} there: USGS maps cover the United States only")
    return {"tiles": n, "bytes": total or 0, "file": out_path, "file_bytes": os.path.getsize(out_path),
            "minzoom": minzoom, "maxzoom": maxzoom}


# --- one call for any kind ------------------------------------------------------------------------
def estimate(kind: str, area: Area, maxzoom: int, stop=None, get=http_get, progress=None) -> dict:
    if kind in ("street", "terrain"):
        url = street_url(get, stop=stop) if kind == "street" else TERRAIN_URL
        return extract(url, area, MIN_ZOOM[kind], maxzoom, None, progress=progress, stop=stop, get=get)
    return usgs_estimate(kind, area, MIN_ZOOM[kind], maxzoom, stop=stop, get=get)


def make(kind: str, area: Area, maxzoom: int, out_path: str, progress=None, log=print, stop=None,
         get=http_get) -> dict:
    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    if kind in ("street", "terrain"):
        url = street_url(get, stop=stop) if kind == "street" else TERRAIN_URL
        log(f"  from {url}")
        return extract(url, area, MIN_ZOOM[kind], maxzoom, out_path, progress=progress, log=log, stop=stop, get=get)
    return usgs_download(kind, area, MIN_ZOOM[kind], maxzoom, out_path, progress=progress, log=log,
                         stop=stop, get=get)


def file_name(name: str, kind: str) -> str:
    safe = re.sub(r"[^A-Za-z0-9._-]+", "-", name.strip()).strip("-.") or "h9-map"
    return f"{safe}-{kind}.{EXT[kind]}"


def human(n: float) -> str:
    for unit in ("bytes", "KB", "MB", "GB"):
        if n < 1000 or unit == "GB":
            return f"{n:.0f} {unit}" if unit in ("bytes", "KB") else f"{n:.1f} {unit}"
        n /= 1000
    return f"{n:.1f} GB"


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(prog="h9maps", description="Make offline map files for H9 OPS.")
    ap.add_argument("--area", required=True, help="a box west,south,east,north; or lat,lon with --miles; or a map link")
    ap.add_argument("--miles", type=float, help="miles each way around a point")
    for k in KINDS:
        ap.add_argument(f"--{k}", type=int, metavar="ZOOM", help=f"make the {LABEL[k].lower()}, up to this zoom "
                        f"({'/'.join(map(str, ZOOMS[k]))})")
    ap.add_argument("--name", default="h9-map", help="file name start (default h9-map)")
    ap.add_argument("--out", default=os.path.join(os.path.expanduser("~"), "h9-maps"), help="folder (default ~/h9-maps)")
    ap.add_argument("--estimate", action="store_true", help="only show the sizes")
    a = ap.parse_args(argv)
    try:
        area, how = parse_area(a.area, a.miles)
        print(f"area: {area.describe()} ({how})")
        kinds = [(k, getattr(a, k)) for k in KINDS if getattr(a, k)]
        if not kinds:
            raise MapError("pick at least one of --street, --terrain, --topo, --satellite (with a zoom)")
        for k, z in kinds:
            if z not in ZOOMS[k]:
                raise MapError(f"--{k} zoom must be one of {ZOOMS[k]}")
            if a.estimate:
                e = estimate(k, area, z)
                print(f"{LABEL[k]:<11} zoom {z}: {e['tiles']} tiles, about {human(e['bytes'])}")
            else:
                out = os.path.join(a.out, file_name(a.name, k))
                print(f"{LABEL[k]} -> {out}")
                r = make(k, area, z, out, progress=lambda s, d, t: print(f"\r  {s} {d * 100 // max(t, 1)}%   ",
                                                                      end="", flush=True))
                print(f"\r  done: {r['tiles']} tiles, {human(r['file_bytes'])}          ")
    except MapError as e:
        print(f"h9maps: {e}", file=sys.stderr)
        return 2
    except KeyboardInterrupt:
        print("\nstopped (topo/satellite carry on where they stopped next time)", file=sys.stderr)
        return 130
    return 0


if __name__ == "__main__":
    sys.exit(main())
