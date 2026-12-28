"""The PROGRAM tab's worker against the simulated TD-H9 from chirp/test_tdh8_h9.py.

    CHIRP_SRC=~/chirp-src python3 -m pytest -q test_h9prog.py      (skipped without CHIRP)
"""
import json
import logging
import os
import sys

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [HERE, os.path.join(HERE, "..", "..", "chirp"), os.path.join(HERE, "..", "chirp-h9"),
                os.environ.get("CHIRP_SRC", os.path.expanduser("~/chirp-src"))]
pytest.importorskip("chirp")
import h9prog_worker as W     # noqa: E402
import test_tdh8_h9 as S      # noqa: E402  (FakeP21, synthetic_image)

RW = {0x80000: 1, 0x80001: 1, 0x80010: 0, 0x80011: 0, 0x80012: 0, 0x80013: 0, 0x80014: 1, 0x80015: 0, 0x80016: 1}


@pytest.fixture
def radio(monkeypatch):
    fake = S.FakeP21(S.synthetic_image(), rw=RW, p24=True, p26=True)
    fake.close = lambda: None
    monkeypatch.setattr(W, "open_pipe", lambda port, cls: fake)
    monkeypatch.setattr(W, "REOPEN_S", 0)
    return fake


def run(capsys, *args):
    capsys.readouterr()
    W.main([str(x) for x in args])
    last = capsys.readouterr().out.strip().splitlines()[-1]
    assert last.startswith(W.RESULT)
    return json.loads(last[len(W.RESULT):])


def write(capsys, t, img, *more):
    return run(capsys, "write", "--port", "x", "--img", img, "--base", t / "r.img", "--backup", t / "b.img",
               "--out", t / "after.img", *more)


def test_read(radio, capsys, tmp_path):
    r = run(capsys, "read", "--port", "x", "--out", tmp_path / "r.img")
    assert r["ok"], r
    assert [c["number"] for c in r["channels"]] == [1, 2, 3]
    assert [r["channels"][1][k] for k in ("rx", "tx", "duplex")] == ["462.70000", "467.70000", "+"] \
        and r["channels"][2]["tx"] == "off"
    p2 = {s["name"]: s["value"] for s in r["p2"]}
    assert p2 == {"p2_speed": "Normal", "p2_mute": "On", "p2_sqtail": "Stock", "p2_rxfilter": "Stock",
                  "p2_txbeep": "Off", "p2_mdc_send": "Off", "p2_mdc_lead": "300 ms", "p2_mdc_id": "0001"}
    assert run(capsys, "show", "--img", tmp_path / "r.img") == r
    assert not radio.writes and not radio.flash_writes


def test_csv_round_trip_changes_nothing(radio, capsys, tmp_path):
    t = tmp_path
    run(capsys, "read", "--port", "x", "--out", t / "r.img")
    assert run(capsys, "export-csv", "--img", t / "r.img", "--out", t / "c.csv")["count"] == 3
    assert len((t / "c.csv").read_text().splitlines()) == 4             # header + 3, no sample channel
    r = run(capsys, "import-csv", "--img", t / "r.img", "--csv", t / "c.csv", "--out", t / "n.img", "--clear-others")
    assert (r["changed"], r["same"], r["skipped"], r["cleared"]) == (0, 3, 0, 0)
    a, b = (W.open_image(S.new, str(t / n)).get_mmap().get_packed() for n in ("r.img", "n.img"))
    assert a == b
    assert write(capsys, t, t / "n.img")["nothing"] and not radio.writes


CSV = ("Location,Name,Frequency,Duplex,Offset,Tone,rToneFreq,cToneFreq,DtcsCode,DtcsPolarity,Mode,TStep,Skip,Comment\n"
       "0,ZERO,146.520000,,0.000000,,88.5,88.5,023,NN,FM,5.00,,\n"
       "2,RPT,147.000000,+,0.600000,Tone,100.0,88.5,023,NN,FM,5.00,,hello\n"
       "10,NEW,446.000000,,0.000000,TSQL,88.5,123.0,023,NN,NFM,5.00,,\n"
       "11,AIRBAD,900.000000,,0.000000,,88.5,88.5,023,NN,FM,5.00,,\n")


@pytest.mark.parametrize("clear", [False, True])
def test_import_and_write(radio, capsys, tmp_path, clear):
    t = tmp_path
    (t / "in.csv").write_text(CSV)
    run(capsys, "read", "--port", "x", "--out", t / "r.img")
    before = bytes(radio.mem)
    r = run(capsys, "import-csv", "--img", t / "r.img", "--csv", t / "in.csv", "--out", t / "n.img",
            *(["--clear-others"] if clear else []))
    assert (r["changed"], r["skipped"], r["cleared"]) == (3, 1, 1 if clear else 0), r
    assert bytes(radio.mem) == before                                   # importing doesn't touch the radio
    r = write(capsys, t, t / "n.img")
    assert r["ok"] and r["written"], r
    got = {c["number"]: c for c in run(capsys, "read", "--port", "x", "--out", t / "z.img")["channels"]}
    assert [got[2][k] for k in ("name", "rx", "tx", "txtone", "rxtone")] == ["RPT", "147.00000", "147.60000", "100.0", ""]
    assert got[10]["txtone"] == got[10]["rxtone"] == "123.0"
    assert set(got) == ({1, 2, 10} if clear else {1, 2, 3, 4, 10})
    assert not radio.flash_writes                                       # P2 settings unchanged: not sent
    # and the backup puts it all back
    assert write(capsys, t, t / "b.img", "--force")["written"]
    for lo, hi in S.new.TDH9._ranges_main:
        assert bytes(radio.mem[lo:hi]) == before[lo:hi]


def test_p2_settings(radio, capsys, tmp_path):
    t = tmp_path
    run(capsys, "read", "--port", "x", "--out", t / "r.img")
    r = write(capsys, t, t / "r.img", "--settings",
              json.dumps({"p2_speed": "Fast", "p2_mute": "Off", "p2_sqtail": "Shortest", "p2_mdc_id": "1A2B"}))
    assert r["written"], r
    assert (radio.rw[0x80000], radio.rw[0x80001], radio.rw[0x80010]) == (2, 0, 3)
    assert (radio.rw[0x80015], radio.rw[0x80016]) == (0x1A, 0x2B) and radio.rw[0x80004] == 4
    assert {s["name"]: s["value"] for s in r["p2"]}["p2_speed"] == "Fast"
    r = write(capsys, t, t / "r.img", "--force", "--settings", '{"p2_mdc_id": "XYZ"}')
    assert not r["ok"] and "MDC ID" in r["error"]


def test_stops_if_the_radio_changed_since(radio, capsys, tmp_path):
    t = tmp_path
    run(capsys, "read", "--port", "x", "--out", t / "r.img")
    radio.mem[0x40:0x50] = S.chan(146520000, S.bcd(146520000))          # channel 4, programmed on the radio
    assert write(capsys, t, t / "r.img")["asked"] and not radio.writes
    assert write(capsys, t, t / "r.img", "--force")["written"]


def test_a_write_that_didnt_take_is_reported(radio, capsys, tmp_path, monkeypatch):
    t = tmp_path
    run(capsys, "read", "--port", "x", "--out", t / "r.img")
    (t / "in.csv").write_text(CSV)
    run(capsys, "import-csv", "--img", t / "r.img", "--csv", t / "in.csv", "--out", t / "n.img")
    real, keep = radio._process, bytes(radio.mem)

    def acks_but_doesnt_store():
        real()
        radio.mem[:0x1000] = keep[:0x1000]
    radio._process = acks_but_doesnt_store
    r = write(capsys, t, t / "n.img")
    assert not r["ok"] and "doesn't hold what was written" in r["error"]


def test_plain_problems(radio, capsys, tmp_path):
    t = tmp_path
    (t / "x.img").write_bytes(b"not an image")
    assert "isn't a TD-H9 image" in run(capsys, "show", "--img", t / "x.img")["error"]
    run(capsys, "read", "--port", "x", "--out", t / "r.img")
    (t / "bad.csv").write_text("a,b\n1,2\n")
    assert "no Frequency column" in run(capsys, "import-csv", "--img", t / "r.img", "--csv", t / "bad.csv",
                                      "--out", t / "n.img")["error"]
    radio._process = lambda: radio.rx.clear()                            # silent radio
    assert "didn't answer" in run(capsys, "read", "--port", "x", "--out", t / "q.img")["error"]


def test_stock_firmware_has_no_p2_settings(capsys, tmp_path, monkeypatch):
    fake = S.FakeH9(S.synthetic_image() + b"\xff" * 0x1000)
    fake.close = lambda: None
    monkeypatch.setattr(W, "open_pipe", lambda port, cls: fake)
    r = run(capsys, "read", "--port", "x", "--out", tmp_path / "r.img")
    assert r["ok"] and r["p2"] == [] and len(r["channels"]) == 3


def edit(capsys, t, ch, **kw):
    r = run(capsys, "edit", "--img", t / "r.img", "--out", t / "r.img", "--ops", json.dumps([{"set": dict(ch, **kw)}]))
    return ({c["number"]: c for c in r["channels"]} if r["ok"] else r["error"])


def test_editing(radio, capsys, tmp_path):
    t = tmp_path
    ch = {c["number"]: c for c in run(capsys, "read", "--port", "x", "--out", t / "r.img")["channels"]}
    for n, c in ch.items():                                             # (the made-up image lacks a flag: set it)
        edit(capsys, t, c, old=n)
    img = (t / "r.img").read_bytes()
    for n, c in ch.items():                                             # saving with nothing changed changes nothing
        edit(capsys, t, c, old=n)
    assert (t / "r.img").read_bytes()[:8 + 0x3140] == img[:8 + 0x3140]
    c = edit(capsys, t, ch[1], old=1, name="Mancos", duplex="+", shift="5", txtone="162.2", rxtone="Off", power="Low",
             scan="No", mode="FM", pttid="BOTH", bcl="On", freqhop="On", scramble="07")[1]
    assert (c["name"], c["tx"], c["txtone"], c["rxtone"], c["power"], c["scan"], c["mode"]) == \
        ("Mancos", "467.55000", "162.2", "", "Low", "No", "FM")
    assert (c["pttid"], c["bcl"], c["freqhop"], c["scramble"]) == ("BOTH", "On", "On", "07")
    for mode in ("NFM", "AM", "NAM"):
        assert edit(capsys, t, ch[1], old=1, mode=mode)[1]["mode"] == mode
    for tx, rx in (("", "177.3"), ("D754N", "D754N"), ("D023I", "D023N"), ("D023N", "100.0"), ("88.5", "D606I"),
                   ("100.0", "123.0"), ("D023N", ""), ("", "D023I"), ("199.5", "199.5")):
        c = edit(capsys, t, ch[1], old=1, txtone=tx, rxtone=rx)[1]
        assert (c["txtone"], c["rxtone"]) == (tx, rx)
    c = edit(capsys, t, ch[1], old=1, rx="146.52", duplex="split", shift="446.0")[1]
    assert (c["duplex"], c["tx"]) == ("split", "446.00000")
    assert edit(capsys, t, ch[1], old=1, duplex="off")[1]["tx"] == "off"
    got = edit(capsys, t, ch[2], old=2, number="50")                      # move
    assert 2 not in got and got[50]["tx"] == "467.70000"
    assert edit(capsys, t, ch[1], old=None, number="7", rx="446.00625", scramble="16")[7]["scramble"] == "16"
    for kw, says in (({"number": "50"}, "already used"), ({"number": "500"}, "1 to 199"), ({"rx": "abc"}, "RX"),
                     ({"rx": "900"}, "900"), ({"txtone": "12"}, "TX tone"), ({"rxtone": "D999N"}, "RX tone"),
                     ({"name": "MUCH TOO LONG"}, "8 characters"), ({"duplex": "+", "shift": ""}, "offset")):
        e = edit(capsys, t, ch[1], old=1, **kw)
        assert isinstance(e, str) and says in e, (kw, e)
    r = run(capsys, "edit", "--img", t / "r.img", "--out", t / "r.img", "--ops", '[{"delete": [3, 50]}]')
    assert [c["number"] for c in r["channels"]] == [1, 7]


def test_moving_and_copying_whole_channels(radio, capsys, tmp_path):
    t = tmp_path
    r = run(capsys, "read", "--port", "x", "--out", t / "r.img")
    ch = {c["number"]: c for c in r["channels"]}
    edit(capsys, t, ch[2], old=2, name="RPT", pttid="BOTH", scramble="05", scan="Yes")
    a = W.open_image(S.new, str(t / "r.img"))
    r = run(capsys, "edit", "--img", t / "r.img", "--out", t / "n.img", "--ops",
            json.dumps([{"layout": {"1": 2, "2": 1, "60": 2, "3": None}, "from": str(t / "r.img")}]))
    b = W.open_image(S.new, str(t / "n.img"))
    assert W.slot(b, 1) == W.slot(b, 60) == W.slot(a, 2) and W.slot(b, 2) == W.slot(a, 1)
    got = {c["number"]: c for c in r["channels"]}
    assert set(got) == {1, 2, 60} and got[60]["pttid"] == "BOTH" and got[60]["scramble"] == "05"
    r = run(capsys, "edit", "--img", t / "n.img", "--out", t / "m.img", "--ops",
            json.dumps([{"change": {"power": "Low", "txtone": "100.0"}, "numbers": [1, 2, 60]}]))
    assert {(c["power"], c["txtone"]) for c in r["channels"]} == {("Low", "100.0")}
    assert {c["name"] for c in r["channels"]} == {"RPT", ""}
    r = run(capsys, "edit", "--img", t / "n.img", "--out", t / "z.img", "--ops",
            json.dumps([{"change": {"txtone": "7"}, "numbers": [1, 2]}]))
    assert "channel 1 RPT" in r["error"] and not (t / "z.img").exists()


@pytest.mark.parametrize("cls", ["TDH9_HAM", "TDH9_GMRS"])
def test_ham_and_gmrs_mode(capsys, tmp_path, monkeypatch, cls):
    t, model = tmp_path, getattr(S.new, cls)
    img = bytearray(S.synthetic_image())
    img[:8] = model.ident_mode
    monkeypatch.setattr(S, "IDENT", model.ident_mode)
    fake = S.FakeP21(bytes(img), rw=RW, p24=True, p26=True)
    fake.close = lambda: None
    monkeypatch.setattr(W, "open_pipe", lambda port, c: fake)
    monkeypatch.setattr(W, "REOPEN_S", 0)
    r = run(capsys, "read", "--port", "x", "--out", t / "r.img")
    assert r["ok"] and cls[5:] in r["model"] and len(r["channels"]) == 3, r
    new = dict(r["channels"][0], old=None, number="100", name="NEW", rx="146.52", shift="", duplex="")
    r = run(capsys, "edit", "--img", t / "r.img", "--out", t / "n.img", "--ops", json.dumps([{"set": new}]))
    assert r["ok"], r
    assert write(capsys, t, t / "n.img")["written"]
    # channels from a radio in normal mode aren't written to it
    (t / "normal.img").write_bytes(S.new.TDH9.ident_mode + S.synthetic_image()[8:])
    fake.writes.clear()
    r = write(capsys, t, t / "normal.img", "--force")
    assert not r["ok"] and "normal mode" in r["error"] and not fake.writes


H = "Location,Name,Frequency,Duplex,Offset,Tone,rToneFreq,cToneFreq,DtcsCode,DtcsPolarity,Mode,TStep,Skip,Comment\n"


@pytest.mark.parametrize("data, want, says", [
    ((H + "60,A,146.52,+,0.6,Tone,100,88.5,23,NN,FM,5,,\n").replace(",", ";").replace(".", ",").encode(),
     {60: ("A", "146.52000", "147.12000", "100.0")}, ""),
    (H.replace(",", "\t").encode() + b"60\tA\t146.52\n", {60: ("A", "146.52000", "146.52000", "")}, ""),
    ((H + "60,Caf\u00e9,146.52\n").encode("cp1252"), {60: ("Caf", "146.52000", "146.52000", "")}, ""),
    (H.encode("utf-16") + b"", {}, "no channels"),
    (b"Name,Frequency\nA,146.52\nB,147.0\n", {4: ("A", "146.52000", "146.52000", ""),
                                             5: ("B", "147.00000", "147.00000", "")}, "no channel number"),
    ((H + "0,Z,146.52\n60,A,146.52\n60,B,147\n").encode(), {4: ("Z",), 60: ("A",), 5: ("B",)}, "twice"),
    ((H + "60,LONGNAME123,146.52,+,0\n").encode(), {60: ("LONGNAME", "146.52000", "146.52000", "")}, "is cut to"),
    ((H + "60,X,146.52,+,0\n").encode(), {60: ("X",)}, "no offset"),
    ((H + "60,TWR,118.3,,0,,88.5,88.5,023,NN,AM\n61,DMR,446.1,,0,,88.5,88.5,023,NN,DMR\n62,Q,abc\n").encode(),
     {60: ("TWR", "118.30000", "off", "")}, "isn't a frequency"),
])
def test_csv_files_as_people_have_them(radio, capsys, tmp_path, data, want, says):
    t = tmp_path
    run(capsys, "read", "--port", "x", "--out", t / "r.img")
    (t / "i.csv").write_bytes(data)
    capsys.readouterr()
    W.main(["import-csv", "--img", str(t / "r.img"), "--csv", str(t / "i.csv"), "--out", str(t / "n.img")])
    out = capsys.readouterr().out
    r = json.loads(out.strip().splitlines()[-1][len(W.RESULT):])
    assert says in out
    if not want:
        assert not r["ok"]
        return
    got = {c["number"]: tuple(c[k] for k in ("name", "rx", "tx", "txtone")) for c in r["channels"]}
    assert {n: got[n][:len(v)] for n, v in want.items() if n in got} == want, (got, out)
    assert set(got) == {1, 2, 3} | set(want)
    W.main(["import-csv", "--img", str(t / "n.img"), "--csv", str(t / "i.csv"), "--out", str(t / "o.img")])
    again = json.loads(capsys.readouterr().out.strip().splitlines()[-1][len(W.RESULT):])
    assert again["changed"] == 0


@pytest.mark.parametrize("no, says", [(13, "dialout"), (16, "another program"), (2, "is gone")])
def test_port_problems_in_plain_words(capsys, tmp_path, monkeypatch, no, says):
    port = tmp_path / "ttyACM0"
    if no != 2:
        port.touch()

    def refuse(p, cls):
        raise OSError(no, "nope")
    monkeypatch.setattr(W, "open_pipe", refuse)
    assert says in run(capsys, "read", "--port", port, "--out", tmp_path / "r.img")["error"]


def test_port_held_by_another_program(capsys, tmp_path):
    import subprocess
    port = tmp_path / "ttyACM0"
    port.touch()
    with open(port) as f, subprocess.Popen(["sleep", "30"], stdin=f) as p:
        try:
            assert "(sleep)" in run(capsys, "read", "--port", port, "--out", tmp_path / "r.img")["error"]
        finally:
            p.kill()


def test_aprs_settings(radio, capsys, tmp_path):
    t = tmp_path
    r = run(capsys, "read", "--port", "x", "--out", t / "r.img")
    items = {x["name"]: x for g in r["aprs"] for x in g["items"]}
    assert len(items) == 9 + 30 and [g["title"] for g in r["aprs"]][:2] == ["APRS AND POSITION", "BEACON"]
    want = {"aprs_on": "On", "aprs_call": "n0call", "aprs_ssid": "7", "aprs_ssidsymbol": "\\ Alternate",
            "aprs_icon": "k SUV", "aprs_custinfo": "Four Corners", "aprs_route1": "wide1", "aprs_route1count": "1",
            "aprs_timed_beacon": "On", "aprs_timing": "600", "aprs_rxchan": "CH-B", "aprs_txchan": "CHB-Lock",
            "aprs_digi1name": "WIDE1", "gnss_on": "On", "gnss.fixlon.lat": "37.8714", "gnss.fixlon.lon": "-109.3425",
            "gnss.fixalt": "2150"}
    want["gnss.fixalt"] = "2100"
    image = lambda: bytes(8) + bytes(radio.mem)                        # the driver counts from the image's start
    before = image()
    r = write(capsys, t, t / "r.img", "--settings", json.dumps(want))
    assert r.get("written"), r
    m = image()
    assert m[0x3084] == 1 and m[0x3085:0x308C] == b"N0CALL\x07" and m[0x308C] == 0x5C
    assert m[0x309D:0x309D + 64] == b"Four Corners".ljust(64, b"\0") and m[0x30DE] == S.new.TDH9._aprsiconalt_list.index("k SUV")
    assert m[0x30E1:0x30EA] == b"WIDE1\0\0\0\x01" and m[0x30F7:0x30FA] == b"\x01\x58\x02"
    assert abs(int.from_bytes(m[0x3074:0x3078], "big") - 109342500) <= 1 and m[0x3078:0x3079] == b"W"
    assert m[0x307D:0x307E] == b"N"
    ok = [(0x306E, 0x3082), (0x3084, 0x308D), (0x309D, 0x30DD), (0x30DE, 0x30DF), (0x30E1, 0x30EA), (0x30F7, 0x30FA),
          (0x30FC, 0x3104), (0x3116, 0x3118)]
    stray = [hex(i) for i in range(0x3148) if m[i] != before[i] and not any(a <= i < b for a, b in ok)]
    assert not stray, stray
    items = {x["name"]: x["value"] for g in r["aprs"] for x in g["items"]}
    for k, v in want.items():
        got = items[k]
        assert abs(float(got) - float(v)) < 0.00001 if "fix" in k else got.lower() == v.lower(), (k, got)
    assert not radio.flash_writes                                       # the P2 settings weren't touched
    # one setting changes one setting; emptying a text puts back zeros
    now = m
    run(capsys, "read", "--port", "x", "--out", t / "r.img")
    assert write(capsys, t, t / "r.img", "--settings", '{"aprs_custinfo": ""}')["written"]
    m = image()
    assert m[0x309D:0x30DD] == bytes(64) and m[:0x309D] + m[0x30DD:0x3148] == now[:0x309D] + now[0x30DD:0x3148]
    for bad, says in (({"aprs_call": "N0CALL-7"}, "Callsign"), ({"aprs_timing": "0"}, "Every"),
                      ({"gnss.fixlon.lat": "95"}, "latitude"), ({"aprs_custinfo": "x" * 65}, "Comment"),
                      ({"aprs_icon": "nope"}, "Symbol")):
        e = write(capsys, t, t / "r.img", "--force", "--settings", json.dumps(bad))
        assert not e["ok"] and says in e["error"], e


def test_every_setting_shown_is_explained_in_help(radio, capsys, tmp_path):
    import h9help as H
    r = run(capsys, "read", "--port", "x", "--out", tmp_path / "r.img")
    items = [x for g in r["radio"] + r["aprs"] for x in g["items"]]
    assert len(items) == len({x["name"] for x in items}) == 126 + 39 and "OTHER" not in [g["title"] for g in r["radio"]]
    shown = {H.entry(x["name"]) for x in items} | set(r["channels"][0]) - {"duplex"}
    helped = [n for _, entries in H.SECTIONS for n, _, _ in entries if n]
    assert shown - set(helped) == set() and set(helped) - shown == set() and len(helped) == len(set(helped))
    # and under the name it has on the page
    heads = {n: h for _, entries in H.SECTIONS for n, h, _ in entries}
    for x in items:
        assert x["name"].startswith(("fm.", "dtmf.")) or heads[x["name"]] == x["label"], x["name"]
        assert len(x["label"]) <= 15, x["label"]
    assert H.find("scan speed")[0][1] == "p2_speed" and H.find("usb-c to usb-c")[0][0] == "Radio not found"
    assert not H.find("xyzzy")


def test_every_setting_takes_every_value_and_goes_back(radio, capsys, tmp_path):
    """Each value of each setting: it reads back as set, and setting the first value back restores every byte."""
    run(capsys, "read", "--port", "x", "--out", tmp_path / "r.img")
    r = W.open_image(S.new, str(tmp_path / "r.img"))
    look = lambda: {x["name"]: x for g in W.describe(r)["radio"] + W.describe(r)["aprs"] for x in g["items"]}
    one = lambda name: next(x["value"] for x in W.fm_presets(r) if x["name"] == name) if name.startswith("fm.") else \
        next(W.setting(r, x)["value"] for x in r.get_settings().walk() if x.get_name() == name)
    raw = lambda: bytes(r.get_mmap().get_packed())
    text = {"poweron_msg_msg1": "   HELLO", "id.code": "12", "limits.vhf_low": "144", "limits.vhf_high": "148",
            "limits.uhf_low": "420", "limits.uhf_high": "450", "settings_adefchan": "199", "settings_bdefchan": "7",
            "menu_ranger_low": "144", "menu_ranger_high": "470", "p2_mdc_id": "1A2B", "fm.1": "98.1", "fm.25": "107.9",
            "aprs_timing": "600", "aprs_call": "N0CALL", "gnss.fixlon.lat": "-37.5", "gnss.fixlon.lon": "109.25",
            "gnss.fixalt": "100"}
    logging.disable(logging.CRITICAL)                                   # CHIRP says a lot
    n = 0
    for name, x in look().items():
        # start from a value the radio really holds (the made-up image has some it can't)
        first = x["options"][0] if x["options"] else text.get(name, "12*#AD" if name.endswith(".code") else "88.5"
                                                              if name.startswith("fm.") else "WORD")
        if x["options"] and len(x["options"]) > 1:
            W.set_settings(r, {name: x["options"][-1]})
        W.set_settings(r, {name: first})
        start = raw()
        assert one(name) == first, name
        for v in dict.fromkeys(x["options"] or [first]):
            if name in ("settings_stun", "settings_kill") and v == "On":
                continue
            W.set_settings(r, {name: v})
            changed = sum(a != b for a, b in zip(start, raw()))
            assert one(name) == v and changed <= 2, (name, v, one(name), changed)
            W.set_settings(r, {name: first})
            assert raw() == start, (name, v)
            n += 1
    logging.disable(logging.NOTSET)
    assert n > 650
    for bad, says in (({"settings_kill": "On"}, "only be turned off"), ({"fm.1": "146.52"}, "FM station"),
                      ({"limits.vhf_low": "160", "limits.vhf_high": "150"}, "lower limit"),
                      ({"remote.kill.code": "xyz"}, "Kill code"), ({"settings_adefchan": "0"}, "A channel"),
                      ({"poweron_msg_msg1": "x" * 17}, "Start line 1")):
        with pytest.raises(W.Problem, match=says):
            W.set_settings(r, bad)


def test_radio_settings_reach_the_radio(radio, capsys, tmp_path):
    t = tmp_path
    run(capsys, "read", "--port", "x", "--out", t / "r.img")
    want = {"settings_squelch": "4", "mic_gain": "05", "bluetooth_on": "On", "sms_on": "On", "morse_on": "On",
            "poweron_msg_msg2": "  FOUR CORNERS", "fm.3": "91.5", "p2_speed": "Fast", "aprs_on": "On",
            "limits.vhf_high": "148", "button_lsidekey1": "Cancel Sq", "dtmf.0.code": "123A"}
    r = write(capsys, t, t / "r.img", "--settings", json.dumps(want))
    assert r.get("written"), r
    got = {x["name"]: x["value"] for g in run(capsys, "read", "--port", "x", "--out", t / "z.img")["radio"]
           + r["aprs"] for x in g["items"]}
    assert {k: got[k] for k in want} == want
