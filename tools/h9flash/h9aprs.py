#!/usr/bin/env python3
"""h9aprs: update the TD-H9's APRS chip (the APRS tab of H9 OPS Desktop). Linux.

    h9aprs check APRS-1.0.15.bin
    h9aprs ports
    h9aprs flash APRS-1.0.15.bin [--port /dev/ttyACM0]

The APRS side of the TD-H9 is its own small ARM microcontroller. It keeps an update program
(IAP bootloader) in its first 8 KB and its firmware after it, at 0x08002000: that's what
TIDRADIO's APRS-x.y.z.bin files hold. Holding PTT + 7 while turning the radio on starts that
update program, and the radio's USB-C port becomes a serial port (Linux: /dev/ttyACM0, the same
one as in normal mode).

The protocol is TIDRADIO's, read from their Windows updater (Upgrade.exe, "IAP升级"):
  serial 38400 8N1, DTR and RTS on; the input is cleared first;
  the file goes in 128-byte blocks, each:
      "TID" 00 | length (data + 5) | 03 | offset in the file (4 bytes, big endian) | data |
      checksum (sum of every byte from the 00 on, low 8 bits)
  and the radio answers each block with 7 bytes within 3 seconds;
  then the exit command "TID" 00 01 FF 00, answered with 7 bytes whose byte 5 is 0x10 (done).
There is no read-back in the protocol, so (like TIDRADIO's tool) only the replies are checked.
"""
from __future__ import annotations

import argparse
import glob
import hashlib
import os
import select
import struct
import sys
import time

BAUD = 38400
BLOCK = 128
REPLY_LEN = 7
REPLY_TIMEOUT = 3.0
GAP = 0.03                     # pause after each answer before the next block: the chip may still be
                               # writing the last one (TIDRADIO's Windows tool is this slow anyway)
SETTLE = 3.0                   # seconds to keep the port open (DTR on) after the finish
BLOCK_OK = 0x13                # what the chip answers a block with
EXIT = b"TID\x00\x01\xff\x00"
EXIT_OK = 0x10
APP_BASE = 0x08002000          # after the 8 KB update program
MIN_SIZE = 4 * 1024
MAX_SIZE = 248 * 1024          # far more than the chip holds; a .fw (~900 KB) is refused
JIELI_VID = 0x4C4A


class AprsError(Exception):
    """Something h9aprs can't go on with; the message says why."""


class Stopped(AprsError):
    pass


# --- the file -----------------------------------------------------------------------------------
class AprsFirmware:
    """A TIDRADIO APRS-x.y.z.bin, checked: a Cortex-M program built to run at 0x08002000."""

    def __init__(self, path: str):
        self.path = path
        try:
            with open(path, "rb") as f:
                self.data = f.read(MAX_SIZE + 1)
        except OSError as e:
            raise AprsError(f"can't read {path}: {e.strerror or e}")
        d = self.data
        if path.lower().endswith(".fw"):
            raise AprsError("that's a main-firmware .fw file: the APRS chip takes TIDRADIO's APRS-x.y.z.bin")
        if len(d) > MAX_SIZE:
            raise AprsError(f"{len(d) // 1024} KB or more is far too big for the APRS chip: not an APRS .bin")
        if len(d) < MIN_SIZE:
            raise AprsError(f"{len(d)} bytes is too small for APRS firmware")
        sp, reset, nmi, hardfault = struct.unpack_from("<4I", d, 0)
        end = APP_BASE + len(d)
        if not 0x20000000 <= sp <= 0x20040000:
            raise AprsError(f"doesn't start like ARM firmware (stack 0x{sp:08X}): not an APRS .bin")
        for name, v in (("reset", reset), ("NMI", nmi), ("fault", hardfault)):
            if not v & 1 or not APP_BASE <= (v & ~1) < end:
                raise AprsError(f"its {name} handler (0x{v:08X}) isn't inside a program at 0x{APP_BASE:08X}: "
                                "not built for the TD-H9's APRS chip")
        self.size = len(d)
        self.sha256 = hashlib.sha256(d).hexdigest()
        self.blocks = (len(d) + BLOCK - 1) // BLOCK
        self.reset = reset

    def summary(self) -> str:
        return (f"{os.path.basename(self.path)}: {self.size} bytes, {self.blocks} blocks, ARM program at "
                f"0x{APP_BASE:08X} (start 0x{self.reset & ~1:08X}), checks OK\n  sha256 {self.sha256}")


def frame(offset: int, chunk: bytes) -> bytes:
    body = b"\x00" + bytes([len(chunk) + 5, 0x03]) + offset.to_bytes(4, "big") + bytes(chunk)
    return b"TID" + body + bytes([sum(body) & 0xFF])


# --- the serial port (Linux) -------------------------------------------------------------------------
class SerialPort:
    """A raw 38400 8N1 serial port that handles DTR and RTS exactly as Windows does for TIDRADIO's tool
    (seen in USB captures of both): open with RTS on and DTR off, then DTR on; on close, DTR off.
    The DTR drop at the end matters: without it the radio stayed at "APRS Info: Querying..." even
    though every block had gone through, and a battery pull didn't fix it."""

    def __init__(self, path: str, baud: int = BAUD):
        import fcntl
        import termios
        self.path = path
        try:
            self.fd = os.open(path, os.O_RDWR | os.O_NOCTTY | os.O_NONBLOCK)
        except PermissionError:
            raise PermissionError(13, f"no permission for {path}: add yourself to the dialout group "
                                      "(sudo usermod -aG dialout $USER), then log out and back in", path)
        except OSError as e:
            raise AprsError(f"can't open {path}: {e.strerror}")
        try:
            a = termios.tcgetattr(self.fd)
            speed = getattr(termios, f"B{baud}")
            a[0] = 0                                                    # iflag: raw
            a[1] = 0                                                    # oflag
            a[2] = termios.CS8 | termios.CREAD | termios.CLOCAL         # 8N1
            a[3] = 0                                                    # lflag: no echo, not canonical
            a[4] = a[5] = speed
            a[6][termios.VMIN] = 0
            a[6][termios.VTIME] = 0
            termios.tcsetattr(self.fd, termios.TCSANOW, a)
            self._lines(rts=True, dtr=False)
            time.sleep(0.05)
            self._lines(rts=True, dtr=True)
        except Exception:
            os.close(self.fd)
            raise

    def clear(self) -> None:
        """Throw away anything already waiting (TIDRADIO's tool does too)."""
        import termios
        try:
            termios.tcflush(self.fd, termios.TCIFLUSH)
        except OSError:
            pass
        while self.read(256, 0.02):
            pass

    def write(self, data: bytes) -> None:
        view = memoryview(data)
        deadline = time.monotonic() + 5
        while view:
            try:
                n = os.write(self.fd, view)
                view = view[n:]
            except BlockingIOError:
                if time.monotonic() > deadline:
                    raise AprsError("the radio isn't taking data (serial write timed out)")
                select.select([], [self.fd], [], 0.1)

    def read(self, n: int, timeout: float) -> bytes:
        out = b""
        deadline = time.monotonic() + timeout
        while len(out) < n:
            left = deadline - time.monotonic()
            if left <= 0:
                break
            r, _, _ = select.select([self.fd], [], [], left)
            if not r:
                break
            try:
                chunk = os.read(self.fd, n - len(out))
            except BlockingIOError:
                continue
            if not chunk:
                break
            out += chunk
        return out

    def _lines(self, rts: bool, dtr: bool) -> None:
        """Set the RTS and DTR lines (a USB SET_CONTROL_LINE_STATE for the radio)."""
        import fcntl
        import termios
        for bit, on in ((termios.TIOCM_RTS, rts), (termios.TIOCM_DTR, dtr)):
            try:
                fcntl.ioctl(self.fd, termios.TIOCMBIS if on else termios.TIOCMBIC, struct.pack("I", bit))
            except OSError:
                pass                                                    # a pty (tests) has no lines

    def close(self) -> None:
        """DTR off, as Windows does when TIDRADIO's tool closes the port; the radio needs it."""
        if self.fd is not None:
            import termios
            try:
                termios.tcdrain(self.fd)
            except OSError:
                pass
            self._lines(rts=True, dtr=False)
            time.sleep(0.2)
            os.close(self.fd)
            self.fd = None


# --- direct USB (Linux usbfs) ----------------------------------------------------------------------------
# USB captures: Linux's cdc_acm driver polls the radio's notification endpoint (0x85) every few ms
# while the port is open, and every poll fails (-71). Windows polls it once. After a Linux update
# the radio stayed at "APRS Info: Querying..."; after a Windows one it didn't, with the same data.
# So on Linux we detach cdc_acm and speak to the two bulk endpoints ourselves, sending the same
# class requests Windows sends, and never touch 0x85.
def _ioc(d, nr, size):
    return (d << 30) | (size << 16) | (ord("U") << 8) | nr


_CTRL_FMT = "@BBHHHIP"           # struct usbdevfs_ctrltransfer (native layout, padding included)
_BULK_FMT = "@IIIP"              # struct usbdevfs_bulktransfer
_IOCTL_FMT = "@iiP"              # struct usbdevfs_ioctl
USBDEVFS_CONTROL = _ioc(3, 0, struct.calcsize(_CTRL_FMT))
USBDEVFS_BULK = _ioc(3, 2, struct.calcsize(_BULK_FMT))
USBDEVFS_CLAIMINTERFACE = _ioc(2, 15, 4)
USBDEVFS_RELEASEINTERFACE = _ioc(2, 16, 4)
USBDEVFS_IOCTL = _ioc(3, 18, struct.calcsize(_IOCTL_FMT))
USBDEVFS_DISCONNECT = (ord("U") << 8) | 22
USBDEVFS_CONNECT = (ord("U") << 8) | 23

USB_PACKET = 64                  # full-speed bulk packet size
CDC_SET_LINE_CODING = 0x20
CDC_SET_CONTROL_LINE_STATE = 0x22
LINE_CODING = struct.pack("<IBBB", BAUD, 0, 0, 8)              # 38400, 1 stop, no parity, 8 bits


def usb_node_for(tty: str):
    """(/dev/bus/usb/BBB/DDD, comm interface, data interface, out ep, in ep) for a ttyACM, or None."""
    try:
        intf = os.path.realpath(f"/sys/class/tty/{os.path.basename(tty)}/device")
        dev = os.path.dirname(intf)
        bus = int(open(os.path.join(dev, "busnum")).read())
        num = int(open(os.path.join(dev, "devnum")).read())
        comm = int(open(os.path.join(intf, "bInterfaceNumber")).read(), 16)
    except (OSError, ValueError):
        return None
    data = comm + 1
    eps = {}
    for e in glob.glob(os.path.join(dev, f"*:*.{data}", "ep_*")):
        try:
            addr = int(open(os.path.join(e, "bEndpointAddress")).read(), 16)
            kind = open(os.path.join(e, "type")).read().strip()
        except (OSError, ValueError):
            continue
        if kind == "Bulk":
            eps["in" if addr & 0x80 else "out"] = addr
    if "in" not in eps or "out" not in eps:
        return None
    return f"/dev/bus/usb/{bus:03d}/{num:03d}", comm, data, eps["out"], eps["in"]


class UsbPort:
    """The radio's serial link spoken straight over USB (usbfs), the way Windows' driver does it:
    SET_LINE_CODING 38400 8N1, control lines RTS then RTS+DTR, bulk data; at close RTS only (DTR
    off). The notification endpoint is never polled. cdc_acm is detached for the update and put
    back afterwards."""

    def __init__(self, tty: str):
        import fcntl
        self._ioctl = fcntl.ioctl
        info = usb_node_for(tty)
        if not info:
            raise AprsError(f"can't find the USB device behind {tty}")
        self.node, self.comm, self.data, self.ep_out, self.ep_in = info
        self.path = tty
        try:
            self.fd = os.open(self.node, os.O_RDWR)
        except PermissionError:
            raise PermissionError(13, f"no permission for {self.node} (the radio's USB device): run "
                                      "install.sh again, then unplug and replug the radio", self.node)
        except OSError as e:
            raise AprsError(f"can't open {self.node}: {e.strerror}")
        self.buf = b""
        self.claimed = []
        try:
            for i in (self.comm, self.data):
                self._detach(i)
                self._ioctl(self.fd, USBDEVFS_CLAIMINTERFACE, struct.pack("I", i))
                self.claimed.append(i)
            self._lines(rts=True, dtr=False)
            self._control(CDC_SET_LINE_CODING, 0, LINE_CODING)
            time.sleep(0.05)
            self._lines(rts=True, dtr=True)
        except Exception:
            self._release()
            os.close(self.fd)
            self.fd = None
            raise

    def _detach(self, intf):
        try:
            self._ioctl(self.fd, USBDEVFS_IOCTL, struct.pack(_IOCTL_FMT, intf, USBDEVFS_DISCONNECT, 0))
        except OSError as e:
            if e.errno != 61:                              # ENODATA: no driver bound, fine
                raise AprsError(f"can't take the radio's interface {intf} from the serial driver: {e.strerror}")

    def _control(self, request, value, data=b""):
        buf = ctypes_buffer(data)
        req = bytearray(struct.pack(_CTRL_FMT, 0x21, request, value, self.comm, len(data), 1000, buf.addr))
        self._ioctl(self.fd, USBDEVFS_CONTROL, req, True)

    def _lines(self, rts: bool, dtr: bool):
        self._control(CDC_SET_CONTROL_LINE_STATE, (2 if rts else 0) | (1 if dtr else 0))

    def _bulk(self, ep, data_or_len, timeout_ms):
        if isinstance(data_or_len, int):
            buf = ctypes_buffer(bytes(data_or_len))
            n = data_or_len
        else:
            buf = ctypes_buffer(data_or_len)
            n = len(data_or_len)
        req = bytearray(struct.pack(_BULK_FMT, ep, n, max(1, int(timeout_ms)), buf.addr))
        got = self._ioctl(self.fd, USBDEVFS_BULK, req, True)   # mutable buffer: returns the byte count
        if not isinstance(got, int) or not 0 <= got <= n:
            raise AprsError(f"USB transfer returned {got!r}")
        return buf.raw[:got]

    def clear(self) -> None:
        self.buf = b""
        while self.read(256, 0.02):
            pass

    def write(self, data: bytes) -> None:
        """In pieces of at most 64 bytes: the radio says its bulk packets can be 256 bytes, which a
        full-speed device can't have; Windows sends a 139-byte block as packets of 64 + 64 + 11,
        and separate transfers of those sizes give the radio exactly that, whatever the host does."""
        data = bytes(data)
        try:
            for i in range(0, len(data), USB_PACKET):
                self._bulk(self.ep_out, data[i:i + USB_PACKET], 3000)
        except OSError as e:
            raise AprsError(f"the radio isn't taking data (USB write: {e.strerror})")

    def read(self, n: int, timeout: float) -> bytes:
        end = time.monotonic() + timeout
        while len(self.buf) < n:
            left = end - time.monotonic()
            if left <= 0:
                break
            try:
                self.buf += self._bulk(self.ep_in, 512, left * 1000)
            except OSError as e:
                if e.errno == 110:                         # ETIMEDOUT
                    break
                raise AprsError(f"USB read from the radio failed: {e.strerror}")
        out, self.buf = self.buf[:n], self.buf[n:]
        return out

    def _release(self):
        for i in reversed(self.claimed):
            try:
                self._ioctl(self.fd, USBDEVFS_RELEASEINTERFACE, struct.pack("I", i))
            except OSError:
                pass
            try:                                           # give it back to cdc_acm
                self._ioctl(self.fd, USBDEVFS_IOCTL, struct.pack(_IOCTL_FMT, i, USBDEVFS_CONNECT, 0))
            except OSError:
                pass
        self.claimed = []

    def close(self) -> None:
        """DTR off (RTS stays on), as Windows does when the updater closes the port."""
        if self.fd is None:
            return
        try:
            self._lines(rts=True, dtr=False)
        except OSError:
            pass                                           # the radio may already be rebooting
        self._release()
        os.close(self.fd)
        self.fd = None


class ctypes_buffer:
    """A C buffer holding bytes, with its address, for usbfs ioctls."""

    def __init__(self, data: bytes):
        import ctypes
        self._b = ctypes.create_string_buffer(bytes(data), max(1, len(data)))
        self.addr = ctypes.addressof(self._b)

    @property
    def raw(self) -> bytes:
        return self._b.raw


# --- Windows serial port (kernel32) ------------------------------------------------------------------------
# Updates from Windows work (TIDRADIO's tool and H9-APRS-Updater, both .NET SerialPort on Windows'
# usbser driver). This opens the COM port the way .NET's SerialPort does: SetupComm 4096/2048,
# a DCB with 38400 8N1, DTR and RTS enabled, binary; then the input is cleared and the port read
# by polling what has arrived (as H9-APRS-Updater does, every 5 ms). Closing turns DTR off.
import ctypes as _ct


class _DCB(_ct.Structure):
    _fields_ = [("DCBlength", _ct.c_uint32), ("BaudRate", _ct.c_uint32),
                ("fBinary", _ct.c_uint32, 1), ("fParity", _ct.c_uint32, 1),
                ("fOutxCtsFlow", _ct.c_uint32, 1), ("fOutxDsrFlow", _ct.c_uint32, 1),
                ("fDtrControl", _ct.c_uint32, 2), ("fDsrSensitivity", _ct.c_uint32, 1),
                ("fTXContinueOnXoff", _ct.c_uint32, 1), ("fOutX", _ct.c_uint32, 1),
                ("fInX", _ct.c_uint32, 1), ("fErrorChar", _ct.c_uint32, 1), ("fNull", _ct.c_uint32, 1),
                ("fRtsControl", _ct.c_uint32, 2), ("fAbortOnError", _ct.c_uint32, 1),
                ("fDummy2", _ct.c_uint32, 17),
                ("wReserved", _ct.c_uint16), ("XonLim", _ct.c_uint16), ("XoffLim", _ct.c_uint16),
                ("ByteSize", _ct.c_uint8), ("Parity", _ct.c_uint8), ("StopBits", _ct.c_uint8),
                ("XonChar", _ct.c_char), ("XoffChar", _ct.c_char), ("ErrorChar", _ct.c_char),
                ("EofChar", _ct.c_char), ("EvtChar", _ct.c_char), ("wReserved1", _ct.c_uint16)]


class _COMMTIMEOUTS(_ct.Structure):
    _fields_ = [("ReadIntervalTimeout", _ct.c_uint32), ("ReadTotalTimeoutMultiplier", _ct.c_uint32),
                ("ReadTotalTimeoutConstant", _ct.c_uint32), ("WriteTotalTimeoutMultiplier", _ct.c_uint32),
                ("WriteTotalTimeoutConstant", _ct.c_uint32)]


class _COMSTAT(_ct.Structure):
    _fields_ = [("flags", _ct.c_uint32), ("cbInQue", _ct.c_uint32), ("cbOutQue", _ct.c_uint32)]


_GENERIC_RW = 0xC0000000
_OPEN_EXISTING = 3
_INVALID = _ct.c_void_p(-1).value
_PURGE_RX = 0x0008 | 0x0002          # PURGE_RXCLEAR | PURGE_RXABORT
_PURGE_TX = 0x0004 | 0x0001          # PURGE_TXCLEAR | PURGE_TXABORT
_SETRTS, _CLRRTS, _SETDTR, _CLRDTR = 3, 4, 5, 6
_MAXDWORD = 0xFFFFFFFF


def _last_error(kernel=None) -> int:
    if kernel is not None and hasattr(kernel, "last_error"):
        return kernel.last_error
    return getattr(_ct, "get_last_error", lambda: 0)()


def _kernel32():
    k = _ct.WinDLL("kernel32", use_last_error=True)
    k.CreateFileW.restype = _ct.c_void_p
    k.CreateFileW.argtypes = [_ct.c_wchar_p, _ct.c_uint32, _ct.c_uint32, _ct.c_void_p, _ct.c_uint32,
                              _ct.c_uint32, _ct.c_void_p]
    for name in ("CloseHandle", "GetCommState", "SetCommState", "SetupComm", "SetCommTimeouts",
                 "PurgeComm", "EscapeCommFunction", "ClearCommError", "ReadFile", "WriteFile"):
        getattr(k, name).restype = _ct.c_int
    return k


class WinSerialPort:
    """A COM port opened like .NET's SerialPort(port, 38400, None, 8, One) with DtrEnable and
    RtsEnable: what the working Windows updaters use."""

    def __init__(self, name: str, baud: int = BAUD, kernel=None):
        self.k = kernel or _kernel32()
        self.path = name
        dev = name if name.startswith("\\\\.\\") else "\\\\.\\" + name
        h = self.k.CreateFileW(dev, _GENERIC_RW, 0, None, _OPEN_EXISTING, 0, None)
        if h is None or h == _INVALID:
            err = _last_error(kernel)
            if err == 5:
                raise AprsError(f"{name} is in use by another program (close it, or CHIRP, and try again)")
            if err == 2:
                raise AprsError(f"{name} isn't there any more: is the radio still plugged in?")
            raise AprsError(f"can't open {name} (Windows error {err})")
        h = _ct.c_void_p(h)                    # a HANDLE is pointer-sized: never pass it as a C int
        self.h = h
        try:
            self._ok(self.k.SetupComm(h, 4096, 2048), "SetupComm")
            dcb = _DCB()
            dcb.DCBlength = _ct.sizeof(_DCB)
            self._ok(self.k.GetCommState(h, _ct.byref(dcb)), "GetCommState")
            dcb.BaudRate = baud
            dcb.ByteSize, dcb.Parity, dcb.StopBits = 8, 0, 0          # 8N1
            dcb.fBinary, dcb.fParity = 1, 0
            dcb.fOutxCtsFlow = dcb.fOutxDsrFlow = dcb.fDsrSensitivity = 0
            dcb.fOutX = dcb.fInX = dcb.fNull = dcb.fErrorChar = dcb.fAbortOnError = 0
            dcb.fDtrControl = 1                                        # DTR_CONTROL_ENABLE
            dcb.fRtsControl = 1                                        # RTS_CONTROL_ENABLE
            self._ok(self.k.SetCommState(h, _ct.byref(dcb)), "SetCommState")
            t = _COMMTIMEOUTS(_MAXDWORD, 0, 0, 0, 3000)                # reads return at once
            self._ok(self.k.SetCommTimeouts(h, _ct.byref(t)), "SetCommTimeouts")
        except Exception:
            self.k.CloseHandle(h)
            self.h = None
            raise

    def _ok(self, r, what):
        if not r:
            raise AprsError(f"{self.path}: {what} failed (Windows error {_last_error(self.k)})")

    def _waiting(self) -> int:
        errs, st = _ct.c_uint32(0), _COMSTAT()
        self._ok(self.k.ClearCommError(self.h, _ct.byref(errs), _ct.byref(st)), "ClearCommError")
        return st.cbInQue

    def clear(self) -> None:
        self.k.PurgeComm(self.h, _PURGE_RX | _PURGE_TX)

    def write(self, data: bytes) -> None:
        data = bytes(data)
        done = _ct.c_uint32(0)
        if not self.k.WriteFile(self.h, data, len(data), _ct.byref(done), None) or done.value != len(data):
            raise AprsError(f"the radio isn't taking data ({self.path}: wrote {done.value} of {len(data)} bytes)")

    def read(self, n: int, timeout: float) -> bytes:
        """Wait until n bytes have arrived (polling every 5 ms, like H9-APRS-Updater) or time out."""
        end = time.monotonic() + timeout
        while self._waiting() < n and time.monotonic() < end:
            time.sleep(0.005)
        want = min(n, self._waiting())
        if not want:
            return b""
        buf = _ct.create_string_buffer(want)
        got = _ct.c_uint32(0)
        self._ok(self.k.ReadFile(self.h, buf, want, _ct.byref(got), None), "ReadFile")
        return buf.raw[:got.value]

    def close(self) -> None:
        """DTR off (RTS stays on), as the USB captures show for the Windows updater."""
        if self.h is None:
            return
        self.k.EscapeCommFunction(self.h, _CLRDTR)
        self.k.CloseHandle(self.h)
        self.h = None


def _windows_ports():
    """[(COM name, label, is TD-H9)] for the serial ports Windows has now."""
    import winreg
    names = []
    try:
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"HARDWARE\DEVICEMAP\SERIALCOMM") as k:
            i = 0
            while True:
                try:
                    names.append(winreg.EnumValue(k, i)[1])
                except OSError:
                    break
                i += 1
    except OSError:
        return []
    radio = set()
    base = r"SYSTEM\CurrentControlSet\Enum\USB"
    try:
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, base) as usb:
            i = 0
            while True:
                try:
                    dev = winreg.EnumKey(usb, i)
                except OSError:
                    break
                i += 1
                if not dev.upper().startswith(f"VID_{JIELI_VID:04X}&"):
                    continue
                with winreg.OpenKey(usb, dev) as d:
                    j = 0
                    while True:
                        try:
                            inst = winreg.EnumKey(d, j)
                        except OSError:
                            break
                        j += 1
                        try:
                            with winreg.OpenKey(d, inst + r"\Device Parameters") as dp:
                                radio.add(str(winreg.QueryValueEx(dp, "PortName")[0]).upper())
                        except OSError:
                            pass
    except OSError:
        pass
    key = lambda c: (int(c[3:]) if c.upper().startswith("COM") and c[3:].isdigit() else 999)
    out = []
    for c in sorted(set(names), key=key):
        is_radio = c.upper() in radio
        out.append((c, f"{c}  (TD-H9)" if is_radio else c, is_radio))
    return out


def open_port(path: str, log=None):
    """The radio's link: on Windows its COM port; on Linux straight over USB when possible (a ttyACM),
    else the serial port."""
    if sys.platform == "win32":
        return WinSerialPort(path)
    if path.startswith("/dev/ttyACM") and usb_node_for(path):
        port = UsbPort(path)
        if log:
            log(f"talking to the radio directly over USB ({port.node}), not through the serial driver")
        return port
    return SerialPort(path)


def _usb_ids(tty: str):
    """VID:PID behind /dev/ttyACMn or /dev/ttyUSBn, from sysfs."""
    try:
        p = os.path.realpath(f"/sys/class/tty/{os.path.basename(tty)}/device")
    except OSError:
        return None
    while p and p != "/":
        try:
            with open(os.path.join(p, "idVendor")) as f:
                vid = int(f.read(), 16)
            with open(os.path.join(p, "idProduct")) as f:
                pid = int(f.read(), 16)
            return vid, pid
        except OSError:
            p = os.path.dirname(p)
    return None


def find_ports() -> list[tuple[str, str]]:
    """Serial ports that could be the radio, the TD-H9's (JieLi USB) first: [(path, label)]."""
    if sys.platform == "win32":
        ports = _windows_ports()
        ports.sort(key=lambda p: not p[2])
        return [(p, l) for p, l, _ in ports]
    ports = []
    for path in sorted(glob.glob("/dev/ttyACM*") + glob.glob("/dev/ttyUSB*")):
        ids = _usb_ids(path)
        label = path + (f"  (USB {ids[0]:04x}:{ids[1]:04x}{', TD-H9' if ids[0] == JIELI_VID else ''})" if ids else "")
        ports.append((path, label, bool(ids and ids[0] == JIELI_VID)))
    ports.sort(key=lambda p: not p[2])
    return [(p, l) for p, l, _ in ports]


# --- the update ---------------------------------------------------------------------------------------
def flash(port, fw: AprsFirmware, log=print, progress=None, stop=None, gap=None) -> None:
    """Send fw block by block over an open port (SerialPort or anything with clear/write/read)."""
    progress = progress or (lambda *a: None)
    gap = GAP if gap is None else gap
    port.clear()
    log(f"sending {fw.blocks} blocks of up to {BLOCK} bytes, {gap * 1000:.0f} ms pause after each answer")
    first = None
    times = []
    for i in range(fw.blocks):
        if stop is not None and stop.is_set():
            raise Stopped("stopped before the end: the APRS chip has part of the new firmware. "
                          "Put the radio in APRS update mode again (PTT + 7) and run the update again.")
        off = i * BLOCK
        t0 = time.monotonic()
        port.write(frame(off, fw.data[off:off + BLOCK]))
        r = port.read(REPLY_LEN, REPLY_TIMEOUT)
        times.append(time.monotonic() - t0)
        if len(r) != REPLY_LEN:
            if i == 0:
                raise AprsError("the radio didn't answer the first block: is it in APRS update mode? Turn it "
                                "off, hold PTT + 7 and turn it on, then try again. Nothing was written.")
            raise AprsError(f"the radio stopped answering at block {i + 1} of {fw.blocks} "
                            f"(got {r.hex() or 'nothing'}). Put it in APRS update mode again (PTT + 7) and "
                            "run the update again.")
        if first is None:
            first = r
            log(f"  the radio answers each block ({r.hex(' ')})")
        if r != first or r[5] != BLOCK_OK:
            log(f"  block {i + 1} (offset 0x{off:04X}): answer {r.hex(' ')} after {times[-1] * 1000:.0f} ms")
        progress(i + 1, fw.blocks)
        if gap:
            time.sleep(gap)
    ms = sorted(t * 1000 for t in times)
    log(f"  answer times: fastest {ms[0]:.0f} ms, typical {ms[len(ms) // 2]:.0f} ms, slowest {ms[-1]:.0f} ms "
        f"(block {times.index(max(times)) + 1})")
    port.write(EXIT)
    r = port.read(REPLY_LEN, REPLY_TIMEOUT)
    if len(r) != REPLY_LEN or r[5] != EXIT_OK:
        raise AprsError(f"everything was sent, but the radio didn't confirm the update "
                        f"(answer {r.hex(' ') or 'none'}). Run it again in APRS update mode (PTT + 7).")
    # The radio's main firmware answers the finish at once (0.1 ms in USB captures: before the APRS
    # chip could have), then finishes with the chip. Windows keeps the port open about 2 s before
    # dropping DTR; dropping it at once or never left the radio at "APRS Info: Querying...".
    log(f"the radio took the finish; giving it {SETTLE:.0f} s to finish with the APRS chip…")
    end = time.monotonic() + SETTLE
    while time.monotonic() < end:
        extra = port.read(64, min(0.2, max(0.0, end - time.monotonic())))
        if extra:
            log(f"  the radio sent: {extra.hex(' ')}")
    log("done. Turn the radio off and on, then check Menu → Radio Info → APRS Info.")


# --- command line ----------------------------------------------------------------------------------------
def main(argv=None) -> int:
    ap = argparse.ArgumentParser(prog="h9aprs", description="Update the TD-H9's APRS chip (Linux).")
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("check", help="check an APRS .bin (nothing is sent)")
    p.add_argument("file")
    sub.add_parser("ports", help="list serial ports")
    p = sub.add_parser("flash", help="update the APRS chip (radio in APRS update mode: PTT + 7)")
    p.add_argument("file")
    p.add_argument("--port", help="serial port (default: the TD-H9's)")
    p.add_argument("--yes", action="store_true", help="don't ask")
    p.add_argument("--gap", type=float, default=GAP * 1000, help="ms to pause after each answer (default %(default)g)")
    p.add_argument("--experimental", action="store_true",
                   help="required: updates from Linux have left the radio at APRS Info: Querying...")
    a = ap.parse_args(argv)
    try:
        if a.cmd == "ports":
            for _, label in find_ports():
                print(label)
            return 0
        fw = AprsFirmware(a.file)
        print(fw.summary())
        if a.cmd == "check":
            return 0
        if not a.experimental:
            raise AprsError("updating from Linux is off for now: it left the radio at \"APRS Info: Querying...\" "
                            "(the same file from Windows is fine). Use H9-APRS-Updater on Windows, or add "
                            "--experimental if you're testing and can recover the radio from Windows.")
        ports = find_ports()
        path = a.port or (ports[0][0] if ports else None)
        if not path:
            raise AprsError("no serial port: is the radio plugged in, in APRS update mode (PTT + 7)?")
        if not a.yes and input(f"Radio in APRS update mode (PTT + 7) on {path}? Update it [y/N] ").lower() != "y":
            return 1
        port = open_port(path, log=print)
        try:
            flash(port, fw, gap=a.gap / 1000, progress=lambda d, t: print(f"\r  {d}/{t}", end="", flush=True) if d < t else print())
        finally:
            port.close()
        return 0
    except (AprsError, PermissionError) as e:
        print(f"h9aprs: {e}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
