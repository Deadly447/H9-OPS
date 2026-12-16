"""The Windows side of h9flash: SCSI pass-through layouts, finding the radio among Windows disks,
and a whole update through WinScsiDevice.

Everywhere: a fake kernel32 reads the SCSI_PASS_THROUGH_DIRECT structure out of memory exactly as
Windows would and hands the command to test_h9flash's simulated radio.
On Windows only (the build machine): the same code talks to the machine's real disks, read-only.
"""
import ctypes
import os
import struct
import sys

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import test_h9flash as T  # noqa: E402  (FakeRadio, make_fw, image, loader fixture)
h = T.h
loader = T.loader
fwfile = T.fwfile


# --- layouts -----------------------------------------------------------------------------------
@pytest.mark.skipif(ctypes.sizeof(ctypes.c_void_p) != 8, reason="64-bit layout")
def test_pass_through_layout_matches_windows_x64():
    # ntddscsi.h on x64: sizeof(SCSI_PASS_THROUGH_DIRECT) == 0x38, and the offsets Windows reads
    S = h._SPTD
    assert ctypes.sizeof(S) == 56
    assert (S.ScsiStatus.offset, S.CdbLength.offset, S.SenseInfoLength.offset, S.DataIn.offset) == (2, 6, 7, 8)
    assert (S.DataTransferLength.offset, S.TimeOutValue.offset) == (12, 16)
    assert (S.DataBuffer.offset, S.SenseInfoOffset.offset, S.Cdb.offset) == (24, 32, 36)
    assert h._SPTDWithSense.Sense.offset == 60                 # Microsoft's spti sample: 56 + Filler
    assert ctypes.sizeof(h._StorageQuery) == 12


def descriptor(vendor, product, rev="1.00", bus=h.BUS_TYPE_USB, removable=True):
    """A STORAGE_DEVICE_DESCRIPTOR the way Windows fills one in."""
    strings = b""
    offs = []
    for t in (vendor, product, rev):
        offs.append(40 + len(strings))
        strings += t.encode() + b"\0"
    head = struct.pack("<II4BIIIIII", 1, 40 + len(strings), 0, 0, int(removable), 0,
                       offs[0], offs[1], offs[2], 0, bus, 0)
    return head + b"\0" * 4 + strings                    # RawDeviceProperties[1], padded


def test_storage_descriptor_is_read_right():
    d = h.parse_storage_descriptor(descriptor("BR23    ", "UBOOT1.00       ", "1.00"))
    assert d == {"type": 0, "removable": True, "vendor": "BR23", "product": "UBOOT1.00", "rev": "1.00",
                 "bus": h.BUS_TYPE_USB}
    assert h.parse_storage_descriptor(descriptor("ATA", "Samsung SSD", bus=11))["bus"] == 11


# --- a fake kernel32 -----------------------------------------------------------------------------
class FakeWin32:
    """Plays Windows: devices by path, CreateFile access rules, and DeviceIoControl that reads the
    caller's structures from memory."""

    def __init__(self, devices, radio=None, admin=True):
        self.devices = devices            # path -> descriptor bytes
        self.radio = radio                # FakeRadio behind the one that is the TD-H9
        self.admin = admin
        self.handles = {}
        self.calls = []

    def open(self, path, write, exclusive=False):
        if path not in self.devices:
            raise OSError(2, "The system cannot find the file specified", path)
        if write and not self.admin:
            raise PermissionError(13, "Access denied (run as administrator)", path)
        hnd = len(self.handles) + 100
        self.handles[hnd] = (path, write)
        return hnd

    def close(self, hnd):
        del self.handles[hnd]

    def ioctl(self, hnd, code, inbuf, outbuf):
        path, write = self.handles[hnd]
        if code == h.IOCTL_STORAGE_MCN_CONTROL:
            assert write and outbuf is None and inbuf.value == 1
            if getattr(self, "mcn_refused", False):
                raise OSError(87, "The parameter is incorrect")
            self.mcn_off = getattr(self, "mcn_off", 0) + 1
            return 0
        if code == h.IOCTL_STORAGE_QUERY_PROPERTY:
            d = self.devices[path]
            n = min(len(d), ctypes.sizeof(outbuf))
            ctypes.memmove(outbuf, d, n)
            return n
        assert code == h.IOCTL_SCSI_PASS_THROUGH_DIRECT and write, "pass-through needs a read/write handle"
        assert inbuf is outbuf                                     # in and out: the same structure
        p = inbuf.sptd
        assert p.Length == ctypes.sizeof(h._SPTD) and p.SenseInfoLength == 32
        assert p.SenseInfoOffset == h._SPTDWithSense.Sense.offset
        cdb = bytes(p.Cdb[:p.CdbLength])
        n = p.DataTransferLength
        if n:
            assert p.DataBuffer and p.DataBuffer % 4096 == 0, "data buffer must be aligned"
        self.calls.append((cdb[:2].hex(), p.DataIn, n, p.TimeOutValue))
        try:
            if p.DataIn == h.SCSI_DATA_OUT:
                self.radio.execute(cdb, data_out=ctypes.string_at(p.DataBuffer, n), timeout_ms=p.TimeOutValue * 1000)
            elif p.DataIn == h.SCSI_DATA_IN:
                if cdb[0] == 0x12:
                    v, pr, r = self.radio.inquiry()
                    data = b"\0" * 8 + v.ljust(8).encode() + pr.ljust(16).encode() + r.ljust(4).encode()
                else:
                    data = self.radio.execute(cdb, data_in_len=n, timeout_ms=p.TimeOutValue * 1000)
                ctypes.memmove(p.DataBuffer, data, len(data))
            else:
                self.radio.execute(cdb, timeout_ms=p.TimeOutValue * 1000)
            p.ScsiStatus = 0
        except h.H9Error:
            p.ScsiStatus = 2                                       # CHECK CONDITION
            inbuf.Sense[0], inbuf.Sense[2] = 0x70, 0x05            # ILLEGAL REQUEST
        return ctypes.sizeof(inbuf)


DISKS = {
    r"\\.\PhysicalDrive0": descriptor("ATA", "Samsung SSD 870", bus=11, removable=False),
    r"\\.\PhysicalDrive1": descriptor("SanDisk", "Cruzer Blade", bus=h.BUS_TYPE_USB),
    r"\\.\PhysicalDrive2": descriptor("Generic", "UDISK", bus=h.BUS_TYPE_USB),      # a cheap USB stick
    r"\\.\PhysicalDrive3": descriptor("BR23", "UBOOT1.00", bus=h.BUS_TYPE_USB),     # the radio
    r"\\.\CdRom0": descriptor("HL-DT-ST", "DVDRAM", bus=11),
}


def test_finds_only_the_radio_among_windows_disks():
    api = FakeWin32(DISKS)
    assert h._find_radio_windows(api) == r"\\.\PhysicalDrive3"
    assert not api.handles                                       # every query handle closed


def test_a_hard_disk_or_usb_stick_is_never_taken_for_the_radio():
    api = FakeWin32({k: v for k, v in DISKS.items() if "3" not in k})
    with pytest.raises(h.H9Error, match="no TD-H9 in update mode"):
        h._find_radio_windows(api)
    # "BR23" on a non-USB bus doesn't count either
    api = FakeWin32({r"\\.\PhysicalDrive0": descriptor("BR23", "UBOOT1.00", bus=11)})
    with pytest.raises(h.H9Error):
        h._find_radio_windows(api)


def test_two_radios_are_refused():
    two = dict(DISKS)
    two[r"\\.\PhysicalDrive4"] = descriptor("BR23", "DEVICE", bus=h.BUS_TYPE_USB)
    with pytest.raises(h.H9Error, match="more than one"):
        h._find_radio_windows(FakeWin32(two))


def test_without_administrator_it_says_so():
    with pytest.raises(PermissionError):
        h.WinScsiDevice(r"\\.\PhysicalDrive3", api=FakeWin32(DISKS, T.FakeRadio(), admin=False))


def test_rejected_command_raises_like_on_linux():
    dev = h.WinScsiDevice(r"\\.\PhysicalDrive3", api=FakeWin32(DISKS, T.FakeRadio()))
    with pytest.raises(h.H9Error, match="SCSI status 0x2"):
        dev.execute(h._cdb(0xFC0A), data_in_len=16, timeout_ms=3000)  # loader command to the ROM
    dev.close()


def test_whole_update_through_windows_pass_through(fwfile, loader, tmp_path):
    fake = T.FakeRadio()
    api = FakeWin32(DISKS, fake)
    dev = h.WinScsiDevice(h._find_radio_windows(api), api=api)
    assert dev.inquiry() == ("BR23", "UBOOT1.00", "1.00")
    r = h.Radio(dev, log=lambda *a: None)
    r.open(loader)
    r.check_identity()
    backup = h.do_backup(r, str(tmp_path / "b.bin"), log=lambda *a: None, progress=lambda *a: None)
    assert backup == fake.original
    fw = h.Firmware(fwfile(T.image(7)))
    h.do_flash(r, fw, backup, log=lambda *a: None, progress=lambda *a: None)
    dev.close()
    assert bytes(fake.flash[:h.FW_END]) == T.image(7)
    assert fake.touched_outside() == [] and fake.resets == 1 and fake.loader_jumps == 1
    dirs = {c[1] for c in api.calls}
    assert dirs == {h.SCSI_DATA_IN, h.SCSI_DATA_OUT}             # every command has data one way
    assert all(t >= 1 for *_, t in api.calls)                      # timeouts in whole seconds
    assert not api.handles


# --- real Windows (the build machine) -------------------------------------------------------------
win_only = pytest.mark.skipif(sys.platform != "win32", reason="needs Windows")


@win_only
def test_real_windows_disks_are_described_and_none_is_a_radio():
    seen = {p: h.win_describe(p) for p in h.WIN_CANDIDATES}
    disks = {p: d for p, d in seen.items() if d}
    assert disks, "Windows should show at least its system disk"
    for p, d in disks.items():
        print(p, d)
        assert d["product"] and 0 <= d["bus"] < 32
    assert not [p for p, d in disks.items() if h._win_is_radio(d)]
    with pytest.raises(h.H9Error, match="no TD-H9"):
        h.find_radio(None)


@win_only
def test_real_pass_through_inquiry_matches_what_windows_reports():
    """Real IOCTL_SCSI_PASS_THROUGH_DIRECT on the machine's first disk: INQUIRY (data in) and
    TEST UNIT READY (no data). Read-only; needs administrator, which build machines have."""
    if not h.is_admin():
        pytest.skip("needs administrator")
    path, d = next((p, d) for p, d in ((p, h.win_describe(p)) for p in h.WIN_CANDIDATES) if d)
    dev = h.WinScsiDevice(path)
    try:
        vendor, product, rev = dev.inquiry()
        print(path, d, (vendor, product, rev))
        # the reply came back through the pass-through buffer: real, printable INQUIRY text (NVMe
        # disks answer through Windows' SCSI translation, so it needn't match the descriptor)
        assert product and all(32 <= ord(c) < 127 for c in vendor + product + rev)
        try:
            dev.execute(b"\x00" * 6)                      # TEST UNIT READY
        except h.H9Error:
            pass                                          # "not ready" is a fine answer; it went through
    finally:
        dev.close()


def test_windows_refusing_4096_byte_reads_still_backs_up_and_updates(fwfile, loader, tmp_path):
    """The first real radio on Windows: Read Info worked, then a 4096-byte read failed with
    error 31. The same through the simulated Windows: it settles on a size that works."""
    fake = T.FakeRadio(bufsize=4096)
    fake.max_xfer, fake.reset_on_fail = 512, True
    api = FakeWin32(DISKS, fake)
    dev = h.WinScsiDevice(h._find_radio_windows(api), api=api)
    log = []
    r = h.Radio(dev, log=log.append)
    r.open(loader)
    assert r.io_size == 512 and any("31" in line for line in log)
    r.check_identity()
    backup = h.do_backup(r, str(tmp_path / "b.bin"), log=log.append, progress=lambda *a: None)
    assert backup == fake.original
    h.do_flash(r, h.Firmware(fwfile(T.image(8))), backup, log=log.append, progress=lambda *a: None)
    dev.close()
    assert bytes(fake.flash[:h.FW_END]) == T.image(8) and fake.touched_outside() == []


def test_windows_opens_the_radio_for_itself_and_stops_media_polling(loader):
    fake = T.FakeRadio()
    api = FakeWin32(DISKS, fake)
    dev = h.WinScsiDevice(r"\\.\PhysicalDrive3", api=api)
    log = []
    h.Radio(dev, log=log.append).open(loader)
    assert api.mcn_off == 1
    assert "USB disk: opened for the flasher only, Windows media polling off" in log
    dev.reopen()                                                  # after a failed transfer
    assert api.mcn_off == 2 and len(api.handles) == 1
    dev.close()


def test_media_polling_refused_is_not_reported_as_a_problem(loader):
    api = FakeWin32(DISKS, T.FakeRadio())
    api.mcn_refused = True                                        # what the real radio's disk said (87)
    dev = h.WinScsiDevice(r"\\.\PhysicalDrive3", api=api)
    log = []
    h.Radio(dev, log=log.append).open(loader)
    dev.close()
    assert "USB disk: opened for the flasher only" in log and not any("polling" in x for x in log)


def test_windows_random_failures_with_resets_still_complete(fwfile, loader, tmp_path):
    fake = T.FakeRadio(bufsize=4096)
    fake.flaky_every, fake.reset_on_fail = 23, True
    api = FakeWin32(DISKS, fake)
    dev = h.WinScsiDevice(h._find_radio_windows(api), api=api)
    r = h.Radio(dev, log=lambda *a: None)
    r.open(loader)
    backup = h.do_backup(r, str(tmp_path / "b.bin"), log=lambda *a: None, progress=lambda *a: None)
    assert backup == fake.original
    h.do_flash(r, h.Firmware(fwfile(T.image(3))), backup, log=lambda *a: None, progress=lambda *a: None)
    dev.close()
    assert bytes(fake.flash[:h.FW_END]) == T.image(3) and r.io_size == 4096 and fake.loader_jumps > 5
