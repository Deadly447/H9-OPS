"""h9aprs's Windows COM port (WinSerialPort) against a fake kernel32 with a simulated radio behind
it (runs on any OS), plus checks against the real Windows API on Windows."""
import ctypes
import os
import struct
import sys

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import h9aprs as A  # noqa: E402
import test_h9aprs as TA  # noqa: E402

windows_only = pytest.mark.skipif(sys.platform != "win32", reason="the real Windows API")


@pytest.fixture(autouse=True)
def quick(monkeypatch):
    monkeypatch.setattr(A, "SETTLE", 0.2)


class FakeKernel32:
    """The kernel32 calls WinSerialPort makes, with the APRS update protocol behind the COM port."""

    def __init__(self, open_error=0):
        self.open_error = open_error
        self.last_error = 0
        self.calls = []
        self.inbox = b""
        self.pending = b""
        self.image = bytearray()
        self.finished = False
        self.dcb = None
        self.timeouts = None
        self.dtr = False
        self.rts = False

    def CreateFileW(self, name, access, share, sa, disp, flags, tmpl):
        self.calls.append(("CreateFileW", name, access, share, disp))
        if self.open_error:
            self.last_error = self.open_error
            return A._INVALID
        return 1234

    def SetupComm(self, h, rx, tx):
        self.calls.append(("SetupComm", rx, tx))
        return 1

    def GetCommState(self, h, p):
        d = p._obj
        d.BaudRate, d.ByteSize, d.fBinary = 9600, 7, 1
        return 1

    def SetCommState(self, h, p):
        d = p._obj
        self.dcb = {f[0]: getattr(d, f[0]) for f in A._DCB._fields_}
        self.dtr, self.rts = d.fDtrControl == 1, d.fRtsControl == 1
        self.calls.append(("SetCommState",))
        return 1

    def SetCommTimeouts(self, h, p):
        t = p._obj
        self.timeouts = (t.ReadIntervalTimeout, t.ReadTotalTimeoutMultiplier, t.ReadTotalTimeoutConstant,
                         t.WriteTotalTimeoutMultiplier, t.WriteTotalTimeoutConstant)
        return 1

    def PurgeComm(self, h, flags):
        self.calls.append(("PurgeComm", flags))
        self.inbox = b""
        return 1

    def EscapeCommFunction(self, h, fn):
        self.calls.append(("EscapeCommFunction", fn))
        if fn == A._CLRDTR:
            self.dtr = False
        return 1

    def ClearCommError(self, h, perr, pstat):
        pstat._obj.cbInQue = len(self.inbox)
        return 1

    def WriteFile(self, h, data, n, pdone, ov):
        assert self.dtr and self.rts, "wrote before DTR and RTS were on"
        self.pending += bytes(data[:n])
        while len(self.pending) >= 5 and len(self.pending) >= self.pending[4] + 6:
            ln = self.pending[4] + 6
            f, self.pending = self.pending[:ln], self.pending[ln:]
            if f == A.EXIT:
                self.finished = True
                self.inbox += b"TID\x00\x01\x10\x11"
            else:
                assert sum(f[3:-1]) & 0xFF == f[-1] and int.from_bytes(f[6:10], "big") == len(self.image)
                self.image += f[10:-1]
                self.inbox += b"TID\x00\x01\x13\x14"
        pdone._obj.value = n
        return 1

    def ReadFile(self, h, buf, n, pgot, ov):
        k = min(n, len(self.inbox))
        ctypes.memmove(buf, self.inbox[:k], k)
        self.inbox = self.inbox[k:]
        pgot._obj.value = k
        return 1

    def CloseHandle(self, h):
        self.calls.append(("CloseHandle",))
        return 1


def test_opens_like_dotnet_serialport():
    k = FakeKernel32()
    p = A.WinSerialPort("COM5", kernel=k)
    assert k.calls[0] == ("CreateFileW", "\\\\.\\COM5", 0xC0000000, 0, 3)
    assert ("SetupComm", 4096, 2048) in k.calls
    d = k.dcb
    assert (d["BaudRate"], d["ByteSize"], d["Parity"], d["StopBits"]) == (38400, 8, 0, 0)
    assert d["fBinary"] == 1 and d["fDtrControl"] == 1 and d["fRtsControl"] == 1
    assert d["fOutxCtsFlow"] == d["fOutxDsrFlow"] == d["fOutX"] == d["fInX"] == 0
    assert d["DCBlength"] == ctypes.sizeof(A._DCB) == 28
    assert k.timeouts == (0xFFFFFFFF, 0, 0, 0, 3000)
    p.close()
    assert k.calls[-2:] == [("EscapeCommFunction", A._CLRDTR), ("CloseHandle",)] and not k.dtr and k.rts


def test_a_whole_update_through_the_com_port(tmp_path):
    k = FakeKernel32()
    f = tmp_path / "APRS-1.0.15.bin"
    f.write_bytes(TA.make_bin())
    fw = A.AprsFirmware(str(f))
    p = A.WinSerialPort("COM5", kernel=k)
    log = []
    A.flash(p, fw, log=log.append, gap=0)
    p.close()
    assert bytes(k.image) == fw.data and k.finished
    assert any(c[0] == "PurgeComm" for c in k.calls)               # input cleared first
    assert log[-1].startswith("done.")


def test_a_short_answer_times_out_cleanly():
    k = FakeKernel32()
    p = A.WinSerialPort("COM5", kernel=k)
    k.inbox = b"TID\x00"
    assert p.read(7, 0.05) == b"TID\x00"
    assert p.read(7, 0.02) == b""
    p.close()


@pytest.mark.parametrize("err,msg", [(5, "in use"), (2, "isn't there"), (31, "Windows error 31")])
def test_open_errors_say_what_to_do(err, msg):
    with pytest.raises(A.AprsError, match=msg):
        A.WinSerialPort("COM5", kernel=FakeKernel32(open_error=err))


@windows_only
def test_real_api_a_missing_port_is_reported():
    with pytest.raises(A.AprsError, match="isn't there|can't open"):
        A.WinSerialPort("COM250")


@windows_only
def test_real_api_port_list_runs():
    ports = A.find_ports()
    assert isinstance(ports, list) and all(p.upper().startswith("COM") for p, _ in ports)


@windows_only
def test_open_port_on_windows_is_the_com_port(monkeypatch):
    made = []
    monkeypatch.setattr(A, "WinSerialPort", lambda path: made.append(path) or "port")
    assert A.open_port("COM7") == "port" and made == ["COM7"]
