"""Tests for h9flash against a simulated TD-H9 in update mode.

Run:  python3 -m pytest -q tools/h9flash/test_h9flash.py

The simulated radio speaks the same JieLi UBOOT / loader commands h9flash sends (ROM
UBOOT1.00 until the loader is uploaded and started, then the loader's flash commands), keeps a
1 MiB NOR flash (writes can only clear bits, erases set 0xFF), and records every change so the
tests can check nothing outside the firmware area is touched. The .fw files are synthetic,
built to the .fw container layout h9flash.py reads; no real firmware is used.
"""
import hashlib
import importlib.util
import os
import random
import struct
import sys

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("h9flash", os.path.join(HERE, "h9flash.py"))
h = importlib.util.module_from_spec(spec)
sys.modules["h9flash"] = h
spec.loader.exec_module(h)

FAKE_LOADER = bytes(random.Random(1).randrange(256) for _ in range(11264))


# --- synthetic .fw ---------------------------------------------------------------------------
def make_fw(flash_bin: bytes, chip=b"AC695X", extra=(("uboot.version", b"U" * 0x40),),
            break_header=False, break_entry=None) -> bytes:
    entries = [("flash.bin", flash_bin)] + list(extra)
    data_at = 0x200
    body, offs = b"", []
    for name, blob in entries:
        offs.append(data_at + len(body))
        body += blob
    total = data_at + len(body)
    out = bytearray(total)
    out[data_at:] = body
    hdr = bytearray(0x40)
    struct.pack_into("<HHIHHI", hdr, 0, 0, 0, total, len(entries), 4, data_at)
    hdr[0x10:0x10 + len(chip)] = chip
    struct.pack_into("<H", hdr, 0, h.crc16(bytes(hdr[2:])))
    if break_header:
        hdr[0x30] ^= 1
    out[:0x40] = h.jl_enc(bytes(hdr), h.FW_KEY)
    for i, ((name, blob), off) in enumerate(zip(entries, offs)):
        e = bytearray(0x50)
        crc = h.crc16(blob) ^ (1 if break_entry == name else 0)
        struct.pack_into("<BBHHH", e, 0, 0 if name == "flash.bin" else 0x37, 0, i, crc, 0)
        struct.pack_into("<III", e, 8, off, len(blob), len(blob))
        e[0x40:0x40 + len(name)] = name.encode()
        out[0x40 + i * 0x50:0x90 + i * 0x50] = h.jl_enc(bytes(e), h.FW_KEY)
    return bytes(out)


def image(seed=2):
    r = random.Random(seed)
    b = bytearray(r.randrange(256) for _ in range(h.FW_END))
    b[0x80000:0x90000] = b"\xff" * 0x10000          # an erased-looking stretch (skipped on write)
    return bytes(b)


@pytest.fixture
def fwfile(tmp_path):
    def mk(*a, **k):
        p = tmp_path / f"fw{random.random()}.fw"
        p.write_bytes(make_fw(*a, **k))
        return str(p)
    return mk


@pytest.fixture
def loader(tmp_path, monkeypatch):
    p = tmp_path / "br23loader.bin"
    p.write_bytes(FAKE_LOADER)
    monkeypatch.setattr(h, "LOADER_SHA256", hashlib.sha256(FAKE_LOADER).hexdigest())
    return str(p)


# --- simulated radio -------------------------------------------------------------------------
class FakeRadio:
    def __init__(self, key=0xF181, flash_id=0x5E4014, vendor="BR23", product="UBOOT1.00", bufsize=0x200):
        r = random.Random(7)
        self.flash = bytearray(r.randrange(256) for _ in range(h.FLASH_SIZE))
        self.original = bytes(self.flash)
        self.ram = bytearray(0x30000)
        self.mode = "uboot" if product.startswith("UBOOT1") else "loader"
        self.key, self.flash_id, self.vendor, self.product, self.bufsize = key, flash_id, vendor, product, bufsize
        self.erases, self.writes, self.resets, self.loader_jumps = [], [], 0, 0
        self.corrupt_once = set()
        self.rom_rejects = 0
        self.max_xfer = None              # transfers bigger than this fail, like Windows did
        self.reset_on_fail = False        # ...and the failure resets the chip to its ROM
        self.failed_xfers = 0
        self.flaky_every = None           # every Nth transfer fails once, whatever its size
        self.xfers = 0

    def inquiry(self):
        return self.vendor, self.product, "1.00"

    @staticmethod
    def _reply(op, rest=b""):
        r = op.to_bytes(2, "big") + rest
        return r + b"\0" * (16 - len(r))

    def execute(self, cdb, data_out=None, data_in_len=0, timeout_ms=0):
        assert len(cdb) == 16
        op = int.from_bytes(cdb[:2], "big")
        addr = int.from_bytes(cdb[2:6], "big")
        size = int.from_bytes(cdb[6:8], "big")
        n = len(data_out) if data_out else data_in_len
        if op in (0xFB04, 0xFD05):
            self.xfers += 1
        if self.flaky_every and op in (0xFB04, 0xFD05) and self.xfers % self.flaky_every == 0:
            self.failed_xfers += 1
            if self.reset_on_fail:
                self.mode = "uboot"
            raise OSError(31, "A device attached to the system is not functioning")
        if self.max_xfer and n > self.max_xfer and op in (0xFB04, 0xFD05):
            self.failed_xfers += 1
            if self.reset_on_fail:
                self.mode = "uboot"
            raise OSError(31, "A device attached to the system is not functioning")
        if self.mode == "uboot":
            if op == 0xFB06:
                assert len(data_out) == size and int.from_bytes(cdb[9:11], "little") == h.crc16(data_out)
                self.ram[addr:addr + size] = data_out
                return b""
            if op == 0xFB08:
                assert addr == h.LOADER_ADDR
                assert bytes(self.ram[addr:addr + len(FAKE_LOADER)]) == FAKE_LOADER, "loader not uploaded intact"
                self.mode, self.loader_jumps = "loader", self.loader_jumps + 1
                return self._reply(op)
            if op == 0xFC0A:                      # the "is a loader running?" check: the ROM rejects it
                self.rom_rejects += 1
                raise h.H9Error("rejected")
            raise AssertionError(f"command {op:04X} sent to UBOOT1.00 before the loader")
        if op == 0xFC14:
            return self._reply(op, self.bufsize.to_bytes(4, "big"))
        if op == 0xFC09:
            assert addr == 0xAC6900
            enc = h.mengli(self.key.to_bytes(2, "little"))[::-1]
            return self._reply(op, b"\0\0\0\0" + enc)
        if op == 0xFC0A:
            return self._reply(op, b"\x03\0" + self.flash_id.to_bytes(4, "little"))
        if op in (0xFB00, 0xFB01):
            n = 0x10000 if op == 0xFB00 else 0x1000
            assert addr % n == 0
            self.erases.append((addr, n))
            self.flash[addr:addr + n] = b"\xff" * n
            return self._reply(op)
        if op == 0xFB02:
            raise AssertionError("chip erase must never be sent")
        if op == 0xFB04:
            assert len(data_out) == size <= self.bufsize
            assert int.from_bytes(cdb[9:11], "little") == h.crc16(data_out)
            self.writes.append((addr, size))
            for i, b in enumerate(data_out):
                if addr + i in self.corrupt_once:
                    self.corrupt_once.discard(addr + i)
                    b ^= 0x10
                self.flash[addr + i] &= b
            return b""
        if op == 0xFD05:
            assert data_in_len == size <= self.bufsize
            return bytes(self.flash[addr:addr + size])
        if op == 0xFC0C:
            self.resets += 1
            return self._reply(op)
        if op == 0xFC12:
            raise AssertionError("writing the chip key must never happen")
        raise AssertionError(f"unexpected command {op:04X}")

    def touched_outside(self):
        return [(a, n) for a, n in self.erases + self.writes if a + n > h.FW_END]


def open_radio(fake, loader):
    r = h.Radio(fake, log=lambda *a: None)
    r.open(loader)
    return r


# --- the .fw file ----------------------------------------------------------------------------
def test_check_accepts_a_good_file(fwfile, capsys):
    f = fwfile(image())
    assert h.main(["check", f]) == 0
    out = capsys.readouterr().out
    assert "checks OK" in out and "flash.bin 0xDA000" in out and "uboot.version" in out
    assert h.Firmware(f).flash_bin == image()


@pytest.mark.parametrize("kw,msg", [
    ({"break_header": True}, "header check failed"),
    ({"chip": b"AC696X"}, "AC696X"),
    ({"break_entry": "flash.bin"}, "damaged"),
    ({"break_entry": "uboot.version"}, "damaged"),
])
def test_check_refuses_bad_files(fwfile, kw, msg):
    with pytest.raises(h.H9Error, match=msg):
        h.Firmware(fwfile(image(), **kw))


def test_check_refuses_wrong_size_and_truncation(fwfile, tmp_path):
    with pytest.raises(h.H9Error, match="could overwrite your settings"):
        h.Firmware(fwfile(image()[:h.FW_END - 0x1000]))
    good = make_fw(image())
    p = tmp_path / "cut.fw"
    p.write_bytes(good[:-100])
    with pytest.raises(h.H9Error, match="incomplete or damaged"):
        h.Firmware(str(p))


# --- protocol pieces -------------------------------------------------------------------------
def test_mengli_and_key_round_trip():
    for k in (0xF181, 0x0000, 0xFFFF, 0x1234):
        assert int.from_bytes(h.mengli(h.mengli(k.to_bytes(2, "little"))), "little") == k


def test_erase_plan_stays_inside_and_uses_sectors_near_the_end():
    plan = h.erase_plan(0, h.FW_END)
    covered = 0
    for a, n in plan:
        assert a == covered and a + n <= h.FW_END
        assert n == h.SECTOR or a % h.BLOCK == 0
        covered += n
    assert covered == h.FW_END
    assert (0xD0000, h.BLOCK) not in plan and (0xD0000, h.SECTOR) in plan   # 64K there would hit settings
    assert sum(1 for _, n in plan if n == h.BLOCK) == 13


def test_guard_refuses_anything_outside_the_firmware_area(loader):
    r = open_radio(FakeRadio(), loader)
    for fn, args in ((r.flash_write, (h.FW_END - 0x10, b"\0" * 0x20)), (r.erase_sector, (h.FW_END,)),
                     (r.erase_block, (0xD0000,)), (r.flash_write, (0xFF000, b"\0"))):
        with pytest.raises(h.H9Error, match="outside the firmware area"):
            fn(*args)


def test_open_uploads_the_loader_and_reads_identity(loader):
    fake = FakeRadio()
    r = open_radio(fake, loader)
    assert fake.loader_jumps == 1 and r.key == 0xF181 and r.flash_size() == h.FLASH_SIZE
    assert r.io_size == 0x200
    r.check_identity()


def test_no_loader_upload_when_already_in_loader_mode(loader):
    fake = FakeRadio(product="DEVICE")
    open_radio(fake, loader)
    assert fake.loader_jumps == 0


def test_odd_buffer_size_rounds_down_to_a_power_of_two(loader):
    assert open_radio(FakeRadio(bufsize=0x1F0), loader).io_size == 0x100


def test_missing_or_wrong_loader_is_a_clear_error(tmp_path, loader):
    with pytest.raises(h.H9Error, match="get-loader"):
        h.Radio(FakeRadio(), log=lambda *a: None).open(str(tmp_path / "nope.bin"))
    bad = tmp_path / "bad.bin"
    bad.write_bytes(b"x" * 100)
    with pytest.raises(h.H9Error, match="checksum mismatch"):
        h.Radio(FakeRadio(), log=lambda *a: None).open(str(bad))


@pytest.mark.parametrize("kw,msg", [({"key": 0x1234}, "chip key is 0x1234"),
                                    ({"flash_id": 0x5E4015}, "flash reports"),
                                    ({"vendor": "BR25"}, "chip family 'BR25'")])
def test_wrong_radio_is_refused_before_anything_is_written(loader, kw, msg):
    fake = FakeRadio(**kw)
    with pytest.raises(h.H9Error, match=msg):
        r = open_radio(fake, loader)
        r.check_identity()
    assert bytes(fake.flash) == fake.original and not fake.erases and not fake.writes


# --- whole update ----------------------------------------------------------------------------
def test_full_update_writes_firmware_only_and_keeps_settings(fwfile, loader):
    fake = FakeRadio()
    fw = h.Firmware(fwfile(image()))
    r = open_radio(fake, loader)
    r.check_identity()
    backup = r.read(0, h.FLASH_SIZE)
    assert backup == fake.original
    h.do_flash(r, fw, backup)
    assert bytes(fake.flash[:h.FW_END]) == image()
    assert bytes(fake.flash[h.FW_END:]) == fake.original[h.FW_END:]          # VM, BTIF, EXIF, key_mac
    assert fake.touched_outside() == []
    assert fake.resets == 1
    assert not any(0x80000 <= a < 0x90000 for a, _ in fake.writes)          # erased stretch skipped


def test_a_bad_readback_is_rewritten_and_verified(fwfile, loader):
    fake = FakeRadio()
    fake.corrupt_once = {0x12345, 0xD9F00}
    r = open_radio(fake, loader)
    h.do_flash(r, h.Firmware(fwfile(image())), None)
    assert bytes(fake.flash[:h.FW_END]) == image()
    assert (0x12000, h.SECTOR) in fake.erases and (0xD9000, h.SECTOR) in fake.erases


def test_same_firmware_again_writes_nothing(fwfile, loader):
    fake = FakeRadio()
    fake.flash[:h.FW_END] = image()
    r = open_radio(fake, loader)
    h.do_flash(r, h.Firmware(fwfile(image())), r.read(0, h.FLASH_SIZE))
    assert not fake.erases and not fake.writes and fake.resets == 1


def test_cli_flash_end_to_end(fwfile, loader, tmp_path, monkeypatch, capsys):
    fake = FakeRadio()

    class Dev:
        def __init__(self, path):
            pass
        inquiry = fake.inquiry
        execute = fake.execute

        def close(self):
            pass

    monkeypatch.setattr(h, "Device", Dev)
    monkeypatch.setattr(h, "find_radio", lambda explicit=None: "/dev/sg9")
    monkeypatch.setattr(h, "_usb_ids", lambda p: (0x4C4A, 0x4123))
    monkeypatch.setenv("HOME", str(tmp_path))
    monkeypatch.setenv("USERPROFILE", str(tmp_path))
    monkeypatch.setenv("APPDATA", str(tmp_path / "AppData"))
    f = fwfile(image(5))
    assert h.main(["flash", f, "-y", "--loader", loader]) == 0
    out = capsys.readouterr().out
    assert "written and verified" in out and "4c4a:4123" in out
    backups = list((tmp_path / "h9-backups").iterdir())
    assert len(backups) == 1 and backups[0].read_bytes() == fake.original
    assert bytes(fake.flash[:h.FW_END]) == image(5) and fake.touched_outside() == []


def test_cli_refuses_a_wrong_radio_with_exit_code(fwfile, loader, monkeypatch, capsys):
    fake = FakeRadio(key=0x1111)

    class Dev:
        def __init__(self, path):
            pass
        inquiry = fake.inquiry
        execute = fake.execute

        def close(self):
            pass

    monkeypatch.setattr(h, "Device", Dev)
    monkeypatch.setattr(h, "find_radio", lambda explicit=None: "/dev/sg9")
    monkeypatch.setattr(h, "_usb_ids", lambda p: None)
    assert h.main(["flash", fwfile(image()), "-y", "--loader", loader]) == 2
    assert "Nothing was written" in capsys.readouterr().err
    assert not fake.erases and not fake.writes


# --- probe, a loader that's already running, progress reporting -------------------------------
def test_probe_asks_only_the_name():
    fake = FakeRadio()
    info = h.probe("/dev/sg9", dev=fake)
    assert info["vendor"] == "BR23" and info["chip_ok"] and "needs loader" in info["mode"]
    assert fake.mode == "uboot" and fake.loader_jumps == 0 and not fake.erases and not fake.writes
    txt = h.probe_text(info)
    assert "matches the TD-H9" in txt and "/dev/sg9" in txt
    assert not h.probe("/dev/sg9", dev=FakeRadio(vendor="BR25"))["chip_ok"]


def test_running_loader_is_not_uploaded_again(loader):
    fake = FakeRadio()
    open_radio(fake, loader)                    # like `h9flash info`
    assert fake.loader_jumps == 1 and fake.rom_rejects == 1
    open_radio(fake, loader)                    # then `h9flash flash` without a restart
    assert fake.loader_jumps == 1               # not uploaded over the running copy


def test_progress_and_log_callbacks(fwfile, loader):
    fake = FakeRadio()
    r = open_radio(fake, loader)
    stages, logs = {}, []
    h.do_flash(r, h.Firmware(fwfile(image())), None, log=logs.append,
               progress=lambda st, d, t: stages.__setitem__(st, (d, t)))
    assert stages["erasing"][0] == stages["erasing"][1]
    assert stages["writing"] == (h.FW_END, h.FW_END) and stages["checking"] == (h.FW_END, h.FW_END)
    assert any("written and verified" in l for l in logs)


# --- a USB stack that won't pass the loader's full transfer size (Windows, first radio test) -------
@pytest.mark.parametrize("reset", [False, True])
def test_refused_big_transfers_shrink_and_the_update_still_completes(fwfile, loader, reset):
    fake = FakeRadio(bufsize=4096)
    fake.max_xfer, fake.reset_on_fail = 512, reset
    log = []
    r = h.Radio(fake, log=log.append)
    r.open(loader)
    assert r.io_size == 512 and fake.failed_xfers == 9              # 4096, 2048, 1024: 3 tries each
    assert ("loading the flash loader again" in " ".join(log)) == reset
    r.check_identity()
    backup = h.do_backup(r, os.devnull, log=log.append, progress=lambda *a: None)
    assert backup == fake.original
    h.do_flash(r, h.Firmware(fwfile(image(9))), backup, log=log.append, progress=lambda *a: None)
    assert bytes(fake.flash[:h.FW_END]) == image(9) and fake.touched_outside() == []
    assert "written and verified" in " ".join(log) and fake.failed_xfers == 9


def test_a_write_failure_mid_update_is_retried_smaller(fwfile, loader):
    fake = FakeRadio(bufsize=4096)
    r = h.Radio(fake, log=lambda *a: None)
    r.open(loader)
    assert r.io_size == 4096
    backup = h.do_backup(r, os.devnull, log=lambda *a: None, progress=lambda *a: None)
    fake.max_xfer = 1024                                            # the USB stack changes its mind
    h.do_flash(r, h.Firmware(fwfile(image(4))), backup, log=lambda *a: None, progress=lambda *a: None)
    assert r.io_size == 1024 and bytes(fake.flash[:h.FW_END]) == image(4)


def test_gives_up_cleanly_when_nothing_gets_through(loader):
    fake = FakeRadio(bufsize=4096)
    fake.max_xfer = 32
    r = h.Radio(fake, log=lambda *a: None)
    with pytest.raises(h.H9Error, match="keeps failing"):
        r.open(loader)
    assert not fake.erases and not fake.writes


@pytest.mark.parametrize("reset", [False, True])
def test_random_failures_are_retried_without_shrinking(fwfile, loader, reset):
    """What the second Windows test showed: failures now and then, whatever the size."""
    fake = FakeRadio(bufsize=4096)
    fake.flaky_every, fake.reset_on_fail = 37, reset
    log = []
    r = h.Radio(fake, log=log.append)
    r.open(loader)
    r.check_identity()
    b1 = h.do_backup(r, os.devnull, log=log.append, progress=lambda *a: None)
    b2 = h.do_backup(r, os.devnull, log=log.append, progress=lambda *a: None)
    assert b1 == b2 == fake.original
    h.do_flash(r, h.Firmware(fwfile(image(6))), b1, log=log.append, progress=lambda *a: None)
    assert bytes(fake.flash[:h.FW_END]) == image(6) and fake.touched_outside() == []
    assert r.io_size == 4096 and fake.failed_xfers > 10 and r.failures == fake.failed_xfers
    assert any("transfer at 0x" in line and "retrying" in line for line in log)
