#!/usr/bin/env python3
"""h9flash: update the TD-H9's main firmware from Linux or Windows (H9 OPS Firmware Flasher).

    h9flash check FILE.fw            check a firmware file (no radio needed)
    h9flash probe                    ask the radio its name, nothing else (no loader, no flash access)
    h9flash info                     identify the radio in update mode (writes nothing to flash)
    h9flash backup OUT.bin           read the radio's whole 1 MiB flash into a file
    h9flash flash FILE.fw            back up, then write the firmware and restart the radio
    h9flash get-loader               download the BR23 flash loader h9flash needs
    h9flash-gui                      the same in a window

Update mode: radio off, USB-C cable in, hold PTT + 3 while turning it on.

Only the main MCU (JieLi AC695X / BR23). Not the APRS chip.

What it writes: only `flash.bin` from the .fw file, at flash 0x000000-0x0D9FFF. It never
touches 0x0DA000 and up (channels and settings, Bluetooth info, the radio's key/MAC), never
erases the whole chip, and never writes the chip key. Before writing it saves the whole flash
to ~/h9-backups/, checks the radio's chip key is the one the firmware is built for (0xF181),
and after writing it reads everything back and compares.

Protocol: JieLi's USB "UBOOT" mass-storage commands, sent with SG_IO on Linux and with SCSI
pass-through (IOCTL_SCSI_PASS_THROUGH_DIRECT) on Windows. The command layouts, the MengLi key
decoding and the SG_IO wrapper follow kagaimiq's jl-uboot-tool (MIT licence,
https://github.com/kagaimiq/jl-uboot-tool). The .fw container: a 64-byte header and 80-byte entry
records, both JieLi-ENC encrypted with key 0xF181, each entry CRC16-checked (see Firmware).
"""
from __future__ import annotations

import argparse
import ctypes
import datetime as dt
import glob
import hashlib
import os
import struct
import sys
import time
import urllib.request

IS_WINDOWS = sys.platform == "win32"
if not IS_WINDOWS:
    import fcntl

VERSION = "0.4.3"
APP_NAME = "H9 OPS Firmware Flasher"

# --- the TD-H9 -----------------------------------------------------------------------------
CHIP_NAME = "AC695X"            # in the .fw header
CHIP_FAMILY = "BR23"            # what the radio reports over USB (INQUIRY vendor)
CHIP_KEY = 0xF181               # the key TD-H9 firmware is encrypted for
FW_KEY = 0xF181                 # key of the .fw container header and entry table
FLASH_SIZE = 0x100000           # 1 MiB
FW_END = 0x0DA000               # flash.bin covers 0x000000 .. FW_END-1; settings (VM) start here
SECTOR = 0x1000
BLOCK = 0x10000
JL_VID = 0x4C4A                 # "JL"

# BR23 RAM loader (from jl-uboot-tool, pinned commit), uploaded when the radio is in the ROM's
# UBOOT1.00 mode. Stored MengLi-encrypted, which is what BR23's UBOOT1.00 expects: sent as-is.
LOADER_URL = ("https://raw.githubusercontent.com/kagaimiq/jl-uboot-tool/"
              "adb3f18889e88ac512ce0a3c4d8cc3d3cb30696a/data/loaderblobs/usb/br23loader.bin")
LOADER_SHA256 = "7384429e33ee1f340fbffe46aa928a0099c163e1374a40f6f9f27468a6f16ddf"
LOADER_ADDR = 0x12000
LOADER_BLOCK = 512
LOADER_ARG = 0x0001             # target SPI NOR, default clock, default SPI mode
if IS_WINDOWS:
    _DATA = os.environ.get("LOCALAPPDATA") or os.path.expanduser(r"~\AppData\Local")
else:
    _DATA = os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share")
LOADER_PATH = os.path.join(_DATA, "h9flash", "br23loader.bin")


class H9Error(Exception):
    """Something h9flash refuses to go on with; the message says why and what to do."""


# --- checksums and ciphers -------------------------------------------------------------------
def crc16(data: bytes, crc: int = 0) -> int:
    """CRC16-CCITT, XModem variant (poly 0x1021, init 0)."""
    for b in data:
        crc ^= b << 8
        for _ in range(8):
            crc = ((crc << 1) ^ 0x1021) & 0xFFFF if crc & 0x8000 else (crc << 1) & 0xFFFF
    return crc


def jl_enc(data: bytes, key: int) -> bytes:
    """JieLi "ENC" CRC16-LFSR XOR stream. Symmetric."""
    out = bytearray(data)
    for i in range(len(out)):
        out[i] ^= key & 0xFF
        key = ((key << 1) ^ (0x1021 if key & 0x8000 else 0)) & 0xFFFF
    return bytes(out)


_MENGLI = "孟黎我爱你，玉林".encode("gb2312")


def mengli(data: bytes, key: int = 0xFFFFFFFF) -> bytes:
    """JieLi "CrcDecode" (MengLi) cipher. Symmetric. Used to decode the chip key reply."""
    out = bytearray(data)
    c = crc16((key >> 16).to_bytes(2, "little"), key & 0xFFFF)
    for i in range(len(out)):
        c = crc16(_MENGLI[i % len(_MENGLI):i % len(_MENGLI) + 1], c)
        out[i] ^= c & 0xFF
    return bytes(out)


# --- the .fw file --------------------------------------------------------------------------
class Firmware:
    """A TD-H9 .fw update file. Only the container is opened; the firmware itself stays as it is
    (it's written to the radio already encrypted, the way the radio runs it)."""

    def __init__(self, path: str):
        self.path = path
        self.raw = open(path, "rb").read()
        self.entries: dict[str, dict] = {}
        self.chip = ""
        self._parse()

    def _parse(self) -> None:
        img = self.raw
        name = os.path.basename(self.path)
        if len(img) < 0x40:
            raise H9Error(f"{name}: too short to be a .fw file")
        h = jl_enc(img[:0x40], FW_KEY)
        hcrc, _lcrc, total, count, _unk, data_at = struct.unpack_from("<HHIHHI", h)
        if crc16(h[2:]) != hcrc:
            raise H9Error(f"{name}: not a TD-H9 .fw file (header check failed)")
        self.chip = h[16:32].split(b"\0")[0].decode("latin-1")
        if self.chip != CHIP_NAME:
            raise H9Error(f"{name}: firmware for chip {self.chip!r}, the TD-H9 is {CHIP_NAME}")
        if total != len(img):
            raise H9Error(f"{name}: file is {len(img)} bytes, its header says {total}: incomplete or damaged")
        if not 1 <= count <= 16 or 0x40 + count * 0x50 > data_at:
            raise H9Error(f"{name}: damaged entry table")
        for i in range(count):
            e = jl_enc(img[0x40 + i * 0x50:0x90 + i * 0x50], FW_KEY)
            typ, _r, idx, crc = struct.unpack_from("<BBHH", e)
            off, size, alloc = struct.unpack_from("<III", e, 8)
            ename = e[0x40:0x50].split(b"\0")[0].decode("latin-1")
            span = max(size, alloc)
            if off + span > len(img):
                raise H9Error(f"{name}: entry {ename!r} runs past the end of the file")
            if crc16(img[off:off + span]) != crc:
                raise H9Error(f"{name}: entry {ename!r} is damaged (checksum mismatch)")
            self.entries[ename] = {"type": typ, "index": idx, "offset": off, "size": size,
                                   "alloc": alloc, "crc": crc}
        fb = self.entries.get("flash.bin")
        if not fb:
            raise H9Error(f"{name}: no flash.bin inside: not a TD-H9 main firmware file")
        if fb["size"] != FW_END:
            raise H9Error(f"{name}: flash.bin is 0x{fb['size']:X} bytes, a TD-H9 firmware is "
                          f"0x{FW_END:X}: refusing (it could overwrite your settings)")

    @property
    def flash_bin(self) -> bytes:
        fb = self.entries["flash.bin"]
        return self.raw[fb["offset"]:fb["offset"] + fb["size"]]

    def summary(self) -> str:
        fb = self.entries["flash.bin"]
        lines = [f"{os.path.basename(self.path)}: {len(self.raw)} bytes, chip {self.chip}, checks OK",
                 f"  flash.bin 0x{fb['size']:X} bytes -> flash 0x000000-0x{FW_END - 1:06X}",
                 f"  sha256 {hashlib.sha256(self.raw).hexdigest()}"]
        others = [n for n in self.entries if n != "flash.bin"]
        if others:
            lines.append("  also inside (not written to the radio): " + ", ".join(others))
        return "\n".join(lines)


# --- SCSI generic I/O (Linux) ----------------------------------------------------------------
class _SgIoHdr(ctypes.Structure):
    _fields_ = [("interface_id", ctypes.c_int), ("dxfer_direction", ctypes.c_int),
                ("cmd_len", ctypes.c_ubyte), ("mx_sb_len", ctypes.c_ubyte),
                ("iovec_count", ctypes.c_short), ("dxfer_len", ctypes.c_uint),
                ("dxferp", ctypes.c_void_p), ("cmdp", ctypes.c_void_p), ("sbp", ctypes.c_void_p),
                ("timeout", ctypes.c_uint), ("flags", ctypes.c_uint), ("pack_id", ctypes.c_int),
                ("usr_ptr", ctypes.c_void_p), ("status", ctypes.c_ubyte),
                ("masked_status", ctypes.c_ubyte), ("msg_status", ctypes.c_ubyte),
                ("sb_len_wr", ctypes.c_ubyte), ("host_status", ctypes.c_ushort),
                ("driver_status", ctypes.c_ushort), ("resid", ctypes.c_int),
                ("duration", ctypes.c_uint), ("info", ctypes.c_uint)]


class SgDevice:
    """One /dev/sgN, spoken to with the SG_IO ioctl."""
    SG_IO = 0x2285

    def __init__(self, path: str):
        self.path = path
        self.fd = os.open(path, os.O_RDWR)

    def close(self) -> None:
        os.close(self.fd)

    def execute(self, cdb: bytes, data_out: bytes | None = None, data_in_len: int = 0,
                timeout_ms: int = 10000) -> bytes:
        h = _SgIoHdr()
        h.interface_id = ord("S")
        h.timeout = timeout_ms
        sense = ctypes.create_string_buffer(32)
        h.mx_sb_len, h.sbp = 32, ctypes.cast(sense, ctypes.c_void_p)
        cmd = ctypes.create_string_buffer(bytes(cdb), len(cdb))
        h.cmd_len, h.cmdp = len(cdb), ctypes.cast(cmd, ctypes.c_void_p)
        buf = None
        if data_out:
            buf = ctypes.create_string_buffer(bytes(data_out), len(data_out))
            h.dxfer_direction, h.dxfer_len = -2, len(data_out)          # to device
        elif data_in_len:
            buf = ctypes.create_string_buffer(data_in_len)
            h.dxfer_direction, h.dxfer_len = -3, data_in_len            # from device
        else:
            h.dxfer_direction = -1
        if buf is not None:
            h.dxferp = ctypes.cast(buf, ctypes.c_void_p)
        fcntl.ioctl(self.fd, self.SG_IO, h)
        if h.info & 1:
            raise H9Error(f"the radio rejected command {bytes(cdb[:2]).hex()} "
                          f"(host {h.host_status:#x}, driver {h.driver_status:#x}, "
                          f"sense {sense.raw[:h.sb_len_wr].hex()})")
        return bytes(buf.raw[:data_in_len]) if data_in_len else b""

    def inquiry(self) -> tuple[str, str, str]:
        d = self.execute(b"\x12\x00\x00\x00\x24\x00", data_in_len=36)
        return (d[8:16].decode("latin-1").strip(), d[16:32].decode("latin-1").strip(),
                d[32:36].decode("latin-1").strip())


# --- SCSI pass-through (Windows) -------------------------------------------------------------
# Defined on every system so the layouts can be tested anywhere; only used on Windows.
IOCTL_SCSI_PASS_THROUGH_DIRECT = 0x4D014
IOCTL_STORAGE_QUERY_PROPERTY = 0x2D1400
IOCTL_STORAGE_MCN_CONTROL = 0x2D0944      # media change notification on/off for one disk
BUS_TYPE_USB = 7
SCSI_DATA_OUT, SCSI_DATA_IN, SCSI_DATA_NONE = 0, 1, 2


class _SPTD(ctypes.Structure):
    """SCSI_PASS_THROUGH_DIRECT (ntddscsi.h). ULONG is 32 bits on Windows: c_uint32, not c_ulong."""
    _fields_ = [("Length", ctypes.c_uint16), ("ScsiStatus", ctypes.c_uint8), ("PathId", ctypes.c_uint8),
                ("TargetId", ctypes.c_uint8), ("Lun", ctypes.c_uint8), ("CdbLength", ctypes.c_uint8),
                ("SenseInfoLength", ctypes.c_uint8), ("DataIn", ctypes.c_uint8),
                ("DataTransferLength", ctypes.c_uint32), ("TimeOutValue", ctypes.c_uint32),
                ("DataBuffer", ctypes.c_void_p), ("SenseInfoOffset", ctypes.c_uint32),
                ("Cdb", ctypes.c_uint8 * 16)]


class _SPTDWithSense(ctypes.Structure):
    """SCSI_PASS_THROUGH_DIRECT_WITH_BUFFER from Microsoft's spti sample."""
    _fields_ = [("sptd", _SPTD), ("Filler", ctypes.c_uint32), ("Sense", ctypes.c_uint8 * 32)]


def _aligned_buffer(n: int, align: int = 4096):
    """A zeroed buffer at an address aligned for any adapter's AlignmentMask: (owner, address)."""
    raw = ctypes.create_string_buffer(n + align)
    addr = ctypes.addressof(raw)
    return raw, addr + (-addr % align)


def parse_storage_descriptor(d: bytes) -> dict:
    """STORAGE_DEVICE_DESCRIPTOR: vendor/product/revision (from the device's INQUIRY) and bus type."""
    if len(d) < 32:
        raise ValueError("short storage descriptor")

    def text(off):
        if not off or off >= len(d):
            return ""
        return d[off:d.index(b"\0", off) if b"\0" in d[off:] else len(d)].decode("latin-1").strip()
    vend, prod, rev = struct.unpack_from("<III", d, 12)
    return {"type": d[8], "removable": bool(d[10]), "vendor": text(vend), "product": text(prod),
            "rev": text(rev), "bus": struct.unpack_from("<I", d, 28)[0]}


class _Win32:
    """The few kernel32 calls h9flash needs. Tests swap in a fake with the same methods."""

    GENERIC_READ, GENERIC_WRITE = 0x80000000, 0x40000000
    SHARE_RW = 0x1 | 0x2
    OPEN_EXISTING = 3
    INVALID = ctypes.c_void_p(-1).value

    def __init__(self):
        from ctypes import wintypes as w
        k = ctypes.WinDLL("kernel32", use_last_error=True)
        k.CreateFileW.argtypes = [w.LPCWSTR, w.DWORD, w.DWORD, ctypes.c_void_p, w.DWORD, w.DWORD, w.HANDLE]
        k.CreateFileW.restype = w.HANDLE
        k.DeviceIoControl.argtypes = [w.HANDLE, w.DWORD, ctypes.c_void_p, w.DWORD, ctypes.c_void_p,
                                      w.DWORD, ctypes.POINTER(w.DWORD), ctypes.c_void_p]
        k.DeviceIoControl.restype = w.BOOL
        k.CloseHandle.argtypes = [w.HANDLE]
        k.CloseHandle.restype = w.BOOL
        self.k, self.w = k, w

    def open(self, path: str, write: bool, exclusive: bool = False):
        access = (self.GENERIC_READ | self.GENERIC_WRITE) if write else 0
        h = self.k.CreateFileW(path, access, 0 if exclusive else self.SHARE_RW, None, self.OPEN_EXISTING, 0, None)
        if h is None or h == self.INVALID:
            err = ctypes.get_last_error()
            if err == 5:                                   # ERROR_ACCESS_DENIED
                raise PermissionError(13, "Access denied (run as administrator)", path)
            raise OSError(err, ctypes.FormatError(err).strip(), path)
        return h

    def ioctl(self, h, code: int, inbuf, outbuf) -> int:
        n = self.w.DWORD(0)
        ok = self.k.DeviceIoControl(h, code, ctypes.byref(inbuf) if inbuf is not None else None,
                                    ctypes.sizeof(inbuf) if inbuf is not None else 0,
                                    ctypes.byref(outbuf) if outbuf is not None else None,
                                    ctypes.sizeof(outbuf) if outbuf is not None else 0, ctypes.byref(n), None)
        if not ok:
            err = ctypes.get_last_error()
            raise OSError(err, ctypes.FormatError(err).strip())
        return n.value

    def close(self, h) -> None:
        self.k.CloseHandle(h)


_win_api = None


def win_api():
    global _win_api
    if _win_api is None:
        _win_api = _Win32()
    return _win_api


class WinScsiDevice:
    """One \\\\.\\PhysicalDriveN (or CdRomN), spoken to with IOCTL_SCSI_PASS_THROUGH_DIRECT.
    Same interface as SgDevice. Needs administrator rights, like any raw disk access."""

    def __init__(self, path: str, api=None):
        self.path = path
        self.api = api or win_api()
        self.notes: list[str] = []
        self.h = self._open(path)

    def _open(self, path: str):
        """Read/write, and if possible with no one else allowed in (Explorer, AutoPlay, antivirus
        scans); then switch off Windows' media polling on this disk while it's open. Windows pokes
        every new USB disk with its own commands, and those, landing between the flasher's, made
        the radio's loader fail transfers at random (first Windows test)."""
        try:
            h = self.api.open(path, write=True, exclusive=True)
            self.notes.append("opened for the flasher only")
        except PermissionError:
            raise
        except OSError:                              # something else has it open: share it
            h = self.api.open(path, write=True)
            self.notes.append("opened shared (another program has the radio's disk open)")
        try:
            self.api.ioctl(h, IOCTL_STORAGE_MCN_CONTROL, ctypes.c_uint8(1), None)
            self.notes.append("Windows media polling off")
        except OSError:
            pass                                     # not offered for the radio's disk: fine
        return h

    def reopen(self) -> None:
        """After a failed transfer: a fresh handle (the old one may be stuck after Windows reset the
        device), finding the radio again if Windows gave it a new disk number."""
        self.close()
        time.sleep(0.5)
        try:
            self.h = self._open(self.path)
        except OSError:
            self.path = _find_radio_windows(self.api)
            self.h = self._open(self.path)

    def close(self) -> None:
        if self.h is not None:
            try:
                self.api.close(self.h)
            except OSError:
                pass
            self.h = None

    def execute(self, cdb: bytes, data_out: bytes | None = None, data_in_len: int = 0,
                timeout_ms: int = 10000) -> bytes:
        n = len(data_out) if data_out else data_in_len
        owner, addr = _aligned_buffer(max(n, 1))
        if data_out:
            ctypes.memmove(addr, bytes(data_out), n)
        s = _SPTDWithSense()
        p = s.sptd
        p.Length = ctypes.sizeof(_SPTD)
        p.CdbLength = len(cdb)
        p.SenseInfoLength = len(s.Sense)
        p.DataIn = SCSI_DATA_OUT if data_out else SCSI_DATA_IN if data_in_len else SCSI_DATA_NONE
        p.DataTransferLength = n
        p.TimeOutValue = max(1, -(-timeout_ms // 1000))       # seconds, rounded up
        p.DataBuffer = addr if n else None
        p.SenseInfoOffset = _SPTDWithSense.Sense.offset
        ctypes.memmove(p.Cdb, bytes(cdb), len(cdb))
        self.api.ioctl(self.h, IOCTL_SCSI_PASS_THROUGH_DIRECT, s, s)
        if p.ScsiStatus != 0:
            raise H9Error(f"the radio rejected command {bytes(cdb[:2]).hex()} "
                          f"(SCSI status {p.ScsiStatus:#x}, sense {bytes(s.Sense[:18]).hex()})")
        data = ctypes.string_at(addr, data_in_len) if data_in_len else b""
        del owner
        return data

    def inquiry(self) -> tuple[str, str, str]:
        d = self.execute(b"\x12\x00\x00\x00\x24\x00", data_in_len=36)
        return (d[8:16].decode("latin-1").strip(), d[16:32].decode("latin-1").strip(),
                d[32:36].decode("latin-1").strip())


class _StorageQuery(ctypes.Structure):
    _fields_ = [("PropertyId", ctypes.c_uint32), ("QueryType", ctypes.c_uint32),
                ("AdditionalParameters", ctypes.c_uint8 * 4)]


def win_describe(path: str, api=None) -> dict | None:
    """Vendor, product and bus of a Windows disk, without opening it for I/O (no admin needed).
    None if there is no such device."""
    api = api or win_api()
    try:
        h = api.open(path, write=False)
    except OSError:
        return None
    try:
        out = ctypes.create_string_buffer(1024)
        n = api.ioctl(h, IOCTL_STORAGE_QUERY_PROPERTY, _StorageQuery(), out)
        return parse_storage_descriptor(out.raw[:n])
    except (OSError, ValueError):
        return None
    finally:
        api.close(h)


WIN_CANDIDATES = [rf"\\.\PhysicalDrive{i}" for i in range(32)] + [rf"\\.\CdRom{i}" for i in range(8)]


def _win_is_radio(d: dict) -> bool:
    """Only USB devices, and only ones that call themselves the JieLi BR23 or its UBOOT loader:
    never a hard disk, never an ordinary USB stick."""
    return d["bus"] == BUS_TYPE_USB and (d["vendor"].upper() == CHIP_FAMILY or d["product"].startswith("UBOOT"))


def _find_radio_windows(api=None) -> str:
    found = []
    for path in WIN_CANDIDATES:
        d = win_describe(path, api)
        if d and _win_is_radio(d):
            found.append(path)
    if not found:
        raise H9Error("no TD-H9 in update mode found.\n  - is the radio in update mode? (off, cable in, "
                      "hold PTT + 3 while turning it on)\n  - plug it straight into the PC, not through a hub"
                      "\n  - Device Manager should list a disk drive called BR23 UBOOT")
    if len(found) > 1:
        raise H9Error("more than one JieLi device connected: " + ", ".join(found)
                      + "\n  unplug the others")
    return found[0]


def is_admin() -> bool:
    if not IS_WINDOWS:
        return True
    try:
        return bool(ctypes.windll.shell32.IsUserAnAdmin())
    except (AttributeError, OSError):
        return False


def _usb_ids(sg: str) -> tuple[int, int] | None:
    """VID:PID of the USB device behind /dev/sgN, from sysfs (Linux only)."""
    if IS_WINDOWS or not sg.startswith("/dev/"):
        return None
    p = os.path.realpath(f"/sys/class/scsi_generic/{os.path.basename(sg)}/device")
    while p and p != "/":
        try:
            return (int(open(os.path.join(p, "idVendor")).read(), 16),
                    int(open(os.path.join(p, "idProduct")).read(), 16))
        except OSError:
            p = os.path.dirname(p)
    return None


def find_radio(explicit: str | None = None) -> str:
    """The /dev/sgN (Linux) or \\\\.\\PhysicalDriveN (Windows) of a TD-H9 in update mode."""
    if explicit:
        return explicit
    if IS_WINDOWS:
        return _find_radio_windows()
    found = []
    for sg in sorted(glob.glob("/dev/sg*")):
        base = f"/sys/class/scsi_generic/{os.path.basename(sg)}/device"
        try:
            model = open(f"{base}/model").read().strip()
        except OSError:
            model = ""
        ids = _usb_ids(sg)
        if (ids and ids[0] == JL_VID) or model.startswith(("UBOOT", "DEVICE", "UDISK")):
            found.append(sg)
    if not found:
        hints = []
        if not glob.glob("/dev/sg*"):
            hints.append("no /dev/sg* devices at all: run `sudo modprobe sg`")
        hints.append("is the radio in update mode? (off, cable in, hold PTT + 3 while turning it on)")
        hints.append("`lsusb` should list a 4c4a:xxxx device")
        raise H9Error("no TD-H9 in update mode found.\n  - " + "\n  - ".join(hints))
    if len(found) > 1:
        raise H9Error("more than one JieLi device connected: " + ", ".join(found)
                      + "\n  unplug the others, or pick one with --device /dev/sgN")
    return found[0]


def probe(path: str, dev=None) -> dict:
    """The gentlest look at the radio: sysfs plus one SCSI INQUIRY. No loader, no flash access."""
    info = {"device": path, "usb": _usb_ids(path), "disk": None}
    base = f"/sys/class/scsi_generic/{os.path.basename(path)}/device"
    disks = glob.glob(f"{base}/block/*")
    if disks:
        info["disk"] = "/dev/" + os.path.basename(disks[0])
    own = dev is None
    dev = dev or Device(path)
    try:
        info["vendor"], info["product"], info["rev"] = dev.inquiry()
    finally:
        if own:
            dev.close()
    info["chip_ok"] = info["vendor"].upper() == CHIP_FAMILY
    info["mode"] = ("ROM, needs loader" if info["product"].startswith("UBOOT1")
                    else "flash commands ready" if info["product"].startswith(("UBOOT", "DEVICE"))
                    else "unknown")
    return info


def usb_text(ids) -> str:
    if ids:
        return f"{ids[0]:04x}:{ids[1]:04x}"
    return "not shown on Windows" if IS_WINDOWS else "?"


def probe_text(info: dict) -> str:
    usb = usb_text(info.get("usb"))
    lines = [f"device   {info['device']}" + (f" (disk {info['disk']})" if info.get("disk") else ""),
             f"USB ID   {usb}",
             f"reports  {info['vendor']} / {info['product']} / {info['rev']}",
             f"mode     {info['mode']}",
             "chip     " + (f"{CHIP_FAMILY}: matches the TD-H9" if info["chip_ok"]
                            else f"{info['vendor']!r}: NOT the TD-H9's {CHIP_FAMILY}")]
    return "\n".join(lines)


# --- JieLi UBOOT / loader protocol -----------------------------------------------------------
def _cdb(op: int, args: bytes = b"") -> bytes:
    c = op.to_bytes(2, "big") + args
    return c + b"\xff" * (16 - len(c))


class Radio:
    """A TD-H9 in update mode, ready for flash commands once open() has run."""

    def __init__(self, dev, log=print):
        self.dev = dev
        self.log = log
        self.vendor = self.product = self.rev = ""
        self.io_size = 256
        self.key = None
        self.flash_id = None
        self.loader_path = None
        self.fail_streak = 0
        self.failures = 0

    # raw commands
    def _cmd(self, op: int, args: bytes = b"", timeout_ms: int = 10000) -> bytes:
        r = self.dev.execute(_cdb(op, args), data_in_len=16, timeout_ms=timeout_ms)
        if int.from_bytes(r[:2], "big") != op:
            raise H9Error(f"unexpected reply to command {op:04X}: {r.hex()}")
        return r[2:]

    def _out(self, op: int, args: bytes, data: bytes, timeout_ms: int = 10000) -> None:
        self.dev.execute(_cdb(op, args), data_out=data, timeout_ms=timeout_ms)

    def _in(self, op: int, args: bytes, n: int) -> bytes:
        return self.dev.execute(_cdb(op, args), data_in_len=n)

    @staticmethod
    def _a(addr: int, size: int | None = None, crc: int | None = None) -> bytes:
        b = addr.to_bytes(4, "big")
        if size is not None:
            b += size.to_bytes(2, "big")
        if crc is not None:
            b += b"\x00" + crc.to_bytes(2, "little")
        return b

    # memory (UBOOT1.00 and loader)
    def mem_write(self, addr: int, data: bytes) -> None:
        self._out(0xFB06, self._a(addr, len(data), crc16(data)), data)

    def mem_jump(self, addr: int, arg: int) -> None:
        self._cmd(0xFB08, self._a(addr) + arg.to_bytes(2, "big"), timeout_ms=15000)

    # loader
    def chip_key(self) -> int:
        r = self._cmd(0xFC09, (0xAC6900).to_bytes(4, "big"))
        return int.from_bytes(mengli(r[4:6][::-1]), "little")

    def online_device(self) -> tuple[int, int]:
        r = self._cmd(0xFC0A)
        return r[0], int.from_bytes(r[2:6], "little")

    def usb_buffer_size(self) -> int:
        return int.from_bytes(self._cmd(0xFC14)[:4], "big")

    def erase_block(self, addr: int) -> None:
        if addr % BLOCK:
            raise H9Error(f"block erase at unaligned 0x{addr:06X}")
        self._guard(addr, BLOCK)
        self._cmd(0xFB00, self._a(addr), timeout_ms=20000)

    def erase_sector(self, addr: int) -> None:
        if addr % SECTOR:
            raise H9Error(f"sector erase at unaligned 0x{addr:06X}")
        self._guard(addr, SECTOR)
        self._cmd(0xFB01, self._a(addr), timeout_ms=10000)

    def flash_write(self, addr: int, data: bytes) -> None:
        self._guard(addr, len(data))
        self._out(0xFB04, self._a(addr, len(data), crc16(data)), data)

    def flash_read(self, addr: int, n: int) -> bytes:
        return self._in(0xFD05, self._a(addr, n), n)

    def run_app(self) -> None:
        try:
            self._cmd(0xFC0C, (1).to_bytes(4, "big"), timeout_ms=3000)
        except (H9Error, OSError):
            pass                      # it may restart before it answers

    @staticmethod
    def _guard(addr: int, n: int) -> None:
        """The one rule nothing gets past: firmware area only."""
        if addr < 0 or n <= 0 or addr + n > FW_END:
            raise H9Error(f"refusing to change flash 0x{addr:06X}+0x{n:X}: outside the firmware area "
                          f"(0x000000-0x{FW_END - 1:06X})")

    # session
    def open(self, loader_path: str | None = None) -> None:
        self.loader_path = loader_path or LOADER_PATH
        self.vendor, self.product, self.rev = self.dev.inquiry()
        self.log(f"radio: {self.vendor} {self.product} {self.rev}")
        if self.vendor.upper() != CHIP_FAMILY:
            raise H9Error(f"the device reports chip family {self.vendor!r}, the TD-H9 is {CHIP_FAMILY}. "
                          "Is this the right device? Nothing was written.")
        if self.product.startswith("UBOOT1") and not self._loader_running():
            self._upload_loader()
        try:
            n = max(64, min(self.usb_buffer_size(), 4096))
        except (H9Error, OSError):
            n = 256
        self.io_size = 1 << (n.bit_length() - 1)      # a power of two, so chunks never cross a sector
        self.key = self.chip_key()
        dtype, self.flash_id = self.online_device()
        self.log(f"chip key 0x{self.key:04X}, flash ID 0x{self.flash_id:08X} "
                 f"({self.flash_size() // 1024} KiB), I/O size {self.io_size}")
        notes = getattr(self.dev, "notes", None)
        if notes:
            self.log("USB disk: " + ", ".join(dict.fromkeys(notes)))
        # One read at the full size now, so a size this computer's USB stack won't pass is found
        # before anything is backed up or written.
        n = self.io_size
        self.read(0, n)
        if self.io_size != n:
            self.log(f"I/O size {self.io_size} on this computer")

    def _upload_loader(self) -> None:
        blob = load_loader(self.loader_path)
        self.log(f"uploading the BR23 flash loader ({len(blob)} bytes, RAM only)")
        for i in range(0, len(blob), LOADER_BLOCK):
            self.mem_write(LOADER_ADDR + i, blob[i:i + LOADER_BLOCK])
        self.mem_jump(LOADER_ADDR, LOADER_ARG)
        time.sleep(0.2)

    RETRIES = 3          # the same size fails this many times in a row before it's halved

    def _retry(self, err: Exception, addr: int) -> None:
        """A transfer failed: reconnect, make sure the loader still runs (a USB reset puts the chip
        back in its ROM update mode), and try again; the size is halved only if it keeps failing."""
        self.failures += 1
        self.fail_streak += 1
        if self.fail_streak >= self.RETRIES:
            if self.io_size <= 64:
                raise H9Error(f"the radio keeps failing transfers ({err}). Unplug it, put it in update mode "
                              "again (off, PTT + 3) and retry. If it was writing, run the update again.")
            self.io_size //= 2
            self.fail_streak = 0
            self.log(f"transfers at 0x{addr:06X} kept failing ({err}); now {self.io_size} bytes at a time")
        else:
            self.log(f"transfer at 0x{addr:06X} ({self.io_size} bytes) failed ({err}); retrying")
        reopen = getattr(self.dev, "reopen", None)
        if reopen:
            try:
                reopen()
            except OSError as e:
                raise H9Error(f"lost the radio ({e}). Unplug it, put it in update mode again and retry. "
                              "If it was writing, run the update again.")
        if not self._loader_running(quiet=True):
            self.log("the radio went back to its ROM update mode: loading the flash loader again (RAM only)")
            self._upload_loader()
    def _loader_running(self, quiet: bool = False) -> bool:
        """True if a loader is already running (e.g. `info` ran earlier and the radio wasn't
        restarted). The ROM rejects loader commands; uploading the loader again over a running
        copy would crash it."""
        try:
            self.dev.execute(_cdb(0xFC0A), data_in_len=16, timeout_ms=3000)
        except (H9Error, OSError):
            return False
        if not quiet:
            self.log("the flash loader is already running (no new upload)")
        return True

    def flash_size(self) -> int:
        """From the JEDEC ID (manufacturer, type, capacity): the capacity byte is log2(size).
        Anything else gives 0, which check_identity refuses."""
        if self.flash_id is None:
            return 0
        cap = self.flash_id & 0xFF
        return 1 << cap if 16 <= cap <= 28 else 0

    def check_identity(self) -> None:
        if self.key != CHIP_KEY:
            raise H9Error(f"this radio's chip key is 0x{self.key:04X}; TD-H9 firmware is built for "
                          f"0x{CHIP_KEY:04X}. It would not run. Nothing was written.")
        if self.flash_size() != FLASH_SIZE:
            raise H9Error(f"flash reports {self.flash_size()} bytes (ID 0x{self.flash_id:08X}); "
                          f"the TD-H9 has {FLASH_SIZE}. Nothing was written.")

    # whole operations
    def read(self, start: int, n: int, progress=None) -> bytes:
        out = bytearray()
        addr = start
        while addr < start + n:
            k = min(self.io_size, start + n - addr)
            try:
                out += self.flash_read(addr, k)
            except (H9Error, OSError) as e:
                self._retry(e, addr)
                continue
            self.fail_streak = 0
            addr += k
            if progress:
                progress(addr - start, n)
        return bytes(out)

    def write(self, start: int, data: bytes, progress=None) -> None:
        """Write already-erased flash in io_size pieces (all-0xFF pieces are skipped: erased flash
        already reads 0xFF). A failed piece is written again in smaller pieces; writing the same
        bytes twice is harmless on NOR flash, and everything is read back and compared after."""
        a = 0
        while a < len(data):
            chunk = data[a:a + self.io_size]
            if chunk.count(0xFF) != len(chunk):
                try:
                    self.flash_write(start + a, chunk)
                except (H9Error, OSError) as e:
                    self._retry(e, start + a)
                    continue
                self.fail_streak = 0
            a += len(chunk)
            if progress:
                progress(a, len(data))


def erase_plan(start: int, end: int) -> list[tuple[int, int]]:
    """(address, size) erases covering start..end-1: 64K blocks where a whole block fits,
    4K sectors elsewhere. Never past `end`."""
    assert start % SECTOR == 0 and end % SECTOR == 0
    plan, a = [], start
    while a < end:
        n = BLOCK if a % BLOCK == 0 and a + BLOCK <= end else SECTOR
        plan.append((a, n))
        a += n
    return plan


def load_loader(path: str | None = None) -> bytes:
    path = path or LOADER_PATH
    try:
        blob = open(path, "rb").read()
    except OSError:
        raise H9Error(f"the BR23 flash loader isn't installed ({path}). Run: h9flash get-loader")
    if hashlib.sha256(blob).hexdigest() != LOADER_SHA256:
        raise H9Error(f"{path} isn't the expected BR23 loader (checksum mismatch). Run: h9flash get-loader")
    return blob


# --- commands ------------------------------------------------------------------------------
class Progress:
    def __init__(self, what: str):
        self.what, self.last = what, -1

    def __call__(self, done: int, total: int) -> None:
        pct = done * 100 // max(total, 1)
        if pct != self.last and sys.stdout.isatty():
            self.last = pct
            bar = "#" * (pct // 4)
            print(f"\r  {self.what:<9} [{bar:<25}] {pct:3d}%", end="", flush=True)
        if done >= total and sys.stdout.isatty():
            print()


def backup_path() -> str:
    d = os.path.join(os.path.expanduser("~"), "h9-backups")
    os.makedirs(d, exist_ok=True)
    return os.path.join(d, f"TD-H9-flash-{dt.datetime.now():%Y%m%d-%H%M%S}.bin")


def do_backup(radio: Radio, path: str, log=print, progress=None) -> bytes:
    progress = progress or _cli_progress()
    data = radio.read(0, FLASH_SIZE, lambda d, t: progress("reading", d, t))
    with open(path, "wb") as f:
        f.write(data)
    log(f"  saved {os.path.normpath(path)} (sha256 {hashlib.sha256(data).hexdigest()[:16]}…)")
    return data


def _cli_progress():
    bars = {}

    def cb(stage, done, total):
        bars.setdefault(stage, Progress(stage))(done, total)
    return cb


def do_flash(radio: Radio, fw: Firmware, backup: bytes | None, reset: bool = True,
             log=print, progress=None) -> None:
    progress = progress or _cli_progress()
    image = fw.flash_bin
    if backup is not None and backup[:FW_END] == image:
        log("  the radio already has exactly this firmware: nothing to write")
    else:
        plan = erase_plan(0, FW_END)
        log(f"  erasing 0x000000-0x{FW_END - 1:06X} ({len(plan)} erases; settings above it untouched)")
        for i, (a, n) in enumerate(plan):
            (radio.erase_block if n == BLOCK else radio.erase_sector)(a)
            progress("erasing", i + 1, len(plan))
        radio.write(0, image, lambda d, t: progress("writing", d, t))
        back = radio.read(0, FW_END, lambda d, t: progress("checking", d, t))
        bad = sorted({i // SECTOR * SECTOR for i in range(0, FW_END, 16) if back[i:i + 16] != image[i:i + 16]})
        if bad:
            log(f"  {len(bad)} sector(s) didn't read back right; writing them again")
            for s in bad:
                radio.erase_sector(s)
                radio.write(s, image[s:s + SECTOR])
            back = radio.read(0, FW_END)
            if back != image:
                raise H9Error("the firmware still doesn't read back correctly. Don't turn the radio off: "
                              "run the same h9flash command again. The radio's update mode is in its ROM, "
                              "so it can always be retried (or flash the stock TD-H9-V1.0.38.fw).")
        log("  written and verified")
    if reset:
        log("  restarting the radio")
        radio.run_app()


def cmd_check(a) -> int:
    print(Firmware(a.file).summary())
    return 0


def cmd_probe(a) -> int:
    info = probe(find_radio(a.device))
    print(probe_text(info))
    print("nothing was sent but the name request; the radio is as it was")
    return 0 if info["chip_ok"] else 1


def _open_radio(a) -> tuple[Radio, "Device"]:
    path = find_radio(a.device)
    ids = _usb_ids(path)
    print(f"using {path}" + (f" (USB {ids[0]:04x}:{ids[1]:04x})" if ids else ""))
    ensure_loader(a.loader)
    dev = Device(path)
    radio = Radio(dev)
    radio.open(a.loader)
    return radio, dev


def cmd_info(a) -> int:
    radio, dev = _open_radio(a)
    try:
        radio.check_identity()
        print("this is a TD-H9 that h9flash can update (chip key and flash size match)")
    except H9Error as e:
        print(f"!! {e}")
        return 1
    finally:
        dev.close()
    print("turn the radio off and on to leave update mode")
    return 0


def cmd_backup(a) -> int:
    radio, dev = _open_radio(a)
    try:
        radio.check_identity()
        do_backup(radio, a.out)
    finally:
        dev.close()
    print("turn the radio off and on to leave update mode")
    return 0


def cmd_flash(a) -> int:
    fw = Firmware(a.file)
    print(fw.summary())
    radio, dev = _open_radio(a)
    try:
        radio.check_identity()
        backup = None
        if not a.no_backup:
            print("backing up the whole flash first")
            backup = do_backup(radio, backup_path())
        if not a.yes:
            ans = input(f"write {os.path.basename(a.file)} to this radio? [y/N] ").strip().lower()
            if ans not in ("y", "yes"):
                print("nothing written")
                return 1
        print("don't unplug the cable or turn the radio off until this finishes")
        do_flash(radio, fw, backup, reset=not a.no_reset)
    finally:
        dev.close()
    print("done" + ("" if a.no_reset else ": check Radio Info for the new version"))
    return 0


def fetch_loader(path: str | None = None, log=print) -> None:
    path = path or LOADER_PATH
    os.makedirs(os.path.dirname(path), exist_ok=True)
    log(f"downloading the BR23 flash loader: {LOADER_URL}")
    try:
        blob = urllib.request.urlopen(LOADER_URL, timeout=30).read()
    except OSError as e:
        raise H9Error(f"couldn't download the BR23 flash loader ({e}). It's needed once: connect to the "
                      "internet and try again.")
    if hashlib.sha256(blob).hexdigest() != LOADER_SHA256:
        raise H9Error("the downloaded loader doesn't match the expected checksum; not saved")
    with open(path, "wb") as f:
        f.write(blob)
    log(f"saved {path} ({len(blob)} bytes, checksum OK)")


def ensure_loader(path: str | None = None, log=print) -> None:
    """Download the loader the first time it's needed (or if the saved copy is wrong)."""
    path = path or LOADER_PATH
    try:
        load_loader(path)
    except H9Error:
        fetch_loader(path, log)


def cmd_get_loader(a) -> int:
    fetch_loader(a.loader)
    return 0


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(prog="h9flash", description=f"{APP_NAME}: TD-H9 main firmware updater.")
    ap.add_argument("--version", action="version", version=f"h9flash {VERSION}")
    sub = ap.add_subparsers(dest="cmd", required=True)

    def radio_args(p):
        p.add_argument("--device", help="the radio's /dev/sgN or \\\\.\\PhysicalDriveN (found automatically)")
        p.add_argument("--loader", default=LOADER_PATH, help=argparse.SUPPRESS)

    p = sub.add_parser("check", help="check a .fw file (no radio needed)")
    p.add_argument("file")
    p.set_defaults(fn=cmd_check)
    p = sub.add_parser("probe", help="ask the radio its name only (no loader, no flash access)")
    radio_args(p)
    p.set_defaults(fn=cmd_probe)
    p = sub.add_parser("info", help="identify the radio in update mode (no writing)")
    radio_args(p)
    p.set_defaults(fn=cmd_info)
    p = sub.add_parser("backup", help="read the whole 1 MiB flash into a file")
    p.add_argument("out")
    radio_args(p)
    p.set_defaults(fn=cmd_backup)
    p = sub.add_parser("flash", help="back up, write a .fw file, verify, restart")
    p.add_argument("file")
    p.add_argument("-y", "--yes", action="store_true", help="don't ask before writing")
    p.add_argument("--no-backup", action="store_true", help="skip the backup of the whole flash first")
    p.add_argument("--no-reset", action="store_true", help="stay in update mode afterwards")
    radio_args(p)
    p.set_defaults(fn=cmd_flash)
    p = sub.add_parser("get-loader", help="download the BR23 flash loader (needed once)")
    p.add_argument("--loader", default=LOADER_PATH, help=argparse.SUPPRESS)
    p.set_defaults(fn=cmd_get_loader)

    a = ap.parse_args(argv)
    try:
        return a.fn(a)
    except H9Error as e:
        print(f"h9flash: {e}", file=sys.stderr)
        return 2
    except PermissionError as e:
        hint = "run it as administrator" if IS_WINDOWS else "install the udev rule (see README) or run with sudo"
        print(f"h9flash: {e}\n  {hint}", file=sys.stderr)
        return 2
    except KeyboardInterrupt:
        print("\nh9flash: stopped. If it was writing, run the same command again before turning the radio off.",
              file=sys.stderr)
        return 130


Device = WinScsiDevice if IS_WINDOWS else SgDevice


if __name__ == "__main__":
    sys.exit(main())
