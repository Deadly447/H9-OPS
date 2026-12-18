"""h9aprs against a simulated APRS chip in its update program, on a real pseudo-terminal (Linux)."""
import os
import struct
import sys
import threading
import time

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import h9aprs as A  # noqa: E402

needs_pty = pytest.mark.skipif(sys.platform == "win32", reason="pseudo-terminals are Linux/Mac")


@pytest.fixture(autouse=True)
def quick_settle(monkeypatch):
    monkeypatch.setattr(A, "SETTLE", 0.3)


def make_bin(size=17304, seed=1):
    """Looks like TIDRADIO's APRS .bin: an ARM vector table for a program at 0x08002000."""
    body = bytearray((i * 37 + seed) & 0xFF for i in range(size))
    body[0:16] = struct.pack("<4I", 0x20001A50, 0x080020D5, 0x08004907, 0x0800486D)
    return bytes(body)


@pytest.fixture
def binfile(tmp_path):
    def mk(data=None, name="APRS-1.0.15.bin"):
        p = tmp_path / name
        p.write_bytes(make_bin() if data is None else data)
        return str(p)
    return mk


class FakeChip(threading.Thread):
    """The APRS chip's update program, as TIDRADIO's tool talks to it: checks every frame (TID header,
    length, command 03, offset in order, checksum), keeps the data, answers 7 bytes; exit → 0x10."""

    def __init__(self, fd, silent_after=None, bad_exit=False, ignore=False, odd_at=None):
        super().__init__(daemon=True)
        self.odd_at = odd_at
        self.replied_at = None
        self.waits = []                 # time from each answer to the next frame's first byte
        self.fd, self.silent_after, self.bad_exit, self.ignore = fd, silent_after, bad_exit, ignore
        self.image = bytearray()
        self.frames = 0
        self.exited = False
        self.errors = []
        self.running = True

    def _read(self, n):
        out = b""
        while len(out) < n and self.running:
            try:
                out += os.read(self.fd, n - len(out))
            except OSError:
                self.running = False
        return out

    def run(self):
        os.write(self.fd, b"\x00junk")                          # left over in the port before we start
        while self.running:
            head = self._read(5)
            if self.replied_at is not None:
                self.waits.append(time.monotonic() - self.replied_at)
                self.replied_at = None
            if len(head) < 5:
                return
            if self.ignore:
                continue
            if head[:4] != b"TID\x00":
                self.errors.append(f"bad header {head.hex()}")
                return
            rest = self._read(head[4] + 1)
            body = head[3:] + rest[:-1]
            if sum(body) & 0xFF != rest[-1]:
                self.errors.append("bad checksum")
            if rest[0] == 0xFF:                                  # exit
                self.exited = True
                os.write(self.fd, b"TID\x00\x02" + bytes([0x11 if self.bad_exit else 0x10, 0x00]))
                continue
            if rest[0] != 0x03:
                self.errors.append(f"command {rest[0]:#x}")
            off = int.from_bytes(rest[1:5], "big")
            data = rest[5:-1]
            if off != len(self.image) or len(data) != head[4] - 5 or len(data) > A.BLOCK:
                self.errors.append(f"block at {off} out of order or wrong size")
            self.image += data
            self.frames += 1
            if self.silent_after is not None and self.frames > self.silent_after:
                continue
            code = 0x14 if self.frames == self.odd_at else 0x13
            os.write(self.fd, b"TID\x00\x02" + bytes([code, 0x00]))
            self.replied_at = time.monotonic()


def radio(**kw):
    import tty
    master, slave = os.openpty()
    tty.setraw(slave)                       # like a real serial line: no echo, no line editing
    chip = FakeChip(master, **kw)
    chip.start()
    return chip, os.ttyname(slave), slave


# --- the file ---------------------------------------------------------------------------------------
def test_a_real_looking_bin_passes(binfile):
    fw = A.AprsFirmware(binfile())
    assert fw.size == 17304 and fw.blocks == 136 and "checks OK" in fw.summary()


@pytest.mark.parametrize("data,msg", [
    (b"\x00" * 100, "too small"),
    (b"\xff" * (300 * 1024), "too big"),
    (struct.pack("<4I", 0x12345678, 0x080020D5, 0x08004907, 0x0800486D) + b"\0" * 9000, "stack"),
    (struct.pack("<4I", 0x20001A50, 0x08000101, 0x08004907, 0x0800486D) + b"\0" * 9000, "reset handler"),
    (struct.pack("<4I", 0x20001A50, 0x080020D4, 0x08004907, 0x0800486D) + b"\0" * 9000, "reset handler"),
])
def test_files_that_arent_aprs_firmware_are_refused(binfile, data, msg):
    with pytest.raises(A.AprsError, match=msg):
        A.AprsFirmware(binfile(data))


def test_a_main_firmware_file_is_refused(binfile):
    with pytest.raises(A.AprsError, match="main-firmware"):
        A.AprsFirmware(binfile(make_bin(), "TD-H9-V1.0.38.P2.4.fw"))


def test_frames_are_tidradios():
    # as Upgrade.exe's write(): TID 00 len 03 offset(BE) data checksum(sum from byte 3)
    assert A.frame(0x80, bytes(range(4))).hex() == "5449440009030000008000010203" + "92"
    assert A.EXIT == bytes([84, 73, 68, 0, 1, 255, 0])


# --- the update, over a pseudo-terminal ------------------------------------------------------------------
@needs_pty
def test_update_sends_every_block_and_finishes(binfile):
    chip, path, slave = radio()
    fw = A.AprsFirmware(binfile())
    port = A.SerialPort(path)
    log, prog = [], []
    A.flash(port, fw, log=log.append, progress=lambda d, t: prog.append((d, t)))
    port.close()
    os.close(slave)
    chip.join(2)
    assert not chip.errors and chip.exited and bytes(chip.image) == fw.data and chip.frames == 136
    assert prog[-1] == (136, 136) and "took the finish" in log[-2] and log[-1].startswith("done.")


@needs_pty
def test_not_in_update_mode_writes_nothing_and_says_so(binfile):
    chip, path, slave = radio(ignore=True)
    port = A.SerialPort(path)
    A.REPLY_TIMEOUT, saved = 0.3, A.REPLY_TIMEOUT
    try:
        with pytest.raises(A.AprsError, match="first block.*PTT \\+ 7.*Nothing was written"):
            A.flash(port, A.AprsFirmware(binfile()), log=lambda *a: None)
    finally:
        A.REPLY_TIMEOUT = saved
        port.close()
        os.close(slave)


@needs_pty
def test_radio_going_quiet_midway_is_reported(binfile):
    chip, path, slave = radio(silent_after=40)
    port = A.SerialPort(path)
    A.REPLY_TIMEOUT, saved = 0.3, A.REPLY_TIMEOUT
    try:
        with pytest.raises(A.AprsError, match="stopped answering at block 41 of 136"):
            A.flash(port, A.AprsFirmware(binfile()), log=lambda *a: None)
    finally:
        A.REPLY_TIMEOUT = saved
        port.close()
        os.close(slave)


@needs_pty
def test_an_exit_without_0x10_is_not_called_success(binfile):
    chip, path, slave = radio(bad_exit=True)
    port = A.SerialPort(path)
    try:
        with pytest.raises(A.AprsError, match="didn't confirm"):
            A.flash(port, A.AprsFirmware(binfile()), log=lambda *a: None)
    finally:
        port.close()
        os.close(slave)


@needs_pty
def test_stop_stops_between_blocks(binfile):
    chip, path, slave = radio()
    port = A.SerialPort(path)
    stop = threading.Event()

    def prog(d, t):
        if d == 10:
            stop.set()
    try:
        with pytest.raises(A.Stopped, match="PTT \\+ 7"):
            A.flash(port, A.AprsFirmware(binfile()), log=lambda *a: None, progress=prog, stop=stop)
    finally:
        port.close()
        os.close(slave)
    assert chip.frames == 10 and not chip.exited


@needs_pty
def test_it_pauses_after_each_answer_and_logs_odd_answers(binfile):
    chip, path, slave = radio(odd_at=5)
    port = A.SerialPort(path)
    log = []
    try:
        A.flash(port, A.AprsFirmware(binfile()), log=log.append, gap=0.03)
    finally:
        port.close()
        os.close(slave)
    chip.join(2)
    assert len(chip.waits) == 136 and min(chip.waits) >= 0.028      # 135 blocks + the exit
    text = "\n".join(log)
    assert "30 ms pause" in text and "block 5 (offset 0x0200): answer 54 49 44 00 02 14 00" in text
    assert "answer times: fastest" in text and text.count("answer 54") == 1


@needs_pty
def test_control_lines_go_like_windows(binfile, monkeypatch):
    """USB captures: Windows opens with RTS on/DTR off, then both on, and drops DTR on close."""
    import fcntl
    import termios
    seen = []
    real = fcntl.ioctl

    def ioctl(fd, req, arg=0, *rest):
        if req in (termios.TIOCMBIS, termios.TIOCMBIC):
            bit = struct.unpack("I", arg)[0]
            seen.append(("on" if req == termios.TIOCMBIS else "off",
                         {termios.TIOCM_RTS: "RTS", termios.TIOCM_DTR: "DTR"}[bit]))
            return arg
        return real(fd, req, arg, *rest)
    monkeypatch.setattr(fcntl, "ioctl", ioctl)
    chip, path, slave = radio()
    port = A.SerialPort(path)
    assert seen == [("on", "RTS"), ("off", "DTR"), ("on", "RTS"), ("on", "DTR")]
    A.flash(port, A.AprsFirmware(binfile()), log=lambda *a: None, gap=0)
    port.close()
    os.close(slave)
    assert seen[-2:] == [("on", "RTS"), ("off", "DTR")] and port.fd is None


@needs_pty
def test_port_stays_open_after_the_finish_then_dtr_goes_off(binfile, monkeypatch):
    """USB captures: the finish is answered at once; Windows keeps DTR on ~2 s before closing."""
    monkeypatch.setattr(A, "SETTLE", 1.0)
    chip, path, slave = radio()
    port = A.SerialPort(path)
    t = {}
    real_write = port.write

    def write(data):
        if data == A.EXIT:
            t["exit"] = time.monotonic()
        real_write(data)
    port.write = write
    log = []
    A.flash(port, A.AprsFirmware(binfile()), log=log.append, gap=0)
    assert time.monotonic() - t["exit"] >= 1.0 and port.fd is not None   # still open, DTR still on
    port.close()
    os.close(slave)
    assert "1 s to finish" in "\n".join(log)


# --- straight over USB (usbfs), as Windows' driver talks to the radio -------------------------------------
class FakeUsbRadio:
    """Stands in for the kernel's usbfs ioctls and the radio behind them: records every request,
    answers each block like the radio and the finish with 0x10."""

    def __init__(self, cdc_bound=True):
        import ctypes
        self.ctypes = ctypes
        self.events = []
        self.inbox = b""
        self.bound = {0: cdc_bound, 1: cdc_bound}
        self.claimed = set()
        self.image = bytearray()
        self.pending = bytearray()
        self.sizes = []

    def _mem(self, addr, n):
        return self.ctypes.string_at(addr, n)

    def ioctl(self, fd, req, arg=0, mutate=True):
        """Like fcntl.ioctl: an immutable bytes argument gets the buffer back, not the result."""
        res = self._ioctl(fd, req, bytes(arg) if isinstance(arg, (bytes, bytearray)) else arg)
        if isinstance(arg, bytes) or (isinstance(arg, bytearray) and not mutate):
            return bytes(arg)
        return res if isinstance(res, int) else 0

    def _ioctl(self, fd, req, arg=0):
        if req == A.USBDEVFS_IOCTL:
            intf, code, _ = struct.unpack(A._IOCTL_FMT, arg)
            if code == A.USBDEVFS_DISCONNECT:
                if not self.bound[intf]:
                    raise OSError(61, "No data available")
                self.bound[intf] = False
                self.events.append(("detach", intf))
            elif code == A.USBDEVFS_CONNECT:
                self.bound[intf] = True
                self.events.append(("attach", intf))
            return arg
        if req == A.USBDEVFS_CLAIMINTERFACE:
            i = struct.unpack("I", arg)[0]
            assert not self.bound[i], "claimed while cdc_acm still has it"
            self.claimed.add(i)
            self.events.append(("claim", i))
            return arg
        if req == A.USBDEVFS_RELEASEINTERFACE:
            i = struct.unpack("I", arg)[0]
            self.claimed.discard(i)
            self.events.append(("release", i))
            return arg
        if req == A.USBDEVFS_CONTROL:
            rt, rq, val, idx, ln, _, addr = struct.unpack(A._CTRL_FMT, arg)
            assert 0 in self.claimed
            data = self._mem(addr, ln) if ln else b""
            self.events.append(("ctrl", rt, rq, val, idx, data.hex()))
            return 0
        if req == A.USBDEVFS_BULK:
            ep, n, timeout, addr = struct.unpack(A._BULK_FMT, arg)
            assert 1 in self.claimed
            if ep == 0x04:
                assert n <= 64, f"a {n}-byte USB transfer (Windows' packets are at most 64)"
                self.sizes.append(n)
                self.pending += self._mem(addr, n)
                if len(self.pending) < 5 or len(self.pending) < self.pending[4] + 6:
                    return n
                f, self.pending = bytes(self.pending), bytearray()
                if f == A.EXIT:
                    self.inbox += b"TID\x00\x01\x10\x11"
                    self.events.append(("finish",))
                else:
                    assert sum(f[3:-1]) & 0xFF == f[-1]
                    assert int.from_bytes(f[6:10], "big") == len(self.image)
                    self.image += f[10:-1]
                    self.inbox += b"TID\x00\x01\x13\x14"
                return n
            assert ep == 0x84, f"polled endpoint {ep:#x}"
            if not self.inbox:
                time.sleep(min(timeout, 20) / 1000)
                raise OSError(110, "Connection timed out")
            k = min(n, len(self.inbox))
            self.ctypes.memmove(addr, self.inbox[:k], k)
            self.inbox = self.inbox[k:]
            return k
        raise AssertionError(f"unexpected ioctl {req:#x}")


@pytest.fixture
def usb_radio(monkeypatch, tmp_path):
    import fcntl
    r = FakeUsbRadio()
    monkeypatch.setattr(fcntl, "ioctl", r.ioctl)
    monkeypatch.setattr(A, "usb_node_for", lambda tty: ("/dev/bus/usb/001/083", 0, 1, 0x04, 0x84))
    node = tmp_path / "usbnode"
    node.write_bytes(b"")
    real_open = os.open
    monkeypatch.setattr(os, "open", lambda p, *a, **k: real_open(str(node), *a, **k) if p.startswith("/dev/bus/usb") else real_open(p, *a, **k))
    return r


@needs_pty
def test_usb_update_talks_like_windows(binfile, usb_radio):
    r = usb_radio
    fw = A.AprsFirmware(binfile())
    log = []
    port = A.open_port("/dev/ttyACM0", log=log.append)
    assert isinstance(port, A.UsbPort) and "directly over USB" in log[0]
    A.flash(port, fw, log=log.append, gap=0)
    port.close()
    assert bytes(r.image) == fw.data
    assert r.sizes[:3] == [64, 64, 11] and r.sizes[-1] == 7      # like Windows' packets
    ev = r.events
    # cdc_acm off both interfaces, then claimed
    assert ev[:4] == [("detach", 0), ("claim", 0), ("detach", 1), ("claim", 1)]
    ctrl = [e for e in ev if e[0] == "ctrl"]
    # Windows: RTS only, line coding 38400 8N1, then RTS + DTR; at the end RTS only (DTR off)
    assert ctrl[0] == ("ctrl", 0x21, 0x22, 2, 0, "")
    assert ctrl[1] == ("ctrl", 0x21, 0x20, 0, 0, "0096000000" + "0008")
    assert ctrl[2] == ("ctrl", 0x21, 0x22, 3, 0, "")
    assert ctrl[-1] == ("ctrl", 0x21, 0x22, 2, 0, "") and len(ctrl) == 4
    i_finish, i_dtr_off = ev.index(("finish",)), len(ev) - 1 - ev[::-1].index(ctrl[-1])
    assert i_finish < i_dtr_off
    # handed back to cdc_acm afterwards
    assert ev[-4:] == [("release", 1), ("attach", 1), ("release", 0), ("attach", 0)]
    assert r.bound == {0: True, 1: True} and not r.claimed


@needs_pty
def test_usb_without_cdc_bound_and_buffered_replies(binfile, usb_radio):
    r = usb_radio
    r.bound = {0: False, 1: False}                       # nothing to detach: fine
    port = A.UsbPort("/dev/ttyACM0")
    r.inbox = b"\x00junk"
    port.clear()
    assert port.read(7, 0.05) == b""
    r.inbox = b"TID\x00\x01\x13\x14TID\x00\x01"           # one and a half answers in one transfer
    assert port.read(7, 0.1) == b"TID\x00\x01\x13\x14" and port.read(7, 0.05) == b"TID\x00\x01"
    port.close()


@needs_pty
def test_pty_paths_still_use_the_serial_port():
    master, slave = os.openpty()
    try:
        p = A.open_port(os.ttyname(slave))
        assert isinstance(p, A.SerialPort)
        p.close()
    finally:
        os.close(master)
        os.close(slave)


def test_cli_flash_needs_experimental(binfile, capsys):
    assert A.main(["flash", binfile(), "--yes", "--port", "/dev/null"]) != 0
    assert "H9-APRS-Updater" in capsys.readouterr().err
