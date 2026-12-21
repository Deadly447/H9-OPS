"""Tests for the h9ops changes to the TD-H9 CHIRP driver (tdh8.py).

Run with a CHIRP source tree on the path:
    CHIRP_SRC=~/chirp-src python3 -m pytest -q test_tdh8_h9.py
Set H9_IMG=/path/to/TIDRADIO_TD-H9_*.img to also run the checks against a
real radio image (never committed: it holds your channels).
"""
import importlib.util
import os
import struct
import sys

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.environ.get("CHIRP_SRC", os.path.expanduser("~/chirp-src")))

import builtins  # noqa: E402

from chirp import chirp_common, directory, errors, memmap  # noqa: E402

builtins.__dict__.setdefault("_", lambda text: text)  # CHIRP's gettext, as chirpwx installs it

directory.enable_reregistrations()


def _load(path, name):
    spec = importlib.util.spec_from_file_location(name, path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


new = _load(os.path.join(HERE, "tdh8.py"), "tdh8_h9ops")
ORIG = os.path.join(HERE, "tdh8-16494-orig.py")

MARK = b"\x65\x66\x66\x66"
IDENT = b"TDH9\xff\xff\xff\x4e"


def bcd(freq_hz):
    """lbcd[4] bytes of a frequency in 10 Hz units"""
    v = "%08d" % (freq_hz // 10)
    return bytes(int(v[i:i + 2], 16) for i in range(6, -2, -2))


def chan(rx, tx_raw, flags=b"\x00\x00\x28\x00"):
    return bcd(rx) + tx_raw + b"\xff\xff\xff\xff" + flags


def synthetic_image():
    """A blank TD-H9 image with three channels: simplex, +5 MHz, receive-only."""
    data = bytearray(b"\x00" * (8 + new.TDH9._memsize))   # settings: all valid zeros
    data[0x08:0x08 + 200 * 16] = b"\xff" * (200 * 16)        # no channels
    data[0:8] = IDENT
    data[0x308C] = 0x2F                                       # APRS symbol table '/'
    data[0x1808:0x1908] = b"\xff" * 0x100                    # DTMF codes unset, as on a radio
    data[0x18:0x28] = chan(462550000, bcd(462550000))
    data[0x28:0x38] = chan(462700000, bcd(467700000))
    data[0x38:0x48] = chan(172475000, MARK)
    return bytes(data)


def radio_from(data, mod=new):
    r = mod.TDH9(None)
    r._mmap = memmap.MemoryMapBytes(bytes(data))
    r.process_mmap()
    return r


def raw(r, n):
    return bytes(r._memobj.memory[n].get_raw())


# ---- receive-only channels ------------------------------------------------

def test_radio_marker_reads_as_off():
    r = radio_from(synthetic_image())
    m = r.get_memory(3)
    assert m.freq == 172475000 and m.duplex == "off" and m.offset == 0
    assert r.get_memory(1).duplex == "" and r.get_memory(2).duplex == "+"


def test_ff_still_reads_as_off():
    data = bytearray(synthetic_image())
    data[0x3C:0x40] = b"\xff" * 4
    assert radio_from(data).get_memory(3).duplex == "off"


def test_unedited_receive_only_channel_round_trips_byte_for_byte():
    r = radio_from(synthetic_image())
    before = raw(r, 3)
    r.set_memory(r.get_memory(3))
    assert raw(r, 3) == before


def test_setting_off_writes_the_radios_marker():
    r = radio_from(synthetic_image())
    m = r.get_memory(1)
    m.duplex = "off"
    r.set_memory(m)
    assert raw(r, 1)[4:8] == MARK
    assert r.get_memory(1).duplex == "off"


def test_other_radios_keep_ff():
    assert new.TDH3_Plus._tx_off_raw[0] == b"\xff" * 4
    assert new.TDH8._tx_off_raw[0] == b"\xff" * 4


def test_original_driver_had_the_bug():
    orig = _load(ORIG, "tdh8_orig")
    m = radio_from(synthetic_image(), orig).get_memory(3)
    assert m.duplex == "split" and m.offset == 666666650


# ---- block retries over a simulated radio ---------------------------------

class FakeH9:
    """Speaks the TD-H9 programming protocol over a fake serial port."""

    def __init__(self, image, drop_reads=(), refuse_writes=()):
        self.mem = bytearray(image[8:])
        self.drop_reads = set(drop_reads)
        self.refuse_writes = set(refuse_writes)
        self.rx = bytearray()
        self.out = bytearray()
        self.is_open = True
        self.name = self.port = "/dev/ttyACM0"
        self.baudrate = 38400
        self.timeout = 0.5
        self.reads = {}
        self.writes = {}

    # pyserial-ish API used by the driver
    @property
    def in_waiting(self):
        return len(self.out)

    def reset_input_buffer(self):
        self.out.clear()

    def reset_output_buffer(self):
        pass

    def flush(self):
        pass

    def log(self, msg):
        pass

    def read(self, n):
        d, self.out[:] = bytes(self.out[:n]), self.out[n:]
        return d

    def write(self, data):
        self.rx += data
        self._process()

    def _process(self):
        b = self.rx
        while b:
            if b[:7] == new.TD_H3:
                self.out += b"\x06"
                del b[:7]
            elif b[:1] == b"\x02":
                self.out += IDENT
                del b[:1]
            elif b[:1] == b"\x06":
                self.out += b"\x06"
                del b[:1]
            elif b[:1] == b"E":
                del b[:1]
            elif b[:1] == b"R" and len(b) >= 4:
                addr, size = struct.unpack(">Hb", bytes(b[1:4]))
                del b[:4]
                self.reads[addr] = self.reads.get(addr, 0) + 1
                if addr in self.drop_reads:
                    self.drop_reads.discard(addr)
                    continue  # lost: no answer
                data = bytes(self.mem[addr:addr + size])
                self.out += b"W" + struct.pack(">Hb", addr, size) + data + \
                    bytes([sum(data) & 0xFF])
            elif b[:1] == b"W" and len(b) >= 4:
                addr, size = struct.unpack(">Hb", bytes(b[1:4]))
                if len(b) < 4 + size + 1:
                    return
                data = bytes(b[4:4 + size])
                del b[:4 + size + 1]
                self.writes[addr] = self.writes.get(addr, 0) + 1
                if addr in self.refuse_writes:
                    self.refuse_writes.discard(addr)
                    continue  # no ACK
                self.mem[addr:addr + size] = data
                self.out += b"\x06"
            else:
                raise AssertionError("unexpected bytes %r" % bytes(b[:8]))


def _radio_on(pipe):
    r = new.TDH9(pipe)
    r.status_fn = lambda s: None
    return r


def test_download_survives_a_lost_block():
    img = synthetic_image()
    pipe = FakeH9(img, drop_reads={0x0020, 0x3000})
    r = _radio_on(pipe)
    new._enter_programming_mode(r)
    r.sync_in()
    assert bytes(r._mmap.get_packed()) == img
    assert pipe.reads[0x0020] == 2 and pipe.reads[0x3000] == 2


def test_upload_survives_a_lost_ack():
    img = synthetic_image()
    target = bytearray(img)
    target[0x18:0x28] = chan(146520000, bcd(146520000))
    pipe = FakeH9(img, refuse_writes={0x0000, 0x3020})
    r = _radio_on(pipe)
    r._mmap = memmap.MemoryMapBytes(bytes(target))
    r.process_mmap()
    r.sync_out()
    for start, end in new.TDH9._ranges_main:
        assert bytes(pipe.mem[start:end]) == bytes(target[8 + start:8 + end])
    assert pipe.writes[0x0000] == 2 and pipe.writes[0x3020] == 2


def test_a_dead_radio_still_fails_cleanly():
    pipe = FakeH9(synthetic_image(), drop_reads={0x0040})
    pipe.drop_reads = type("Always", (), {"__contains__": lambda s, a: a == 0x40,
                                          "discard": lambda s, a: None})()
    r = _radio_on(pipe)
    new._enter_programming_mode(r)
    with pytest.raises(errors.RadioError):
        r.sync_in()
    assert pipe.reads[0x0040] == new.BLOCK_TRIES


# ---- against a real image, if given ----------------------------------------

REAL = os.environ.get("H9_IMG")  # an image read from your own radio (optional)


@pytest.mark.skipif(not REAL, reason="no real TD-H9 image")
def test_real_image_only_the_receive_only_channels_change():
    orig = _load(ORIG, "tdh8_orig2")
    a = directory.get_radio_by_image(REAL)
    with open(REAL, "rb") as f:
        data = f.read()
    o = radio_from(data[:8 + orig.TDH9._memsize], orig)
    n = radio_from(data[:8 + new.TDH9._memsize])
    assert a.MODEL == "TD-H9"
    changed = []
    for i in range(1, 200):
        mo, mn = o.get_memory(i), n.get_memory(i)
        if (mo.freq, mo.duplex, mo.offset, mo.name, mo.tmode, mo.mode,
                str(mo.power)) != (mn.freq, mn.duplex, mn.offset, mn.name,
                                   mn.tmode, mn.mode, str(mn.power)):
            changed.append(i)
            assert mo.duplex == "split" and mo.offset == 666666650
            assert mn.duplex == "off"
            assert raw(n, i)[4:8] == MARK
    assert changed, "expected at least one receive-only channel"
    for i in changed:  # unedited round trip keeps the radio's bytes
        before = raw(n, i)
        n.set_memory(n.get_memory(i))
        assert raw(n, i) == before
    print("receive-only channels:", changed)


# ---- P2.1 firmware settings window ------------------------------------------

class FakeP21(FakeH9):
    """A TD-H9 on P2.1: clone block 0x3F00 is P2's settings, as h9mod.s does it.
    rw_freq bytes live in self.rw (0x80000.. speed, mute, 0x80004 PIN, 0x80010..)."""

    def __init__(self, image, rw=None, p23=False, p24=False, p26=False, **kw):
        super().__init__(image, **kw)
        self.p26 = p26                                       # P2.6: window over Bluetooth (bit 4)
        self.p23 = p23 or p24                                # P2.3: TX Beep at window byte 8
        self.p24 = p24                                       # P2.4: MDC at bytes 9-12
        self.rw = dict(rw or {0x80000: 0xFF, 0x80001: 0xFF, 0x80010: 0xFF, 0x80011: 0xFF})
        self.rw.setdefault(0x80004, 4)                       # a PIN: never to be sent
        self.flash_writes = []
        self.ram_marks_cleared = set()

    def _window_byte(self, k):
        if k < 4:
            hdr = b"P2\x01\x03" if self.p24 else b"P2\x01\x01" if self.p23 else b"P2\x01\x00"
            if self.p26:
                hdr = hdr[:3] + bytes([hdr[3] | 4])
            return hdr[k]
        if k < 8:
            return self.rw.get((0x7FFFC if k < 6 else 0x8000A) + k, 0xFF)
        if k == 8 and self.p23:
            return self.rw.get(0x80012, 0xFF)                # raw: 0xFF never set
        if 9 <= k <= 12 and self.p24:
            return self.rw.get(0x8000A + k, 0xFF)
        return 0xFF

    def _process(self):
        b = self.rx
        if b[:1] == b"R" and len(b) >= 4 and struct.unpack(">H", bytes(b[1:3]))[0] == 0x3F00:
            del b[:4]
            data = bytes(self._window_byte(k) for k in range(32))
            self.out += b"W\x3f\x00\x20" + data + bytes([sum(data) & 0xFF])
        elif b[:1] == b"W" and len(b) >= 4 and struct.unpack(">H", bytes(b[1:3]))[0] == 0x3F00:
            if len(b) < 37:
                return
            d = bytes(b[4:36])
            del b[:37]
            if d[:3] == b"P2\x01":
                for base, i, ok, mark in ((0x80000, 4, d[4] <= 2 and d[5] <= 1, 0x2BE80),
                                          (0x80010, 6, d[6] <= 4 and d[7] <= 2, 0x2BEC0)):
                    if ok and (self.rw.get(base), self.rw.get(base + 1)) != (d[i], d[i + 1]):
                        self.rw[base], self.rw[base + 1] = d[i], d[i + 1]
                        self.flash_writes.append(base)
                        self.ram_marks_cleared.add(mark)
                if self.p23 and d[8] <= 3 and self.rw.get(0x80012) != d[8]:
                    self.rw[0x80012] = d[8]
                    self.flash_writes.append(0x80012)
                    self.ram_marks_cleared.add(0x2BEC0)
                if self.p24 and d[9] <= 3 and d[10] <= 3 and \
                        [self.rw.get(0x80013 + i) for i in range(4)] != list(d[9:13]):
                    for i in range(4):
                        self.rw[0x80013 + i] = d[9 + i]
                    self.flash_writes.append(0x80013)
                    self.ram_marks_cleared.add(0x2BEC0)
            self.out += b"\x06"
        else:
            return super()._process()
        if b:
            self._process()


def _download(pipe):
    r = _radio_on(pipe)
    r.sync_in()
    return r


def test_p21_window_read_shows_the_settings():
    pipe = FakeP21(synthetic_image(), rw={0x80000: 2, 0x80001: 0, 0x80010: 4, 0x80011: 1})
    r = _download(pipe)
    assert r.has_p2() and len(r._mmap.get_packed()) == 8 + new.TDH9._memsize + 32
    group = [g for g in r.get_settings() if g.get_name() == "p2"][0]
    vals = {s.get_name(): str(s.value) for s in group}
    assert vals == {"p2_speed": "Fast", "p2_mute": "False", "p2_sqtail": "Instant",
                    "p2_rxfilter": "Wide"}


def test_never_set_values_show_as_the_radio_treats_them():
    r = _download(FakeP21(synthetic_image()))
    group = [g for g in r.get_settings() if g.get_name() == "p2"][0]
    vals = {s.get_name(): str(s.value) for s in group}
    assert vals == {"p2_speed": "Slow", "p2_mute": "True", "p2_sqtail": "Stock",
                    "p2_rxfilter": "Stock"}


def test_stock_radio_has_no_p2_group_and_gets_no_window_write():
    pipe = FakeH9(synthetic_image())
    r = _download(pipe)
    assert not r.has_p2()
    assert len(r._mmap.get_packed()) == 8 + new.TDH9._memsize
    assert all(g.get_name() != "p2" for g in r.get_settings())
    r.sync_out()
    assert 0x3F00 not in pipe.writes and pipe.reads.get(0x3F00) == 1


def test_changing_settings_reaches_the_radio():
    pipe = FakeP21(synthetic_image(), rw={0x80000: 1, 0x80001: 1, 0x80010: 0, 0x80011: 0})
    r = _download(pipe)
    settings = r.get_settings()
    group = [g for g in settings if g.get_name() == "p2"][0]
    group["p2_sqtail"].value = "Shortest"
    group["p2_rxfilter"].value = "Wide+"
    r.set_settings(settings)
    r.sync_out()
    assert (pipe.rw[0x80010], pipe.rw[0x80011]) == (3, 2)
    assert (pipe.rw[0x80000], pipe.rw[0x80001]) == (1, 1)      # unchanged pair
    assert pipe.flash_writes == [0x80010] and pipe.ram_marks_cleared == {0x2BEC0}
    assert pipe.rw[0x80004] == 4                               # PIN untouched


P24_RW = {0x80000: 1, 0x80001: 1, 0x80010: 0, 0x80011: 0, 0x80012: 0, 0x80013: 0,
          0x80014: 1, 0x80015: 0x00, 0x80016: 0x01}


def test_unchanged_p2_settings_are_not_written():
    # a channel-only write never sends the window (over Bluetooth on P2.5 it would land in
    # flash at 0x3F00 instead of reaching the settings)
    pipe = FakeP21(synthetic_image(), rw=dict(P24_RW), p24=True)
    r = _download(pipe)
    r.sync_out()
    assert 0x3F00 not in pipe.writes


def _change_mute(r):
    settings = r.get_settings()
    group = [g for g in settings if g.get_name() == "p2"][0]
    group["p2_mute"].value = False
    r.set_settings(settings)


def test_changed_p2_settings_over_bluetooth_need_p26(monkeypatch):
    monkeypatch.setattr(type(new.platform.get_platform()), "is_ble_serial",
                        lambda self, pipe: True, raising=False)
    pipe = FakeP21(synthetic_image(), rw=dict(P24_RW), p24=True)
    r = _download(pipe)
    _change_mute(r)
    r.sync_out()
    assert 0x3F00 not in pipe.writes and pipe.rw[0x80001] == 1   # P2.5: left alone
    pipe = FakeP21(synthetic_image(), rw=dict(P24_RW), p24=True, p26=True)
    r = _download(pipe)
    _change_mute(r)
    r.sync_out()
    assert pipe.rw[0x80001] == 0                                  # P2.6: written


def test_changed_p2_settings_over_usb_are_written():
    pipe = FakeP21(synthetic_image(), rw=dict(P24_RW), p24=True)
    r = _download(pipe)
    _change_mute(r)
    r.sync_out()
    assert pipe.rw[0x80001] == 0


def test_never_set_pair_is_made_valid_so_a_change_sticks():
    pipe = FakeP21(synthetic_image())                          # all 0xFF
    r = _download(pipe)
    settings = r.get_settings()
    group = [g for g in settings if g.get_name() == "p2"][0]
    group["p2_mute"].value = False
    r.set_settings(settings)
    r.sync_out()
    assert (pipe.rw[0x80000], pipe.rw[0x80001]) == (0, 0)      # Slow (as before), mute Off
    assert (pipe.rw[0x80010], pipe.rw[0x80011]) == (0, 0)      # Stock, Stock (same behaviour)


def test_p23_tx_beep_shows_and_changes():
    pipe = FakeP21(synthetic_image(), rw={0x80000: 1, 0x80001: 1, 0x80010: 0, 0x80011: 0},
                   p23=True)                                   # 0x80012 never set
    r = _download(pipe)
    settings = r.get_settings()
    group = [g for g in settings if g.get_name() == "p2"][0]
    assert str(group["p2_txbeep"].value) == "Off"
    group["p2_txbeep"].value = "Both"
    r.set_settings(settings)
    r.sync_out()
    assert pipe.rw[0x80012] == 3 and pipe.flash_writes == [0x80012]
    assert (pipe.rw[0x80010], pipe.rw[0x80011]) == (0, 0)


def test_p23_unchanged_tx_beep_is_not_written():
    pipe = FakeP21(synthetic_image(), rw={0x80000: 1, 0x80001: 1, 0x80010: 0, 0x80011: 0,
                                          0x80012: 2}, p23=True)
    r = _download(pipe)
    settings = r.get_settings()
    group = [g for g in settings if g.get_name() == "p2"][0]
    assert str(group["p2_txbeep"].value) == "TX"
    r.set_settings(settings)
    r.sync_out()
    assert pipe.flash_writes == []


def test_firmware_before_p23_has_no_tx_beep_and_gets_ff():
    pipe = FakeP21(synthetic_image(), rw={0x80000: 1, 0x80001: 1, 0x80010: 0, 0x80011: 0})
    r = _download(pipe)
    group = [g for g in r.get_settings() if g.get_name() == "p2"][0]
    assert "p2_txbeep" not in [s.get_name() for s in group]
    assert r._p2_block()[8] == 0xFF


def test_p24_mdc_settings_show_with_defaults():
    pipe = FakeP21(synthetic_image(), rw={0x80000: 1, 0x80001: 1, 0x80010: 0, 0x80011: 0},
                   p24=True)                                   # 0x80012.. never set
    r = _download(pipe)
    group = [g for g in r.get_settings() if g.get_name() == "p2"][0]
    vals = {s.get_name(): str(s.value) for s in group}
    assert vals["p2_txbeep"] == "Off" and vals["p2_mdc_send"] == "Off"
    assert vals["p2_mdc_lead"] == "300 ms" and vals["p2_mdc_id"] == "0001"


def test_p24_changing_mdc_reaches_the_radio():
    pipe = FakeP21(synthetic_image(), rw={0x80000: 1, 0x80001: 1, 0x80010: 0, 0x80011: 0,
                                          0x80012: 1, 0x80013: 1, 0x80014: 1,
                                          0x80015: 0x00, 0x80016: 0x01}, p24=True)
    r = _download(pipe)
    settings = r.get_settings()
    group = [g for g in settings if g.get_name() == "p2"][0]
    assert str(group["p2_txbeep"].value) == "On"   # P2.4 PTT Beep
    group["p2_mdc_send"].value = "Both"
    group["p2_mdc_lead"].value = "500 ms"
    group["p2_mdc_id"].value = "B183"
    r.set_settings(settings)
    r.sync_out()
    assert [pipe.rw[0x80013 + i] for i in range(4)] == [3, 2, 0xB1, 0x83]
    assert pipe.flash_writes == [0x80013]                      # TX Beep unchanged: not written


def test_p23_radio_gets_no_mdc_bytes():
    pipe = FakeP21(synthetic_image(), rw={0x80000: 1, 0x80001: 1, 0x80010: 0, 0x80011: 0},
                   p23=True)
    r = _download(pipe)
    names = [s.get_name() for s in [g for g in r.get_settings() if g.get_name() == "p2"][0]]
    assert "p2_txbeep" in names and "p2_mdc_send" not in names
    assert r._p2_block()[9:13] == b"\xff" * 4


def test_p2_window_survives_save_and_load(tmp_path):
    r = _download(FakeP21(synthetic_image(), rw={0x80000: 2, 0x80001: 1, 0x80010: 1, 0x80011: 2}))
    f = tmp_path / "x.img"
    r.save_mmap(str(f))
    r2 = new.TDH9(str(f))
    assert r2.has_p2()
    assert r2._p2_block()[:8] == b"P2\x01\x00\x02\x01\x01\x02"


def test_old_image_without_window_still_loads(tmp_path):
    r = radio_from(synthetic_image())
    f = tmp_path / "old.img"
    r.save_mmap(str(f))
    r2 = new.TDH9(str(f))
    assert not r2.has_p2() and r2.get_memory(3).duplex == "off"


@pytest.mark.skipif(not REAL, reason="no real TD-H9 image")
def test_real_image_p2_round_trip_leaves_the_rest_alone():
    with open(REAL, "rb") as f:
        img = f.read()[:8 + new.TDH9._memsize]
    pipe = FakeP21(img, rw={0x80000: 1, 0x80001: 1, 0x80010: 2, 0x80011: 1})
    r = _download(pipe)
    settings = r.get_settings()
    group = [g for g in settings if g.get_name() == "p2"][0]
    group["p2_speed"].value = "Fast"
    r.set_settings(settings)
    r.sync_out()
    assert (pipe.rw[0x80000], pipe.rw[0x80001]) == (2, 1)
    assert pipe.flash_writes == [0x80000]
    # Everything else: exactly what the unchanged beta writes for a settings
    # save with no changes (it re-encodes DTMF strings and power-on text).
    orig = _load(ORIG, "tdh8_orig_p2")
    o = radio_from(img, orig)
    o.set_settings(o.get_settings())
    expect = bytes(o._mmap.get_packed())
    for start, end in new.TDH9._ranges_main:
        assert bytes(pipe.mem[start:end]) == expect[8 + start:8 + end]


# ---- settings the radio holds out of range ----------------------------------

def _all_settings(r):
    from chirp import settings as S
    out = []
    def walk(g):
        for e in g:
            if isinstance(e, S.RadioSetting):
                out.append(e)
            elif isinstance(e, S.RadioSettingGroup):
                walk(e)
    walk(r.get_settings())
    return out


def _odd_image():
    data = bytearray(synthetic_image())
    data[0x302A:0x302C] = b"\xff\xff"                 # Morse: never set
    data[0x3085:0x308B] = b"@@\x00@\x00\x00"          # APRS call with a NUL inside
    data[0x308C] = 0x00                               # symbol table neither / nor \\
    data[0x310D] = 49                                 # Wait before FWD out of range
    return bytes(data)


def test_every_setting_can_be_shown_even_with_odd_radio_values():
    r = radio_from(_odd_image())
    for s in _all_settings(r):
        assert isinstance(str(s.value), str), s.get_name()
    names = {s.get_name(): s for s in _all_settings(r)}
    assert names["aprs_call"].value.was_invalid and str(names["aprs_call"].value).strip() == "@@"
    assert names["morse_speed"].value.was_invalid


def test_untouched_odd_values_keep_the_radios_bytes():
    img = _odd_image()
    r = radio_from(img)
    r.set_settings(r.get_settings())
    after = bytes(r._mmap.get_packed())
    for a, b in ((0x302A, 0x302C), (0x3085, 0x308D), (0x310D, 0x310E)):
        assert after[a:b] == img[a:b]


def test_changing_an_odd_value_writes_it():
    r = radio_from(_odd_image())
    settings = r.get_settings()
    for s in _all_settings(r):
        pass
    from chirp import settings as S
    def find(g, name):
        for e in g:
            if isinstance(e, S.RadioSetting) and e.get_name() == name:
                return e
            if isinstance(e, S.RadioSettingGroup) and not isinstance(e, S.RadioSetting):
                got = find(e, name)
                if got:
                    return got
    find(settings, "aprs_call").value = "N0CALL"
    r.set_settings(settings)
    assert bytes(r._mmap.get_packed()[0x3085:0x308B]) == b"N0CALL"


@pytest.mark.skipif(not REAL, reason="no real TD-H9 image")
def test_real_image_settings_tab_opens():
    with open(REAL, "rb") as f:
        r = radio_from(f.read()[:8 + new.TDH9._memsize])
    for s in _all_settings(r):
        assert isinstance(str(s.value), str), s.get_name()


# ---- band limits (image 0x0CC8-0x0CCF) --------------------------------------

def _limits(r):
    return {s.get_name(): s for s in _all_settings(r) if s.get_name().startswith("limits.")}


def _with_limits(raw):
    data = bytearray(synthetic_image())
    data[0x0CC8:0x0CD0] = raw
    return bytes(data)


def test_stored_limits_show_in_mhz():
    r = radio_from(_with_limits(bytes.fromhex("1360174040005200")))
    shown = {k: float(v.value) for k, v in _limits(r).items()}
    assert shown == {"limits.vhf_low": 136.0, "limits.vhf_high": 174.0,
                     "limits.uhf_low": 400.0, "limits.uhf_high": 520.0}
    assert not any(v.value.was_invalid for v in _limits(r).values())


def test_unset_limits_show_the_built_in_ones_and_keep_the_bytes():
    for fill in (b"\x00" * 8, b"\xff" * 8, bytes.fromhex("1A60174040005200")):
        r = radio_from(_with_limits(fill))
        lim = _limits(r)
        assert float(lim["limits.vhf_low"].value) == 136.0
        assert lim["limits.vhf_low"].value.was_invalid
        r.set_settings(r.get_settings())
        assert bytes(r._mmap.get_packed())[0x0CC8:0x0CCA] == fill[:2]


def test_changing_a_limit_writes_bcd():
    r = radio_from(_with_limits(bytes.fromhex("1360174040005200")))
    s = r.get_settings()
    lim = {e.get_name(): e for e in _walk(s) if e.get_name().startswith("limits.")}
    lim["limits.uhf_high"].value.set_value(599.9)
    lim["limits.vhf_low"].value.set_value(18.0)
    r.set_settings(s)
    assert bytes(r._mmap.get_packed())[0x0CC8:0x0CD0] == bytes.fromhex("0180174040005999")


def test_a_lower_limit_above_the_upper_is_refused():
    r = radio_from(_with_limits(b"\xff" * 8))
    s = r.get_settings()
    lim = {e.get_name(): e for e in _walk(s) if e.get_name().startswith("limits.")}
    lim["limits.vhf_low"].value.set_value(200.0)       # upper is the built-in 174.0
    from chirp import settings as S
    with pytest.raises(S.InvalidValueError):
        r.set_settings(s)


def test_tx_switches_sit_with_the_limits():
    from chirp import settings as S
    spec = [g for g in radio_from(synthetic_image()).get_settings() if g.get_name() == "spec"][0]
    grp = [g for g in spec if isinstance(g, S.RadioSettingGroup) and g.get_name() == "limits"][0]
    assert [e.get_name() for e in grp][-3:] == ["settings_tx200", "settings_tx350", "settings_tx500"]


def _walk(g):
    from chirp import settings as S
    for e in g:
        if isinstance(e, S.RadioSetting):
            yield e
        elif isinstance(e, S.RadioSettingGroup):
            yield from _walk(e)
