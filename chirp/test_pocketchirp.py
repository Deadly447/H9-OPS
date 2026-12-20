"""Tests for the PocketCHIRP driver (tdh9_p2_pocketchirp.py, generated from tdh8.py).

    CHIRP_SRC=~/chirp-src python3 -m pytest -q test_pocketchirp.py
"""
import os
import subprocess
import sys

import pytest

import test_tdh8_h9 as t   # CHIRP on the path, the fake radios, tdh8.py loaded as t.new
from chirp import directory, errors, memmap

HERE = os.path.dirname(os.path.abspath(__file__))
pc = t._load(os.path.join(HERE, "tdh9_p2_pocketchirp.py"), "tdh9_p2_pocketchirp")


def test_generated_driver_is_up_to_date():
    subprocess.run([sys.executable, os.path.join(HERE, "make_pocketchirp.py"), "--check"], check=True)


def test_only_the_p2_models_are_offered():
    mine = {ident for ident, cls in directory.DRV_TO_RADIO.items()
            if cls.__module__ == "tdh9_p2_pocketchirp"}
    assert mine == {"TIDRADIO_TD-H9_P2", "TIDRADIO_TD-H9-HAM_P2", "TIDRADIO_TD-H9-GMRS_P2"}
    assert not pc.TDH9P2.is_detected()                      # offered in the model list
    assert pc.TDH9P2_HAM.is_detected() and pc.TDH9P2_GMRS.is_detected()


def _p2_radio(pipe, cls=None):
    r = (cls or pc.TDH9P2)(pipe)
    r.status_fn = lambda s: None
    return r


def test_p2_settings_over_the_pocketchirp_driver():
    pipe = t.FakeP21(t.synthetic_image(), rw={0x80000: 2, 0x80001: 0, 0x80010: 4, 0x80011: 1}, p24=True)
    r = _p2_radio(pipe)
    r.sync_in()
    assert r.has_p2()
    group = [g for g in r.get_settings() if g.get_name() == "p2"][0]
    names = {s.get_name() for s in group}
    assert len(names) >= 4
    # write it back unchanged: the channels arrive as they were
    r.sync_out()
    for start, end in pc.TDH9._ranges_main:
        assert bytes(pipe.mem[start:end]) == t.synthetic_image()[8 + start:8 + end]


def test_detection_picks_the_p2_variant():
    for last, want in ((b"\x4e", pc.TDH9P2), (b"\x48", pc.TDH9P2_HAM), (b"\x47", pc.TDH9P2_GMRS)):
        img = bytearray(t.synthetic_image())
        img[7:8] = last
        pipe = t.FakeH9(bytes(img))
        t_ident = bytes(img[:8])
        pipe._process_orig = pipe._process

        def proc(p=pipe, ident=t_ident):
            b = p.rx
            if b[:1] == b"\x02":
                p.out += ident
                del b[:1]
                if b:
                    p._process_orig()
            else:
                p._process_orig()
        pipe._process = proc
        assert pc.TDH9P2.detect_from_serial(pipe) is want


class NoChecksumLink(t.FakeH9):
    """A Bluetooth link that drops the checksum byte, on a port the platform doesn't know."""

    def __init__(self, image, **kw):
        super().__init__(image, **kw)
        del self.port                                       # PocketCHIRP's own port object
        self.name = "PocketCHIRP BLE"

    def write(self, data):
        before = len(self.out)
        super().write(data)
        if data[:1] == b"R":                                # strip the checksum from read answers
            del self.out[len(self.out) - 1:]
            assert len(self.out) > before


def test_bluetooth_without_checksum_downloads_correctly():
    img = t.synthetic_image()
    pipe = NoChecksumLink(img)
    pipe.timeout = 0.01
    r = _p2_radio(pipe)
    pc._enter_programming_mode(r)
    r.sync_in()
    assert bytes(r._mmap.get_packed())[:len(img)] == img


class ShortOnce(t.FakeH9):
    """Answers one read with a few bytes missing (a link that lost them)."""

    def __init__(self, image, short_at, **kw):
        super().__init__(image, **kw)
        self.short_at = short_at

    def write(self, data):
        super().write(data)
        if data[:1] == b"R" and int.from_bytes(data[1:3], "big") == self.short_at:
            self.short_at = None
            del self.out[-3:]


@pytest.mark.parametrize("mod", [t.new, pc], ids=["desktop", "pocketchirp"])
def test_a_short_block_is_read_again_not_kept(mod):
    img = t.synthetic_image()
    pipe = ShortOnce(img, 0x0040)
    r = mod.TDH9(pipe)
    r.status_fn = lambda s: None
    mod._enter_programming_mode(r)
    r.sync_in()
    assert bytes(r._mmap.get_packed()) == img
    assert pipe.reads[0x0040] == 2


def test_images_open_in_either_driver(tmp_path):
    # saved by desktop CHIRP (model TD-H9): opens with the PocketCHIRP driver loaded
    d = t.radio_from(t.synthetic_image())
    f1 = tmp_path / "desktop.img"
    d.save_mmap(str(f1))
    assert type(directory.get_radio_by_image(str(f1))) is pc.TDH9P2
    # saved by PocketCHIRP (model TD-H9 (P2)): opens with desktop's tdh8.py
    p = pc.TDH9P2(None)
    p._mmap = memmap.MemoryMapBytes(t.synthetic_image())
    p.process_mmap()
    f2 = tmp_path / "pocket.img"
    p.save_mmap(str(f2))
    # (test_tdh8_h9.py loads the original upstream driver too, which registers its own TDH9
    # under the same id; put ours back so the result doesn't depend on test order)
    directory.register(t.new.TDH9)
    assert type(directory.get_radio_by_image(str(f2))) is t.new.TDH9


def test_platform_check_cannot_fail():
    class Odd:
        pass
    assert pc._is_ble(Odd()) is False
    with pytest.raises(errors.RadioError):
        r = _p2_radio(t.FakeH9(t.synthetic_image(), refuse_writes={0x0000}))
        r.pipe.refuse_writes = type("Always", (), {"__contains__": lambda s, a: a == 0,
                                                   "discard": lambda s, a: None})()
        r._mmap = memmap.MemoryMapBytes(t.synthetic_image())
        r.process_mmap()
        r.sync_out()
