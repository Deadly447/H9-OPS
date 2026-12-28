#!/usr/bin/env python3
"""The work behind H9 OPS Desktop's PROGRAM tab, using the H9 OPS CHIRP driver (chirp/tdh8.py).

Runs with CHIRP's own Python (it imports `chirp`), one command per run:

    P=~/.local/share/pipx/venvs/chirp/bin/python
    $P h9prog_worker.py read  --port /dev/ttyACM0 --out radio.img
    $P h9prog_worker.py show  --img radio.img
    $P h9prog_worker.py export-csv --img radio.img --out channels.csv
    $P h9prog_worker.py import-csv --img radio.img --csv channels.csv --out new.img [--clear-others]
    $P h9prog_worker.py edit  --img radio.img --out new.img --ops '[{"delete": [4, 5]}]'
    $P h9prog_worker.py write --port /dev/ttyACM0 --img new.img --base radio.img --backup before.img

Only `read` and `write` touch the radio, and only `write` changes it. Lines are printed as it goes;
"@@P@@ <percent> <what>" is progress and the last line, "@@RESULT@@ {json}", is the outcome.
"""
from __future__ import annotations

import argparse
import builtins
import errno
import importlib.util
import json
import os
import re
import sys
import time

RESULT, PROGRESS = "@@RESULT@@ ", "@@P@@ "
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = None                       # our own stdout: CHIRP points sys.stdout at its debug log when it isn't a terminal
REOPEN_S = 15                    # how long the port may be away after a write


class Problem(Exception):
    """Something to tell the user in plain words."""


def emit(line):
    """Print a line. If the window was closed, carry on: a write must not stop half way."""
    try:
        print(line, file=OUT or sys.stdout, flush=True)
    except OSError:
        pass


# ------------------------------------------------------------------ CHIRP and the driver
def default_driver():
    share = os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share")
    for p in (os.path.join(HERE, "tdh8.py"), os.path.join(HERE, "..", "..", "chirp", "tdh8.py"),
              os.path.join(HERE, "..", "chirp-h9", "tdh8.py"),
              os.path.join(share, "chirp-h9", "tdh8.py")):
        if os.path.isfile(p):
            return os.path.normpath(p)
    raise Problem("the TD-H9 driver (tdh8.py) wasn't found")


def load_driver(path=None):
    builtins.__dict__.setdefault("_", lambda text: text)      # CHIRP's gettext, as its window installs it
    from chirp import directory
    directory.enable_reregistrations()
    spec = importlib.util.spec_from_file_location("tdh8_h9ops", path or default_driver())
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def open_pipe(port, cls):
    """The serial port, opened the way CHIRP's own window does it."""
    from chirp import serialtrace
    pipe = serialtrace.SerialTrace(baudrate=cls.BAUD_RATE, rtscts=cls.HARDWARE_FLOW, timeout=0.25,
                                   write_timeout=2)
    pipe.rts, pipe.dtr = cls.WANTS_RTS, cls.WANTS_DTR
    pipe.port, pipe.exclusive = port, True
    pipe.open()
    return pipe


def port_user(port):
    """The name of another program that has the port open, or None (Linux; only programs we may look at)."""
    try:
        real = os.path.realpath(port)
        for pid in filter(str.isdigit, os.listdir("/proc")):
            if int(pid) == os.getpid():
                continue
            try:
                if any(os.path.realpath(f"/proc/{pid}/fd/{fd}") == real for fd in os.listdir(f"/proc/{pid}/fd")):
                    with open(f"/proc/{pid}/comm") as f:
                        return f.read().strip()
            except OSError:
                pass
    except OSError:
        pass
    return None


def connect(port, cls):
    """open_pipe, with the usual reasons it fails in plain words."""
    who = port_user(port)
    if who:
        raise Problem(f"another program ({who}) is using the radio's port. Close it and try again.")
    try:
        return open_pipe(port, cls)
    except OSError as e:                                   # SerialException is one
        no = e.errno
        if no == errno.ENOENT or not os.path.exists(port):
            raise Problem(f"{port} is gone: check the cable and that the radio is on, then try again.")
        if no in (errno.EACCES, errno.EPERM):
            raise Problem(f"you don't have permission to use {port}. In a terminal run: "
                          "sudo usermod -aG dialout $USER   then log out and back in.")
        if no in (errno.EBUSY, errno.EAGAIN):
            raise Problem("another program is using the radio's port. Close it and try again.")
        raise Problem(f"couldn't open {port}: {e}")


def model_name(cls):
    return {"TD-H9": "TD-H9 (normal mode)", "TD-H9-HAM": "TD-H9 (HAM mode)",
            "TD-H9-GMRS": "TD-H9 (GMRS mode)"}.get(cls.MODEL, cls.MODEL)


def open_image(mod, path):
    try:
        with open(path, "rb") as f:
            head = f.read(8)
    except OSError as e:
        raise Problem(f"can't open {path}: {e.strerror}")
    cls = next((c for c in mod.TDH9.detected_models() if c.ident_mode == head), None)
    if cls is None:
        raise Problem(f"{os.path.basename(path)} isn't a TD-H9 image")
    radio = cls(path)
    if len(radio.get_mmap().get_packed()) < 8 + radio._memsize:
        raise Problem(f"{os.path.basename(path)} is cut short")
    return radio


def progress(radio, what):
    last = [-1]

    def fn(s):
        pct = int(s.cur * 100 / max(s.max, 1))
        if pct != last[0]:
            last[0] = pct
            emit(f"{PROGRESS}{pct} {what}")
    radio.status_fn = fn


def download(mod, pipe, what):
    """Read the whole radio. detect_from_serial is what puts it in programming mode."""
    from chirp import errors
    try:
        cls = mod.TDH9.detect_from_serial(pipe)
    except errors.RadioNoResponse:
        raise Problem("the radio didn't answer. Is it turned on normally (not in update mode), and is this "
                      "its port?")
    except (OSError, errors.RadioError) as e:
        raise Problem(f"the connection to the radio dropped: {e}")
    if cls not in mod.TDH9.detected_models():
        raise Problem(f"that's a {cls.MODEL}, not a TD-H9")
    radio = cls(pipe)
    progress(radio, what)
    try:
        radio.sync_in()
    except (OSError, errors.RadioError) as e:
        raise Problem(f"reading stopped part way: {e}. Check the cable and try again.")
    return radio


# ------------------------------------------------------------------ comparing
def main_bytes(radio):
    """The parts of the image a write sends, as [(address, bytes)]."""
    d = radio.get_mmap().get_packed()
    return [(a, bytes(d[8 + a:8 + a + 32])) for lo, hi in radio._ranges_main for a in range(lo, hi, 32)]


def differences(a, b):
    return [x[0] for x, y in zip(main_bytes(a), main_bytes(b)) if x[1] != y[1]]


def p2_values(radio):
    """The P2 settings as they'd be sent, without the feature byte; None without the window."""
    return radio._p2_block()[4:] if radio.has_p2() else None


# ------------------------------------------------------------------ what the window shows
def tone_text(t):
    """A (mode, value, polarity) tone as shown and typed: "127.3", "D023N", "D023I" or ""."""
    mode, value, pol = t
    return {"Tone": lambda: f"{value:.1f}", "DTCS": lambda: f"D{value:03d}{'I' if pol == 'R' else 'N'}"}.get(
        mode, lambda: "")()


def parse_tone(text, what):
    from chirp import chirp_common
    t = text.strip().upper()
    if t in ("", "OFF"):
        return "", None, None
    try:
        if t[0] == "D":
            code, pol = int(t[1:4]), {"": "N", "N": "N", "I": "R", "R": "R"}[t[4:]]
            if len(t) >= 4 and code in chirp_common.ALL_DTCS_CODES:
                return "DTCS", code, pol
        elif 60 <= float(t) <= 260:
            return "Tone", round(float(t), 1), None
    except (ValueError, KeyError):
        pass
    raise Problem(f"{what} \"{text}\" isn't a tone: use one like 127.3, or a DCS code like D023N or D023I")


def extras(m):
    """The radio's own per-channel settings (PTT ID, Busy Lock...), as [(name, label, options, value)]."""
    out = []
    for e in m.extra:
        v = e.value
        if isinstance(v.get_value(), bool):
            out.append((e.get_name(), e.get_shortname(), ["Off", "On"], "On" if v.get_value() else "Off"))
        else:
            out.append((e.get_name(), e.get_shortname(), list(v.get_options()), str(v)))
    return out


def channel(m):
    """One channel as the window shows and edits it."""
    from chirp import chirp_common
    tx, rx = chirp_common.split_tone_encode(m)
    f = {"": m.freq, "+": m.freq + m.offset, "-": m.freq - m.offset, "split": m.offset, "off": 0}[m.duplex]
    return {"number": m.number, "name": m.name.strip(), "rx": f"{m.freq / 1e6:.5f}",
            "tx": f"{f / 1e6:.5f}" if f else "off", "duplex": m.duplex,
            "shift": f"{m.offset / 1e6:.5f}" if m.duplex in ("+", "-", "split") else "",
            "txtone": tone_text(tx), "rxtone": tone_text(rx), "mode": m.mode, "power": str(m.power or ""),
            "scan": "Yes" if m.skip != "S" else "No", **{name: v for name, _, _, v in extras(m)}}


def memories(radio):
    lo, hi = radio.get_features().memory_bounds
    return [m for m in (radio.get_memory(n) for n in range(lo, hi + 1)) if not m.empty]


# APRS menu order; the driver's names for them, tidied where they're misspelt or unclear
RADIO_GROUPS = (
    ("SOUND", ("settings_squelch", "settings_tailclean", "mic_gain", "settings_beep", "settings_voiceprompt",
               "settings_rogerprompt", "settings_voxgain", "settings_voxdelay")),
    ("TRANSMITTING", ("settings_tot", "misc_pttdelay", "misc_talkaround", "settings_rptrtone", "settings_alarm",
                      "misc_callcode")),
    ("BUTTONS", ("button_ssidekey1", "button_lsidekey1", "button_ssidekey2", "button_lsidekey2", "button_stopkey1",
                 "button_ltopkey1", "settings_keyautolock")),
    ("SCREEN AND BATTERY", ("menu_display", "settings_mdfa", "settings_mdfb", "settings_brightness", "settings_ligcon",
                            "settings_txled", "settings_rxled", "menu_color", "menu_lang", "settings_breathled",
                            "settings_save", "settings_ponmsg", "poweron_msg_msg1", "poweron_msg_msg2",
                            "poweron_msg_msg3")),
    ("SIDES A AND B", ("settings_dualwatch", "settings_aworkmode", "settings_adefchan", "settings_astep",
                       "settings_bworkmode", "settings_bdefchan", "settings_bstep")),
    ("SCANNING", ("settings_scanmode", "menu_hangtime", "menu_ranger_low", "menu_ranger_high")),
    ("BLUETOOTH", ("bluetooth_on", "bluetooth_mode", "bluetooth_odptt", "bluetooth_odmode", "bluetooth_micgain",
                   "bluetooth_spkgain")),
    ("TEXT MESSAGES", ("sms_on", "sms_mode", "sms_rxfilter")),
    ("MORSE", ("morse_on", "morse_keytype", "morse_speed", "morse_tone", "morse_power", "morse_rxthresh")),
    ("DTMF", ("settings_dtmfdecode", "settings_dtmfdecoderesp", "settings_dtmfautorst", "settings_dtmfst",
              "settings_dtmfspeed", "id.code", "group_code", "pttid.bot.code", "pttid.eot.code",
              *(f"dtmf.{i}.code" for i in range(8)), "remote.stun.code", "remote.kill.code", "settings_stun",
              "settings_kill")),
    ("TRANSMIT RANGE (NORMAL MODE)", ("limits.vhf_low", "limits.vhf_high", "limits.uhf_low", "limits.uhf_high",
                                      "settings_tx200", "settings_tx350", "settings_tx500")),
    ("FM BROADCAST RADIO", ("settings_fmworkmode", "settings_fmdefch", "settings_fmrec")))
NOT_HERE = ("settings_mode",)    # Normal / HAM / GMRS: changing it here would leave the image not matching the radio
APRS_GROUPS = (("beacon_set", "BEACON"), ("beacon_type", "WHEN TO BEACON"), ("advanced_set", "CHANNELS AND PTT"),
               ("relay_set", "DIGIPEATER"))
LABELS = {"aprs_on": "APRS", "aprs_gpssite": "Position from", "aprs_call": "Callsign", "aprs_ssidsymbol": "Symbol table",
          "aprs_icon": "Symbol", "aprs_custinfo": "Comment", "aprs_reportmilage": "Report mileage",
          "aprs_reportsats": "Report sats", "aprs_reportvoltage": "Report voltage", "aprs_timing": "Every (seconds)",
          "aprs_timed_beacon": "Timed beacon", "aprs_ptt_linkage": "On PTT", "aprs_rxchan": "APRS RX channel",
          "aprs_txchan": "APRS TX channel", "aprs_rxautopop": "RX popup", "aprs_digifwdch": "Forward on",
          "aprs_digiwaitb4fwd": "Wait first", "aprs_micestart": "Mic-E", "aprs_mictype": "Mic-E status",
          "aprs_route1count": "Route 1 hops", "aprs_route2count": "Route 2 hops", "aprs_remotepw": "Remote password",
          "gnss_on": "GPS", "gnss_gpspos": "Shown as", "gnss_gpstz": "Time zone", "gnss_gpsspeed": "Speed unit",
          "gnss_gpsdist": "Distance unit", "gnss_gpsalt": "Altitude unit", "gnss.fixlon.lat": "Fixed latitude",
          "gnss.fixlon.lon": "Fixed longitude", "gnss.fixalt": "Fixed altitude",
          "settings_squelch": "Squelch", "settings_tailclean": "Remove tail", "settings_beep": "Key beep",
          "settings_voiceprompt": "Voice prompts", "settings_voxgain": "VOX", "settings_voxdelay": "VOX delay",
          "settings_tot": "Time limit", "misc_pttdelay": "PTT delay", "misc_talkaround": "Talk around",
          "settings_rptrtone": "Repeater tone", "settings_alarm": "Alarm", "misc_callcode": "Call code",
          "button_ssidekey1": "PF1 short", "button_lsidekey1": "PF1 long", "button_ssidekey2": "PF2 short",
          "button_lsidekey2": "PF2 long", "button_stopkey1": "Top short", "button_ltopkey1": "Top long",
          "settings_keyautolock": "Auto key lock", "menu_display": "Display", "settings_mdfa": "Side A shows",
          "settings_mdfb": "Side B shows", "settings_ligcon": "Backlight", "settings_txled": "Lit on TX",
          "settings_rxled": "Lit on RX", "menu_color": "Menu color", "settings_breathled": "Breathing LED",
          "settings_save": "Power save", "settings_ponmsg": "Start screen", "poweron_msg_msg1": "Start line 1",
          "poweron_msg_msg2": "Start line 2", "poweron_msg_msg3": "Start line 3", "settings_dualwatch": "Dual watch",
          "settings_aworkmode": "A works by", "settings_adefchan": "A channel", "settings_astep": "A step",
          "settings_bworkmode": "B works by", "settings_bdefchan": "B channel", "settings_bstep": "B step",
          "settings_scanmode": "Scan mode", "menu_hangtime": "Scan hang time", "menu_ranger_low": "Search from MHz",
          "menu_ranger_high": "Search to MHz", "bluetooth_on": "Bluetooth", "bluetooth_mode": "BT mode",
          "bluetooth_odptt": "OD PTT", "bluetooth_odmode": "OD mode", "bluetooth_micgain": "BT mic gain",
          "bluetooth_spkgain": "BT speaker gain", "sms_on": "Messages", "sms_mode": "Send by",
          "sms_rxfilter": "Message filter", "morse_on": "Morse", "morse_keytype": "Key type", "morse_speed": "Speed",
          "morse_tone": "Tone", "morse_power": "Morse power", "morse_rxthresh": "RX threshold",
          "settings_dtmfdecode": "DTMF decode", "settings_dtmfdecoderesp": "When called",
          "settings_dtmfautorst": "Reset after", "settings_dtmfst": "Hear your tones",
          "settings_dtmfspeed": "Tone length", "id.code": "Own ID", "group_code": "Group code",
          "pttid.bot.code": "PTT ID start", "pttid.eot.code": "PTT ID end", "remote.stun.code": "Stun code",
          "remote.kill.code": "Kill code", "settings_stun": "Stunned", "settings_kill": "Killed",
          "limits.vhf_low": "VHF from MHz", "limits.vhf_high": "VHF to MHz", "limits.uhf_low": "UHF from MHz",
          "limits.uhf_high": "UHF to MHz", "settings_tx200": "200 MHz TX", "settings_tx350": "350 MHz TX",
          "settings_tx500": "500 MHz TX", "settings_fmworkmode": "FM works by", "settings_fmdefch": "FM channel",
          "settings_fmrec": "FM interrupt", **{f"dtmf.{i}.code": f"Memory {i + 1}" for i in range(8)}}
UPPER = ("aprs_call", "aprs_route1", "aprs_route2", "aprs_digi1name", "aprs_digi2name")


def group(tree, name):
    """The settings group with this name, anywhere in the tree; [] if this radio has none."""
    from chirp.settings import RadioSetting
    for g in tree:
        if isinstance(g, RadioSetting):
            continue
        found = g if g.get_name() == name else group(g, name)
        if found:
            return found
    return []


def leaves(g):
    from chirp.settings import RadioSetting
    return [e for e in g if isinstance(e, RadioSetting)]


def table_name(text):
    """The driver's "/ (Primary Table)" as "/ Primary"."""
    return text.replace("(", "").replace(" Table)", "")


def setting(radio, s):
    """One setting as the window shows it."""
    v, name = s.value, s.get_name()
    out = {"name": name, "label": LABELS.get(name, s.get_shortname()), "options": None}
    if hasattr(v, "get_options"):
        out.update(options=list(v.get_options()), value=str(v).strip())
    elif isinstance(v.get_value(), bool):
        out.update(options=["Off", "On"], value="On" if v.get_value() else "Off")
    elif isinstance(v.get_value(), float):
        out["value"] = f"{v.get_value():.6f}".rstrip("0").rstrip(".")
    else:
        out["value"] = str(v).strip()
        if hasattr(v, "_maxlength"):
            out["max"] = v._maxlength
    if name in ("settings_stun", "settings_kill"):         # can be cleared here, never set
        out["options"] = ["Off"] if out["value"] == "Off" else ["On", "Off"]
    if name.startswith("poweron"):
        out["value"] = str(v).rstrip()                     # spaces in front center the text
    if name == "aprs_ssidsymbol":
        out.update(options=[table_name(x) for x in out["options"]], value=table_name(out["value"]))
    if name == "aprs_icon":                                # the symbols' names depend on the table
        out["by"], out["lists"] = "aprs_ssidsymbol", {
            table_name(text): x for (text, _), x in zip(radio._aprsssidsymbol_map, (radio._aprsiconpri_list, radio._aprsiconalt_list))}
    return out


def fm_radio(radio):
    """The driver's FM broadcast half: 25 presets."""
    return next((d for d in radio.get_sub_devices() if "FM" in d.VARIANT), None)


def fm_presets(radio):
    fm = fm_radio(radio)
    if fm is None:
        return []
    lo, hi = fm.get_features().memory_bounds
    return [{"name": f"fm.{n}", "label": f"Preset {n}", "options": None,
             "value": "" if m.empty else f"{m.freq / 1e6:.1f}"} for n, m in ((n, fm.get_memory(n)) for n in range(lo, hi + 1))]


def set_fm_preset(radio, name, new):
    from chirp import chirp_common
    fm, n = fm_radio(radio), int(name.split(".")[1])
    m = chirp_common.Memory(n, not new)
    if new:
        m.freq = parse_mhz(new, f"Preset {n}")
        lo, hi = fm.get_features().valid_bands[0]
        if not lo <= m.freq <= hi:
            raise Problem(f"Preset {n}: \"{new}\" isn't an FM station ({lo // 10 ** 6} to {hi // 10 ** 6} MHz)")
    fm.set_memory(m)


def radio_groups(radio, tree):
    """Everything that isn't a channel, P2 or APRS, in RADIO_GROUPS' order; anything new to us goes last."""
    left = {x.get_name(): x for g in ("basic", "scan", "spec") for x in group_walk(group(tree, g))}
    for g in ("aprs", "gnss", "p2"):
        for x in group_walk(group(tree, g)):
            left.pop(x.get_name(), None)
    for name in NOT_HERE:
        left.pop(name, None)
    out = []
    for title, names in RADIO_GROUPS:
        items = [setting(radio, left.pop(n)) for n in names if n in left]
        if title.startswith("FM"):
            items += fm_presets(radio)
        if items:
            out.append({"title": title, "items": items})
    if left:
        out.append({"title": "OTHER", "items": [setting(radio, x) for x in left.values()]})
    return out


def group_walk(g):
    from chirp.settings import RadioSetting
    for x in g:
        if isinstance(x, RadioSetting):
            yield x
        else:
            yield from group_walk(x)


def describe(radio):
    from chirp import chirp_common
    rf, found = radio.get_features(), memories(radio)
    choices = {"modes": list(rf.valid_modes), "powers": [str(x) for x in rf.valid_power_levels],
               "bounds": list(rf.memory_bounds), "name_len": rf.valid_name_length,
               "tones": [f"{t:.1f}" for t in chirp_common.TONES], "dcs": [f"D{c:03d}" for c in chirp_common.DTCS_CODES],
               "extra": [[name, label, opts, opts[0]] for name, label, opts, _ in extras(found[0])] if found else []}
    tree = radio.get_settings()
    show = lambda title, items: {"title": title, "items": [setting(radio, x) for x in items]}
    p2 = show("", leaves(group(tree, "p2")))["items"]
    aprs, menu = [], group(tree, "aprs")
    settings = [{"title": "H9 OPS P2 FIRMWARE", "items": p2}] + radio_groups(radio, tree)
    if menu:
        gps = [x for x in leaves(group(tree, "gnss"))]
        first = [x for x in gps if x.get_name() in ("gnss_on", "gnss.fixlon.lat", "gnss.fixlon.lon", "gnss.fixalt")]
        first.sort(key=lambda x: ("gnss_on", "gnss.fixlon.lat", "gnss.fixlon.lon", "gnss.fixalt").index(x.get_name()))
        last = lambda items: sorted(items, key=lambda x: x.get_name() == "aprs_custinfo")   # the long one last
        aprs = [show("APRS AND POSITION", leaves(menu) + first)] + \
               [show(title, last(leaves(group(menu, name)))) for name, title in APRS_GROUPS] + \
               [show("GPS DISPLAY", [x for x in gps if x not in first])]
    return {"model": model_name(type(radio)), "channels": [channel(m) for m in found], "p2": p2, "radio": settings, "aprs": aprs, "choices": choices}


def set_settings(radio, values):
    """Put {name: shown value} into the image. Only those settings are touched."""
    from chirp.settings import InvalidValueError, MemSetting, RadioSettingGroup, RadioSettings
    values = dict(values)
    # the symbol names depend on the table: set that first, then look the settings up again
    for some in ([k for k in values if k == "aprs_ssidsymbol"], [k for k in values if k != "aprs_ssidsymbol"]):
        if not some:
            continue
        byname = {x.get_name(): x for x in radio.get_settings().walk()}
        batch = RadioSettingGroup("changed", "changed")
        for name in some:
            x, new = byname.get(name), values[name]
            new = new.rstrip() if name.startswith("poweron") else new.strip()
            if name.startswith("fm."):
                set_fm_preset(radio, name, new)
                continue
            if name in ("settings_stun", "settings_kill") and new != "Off":
                raise Problem("this can only be turned off here")
            if x is None:
                raise Problem(f"this radio's firmware has no setting {name}")
            label, v = LABELS.get(name, x.get_shortname()), x.value
            if name == "aprs_ssidsymbol":
                new = next((x for x in x.value.get_options() if new in (x, table_name(x))), new)
            if name in UPPER:
                new = new.upper()
            if name == "aprs_call" and not re.fullmatch(r"[A-Z0-9]{3,6}", new):
                raise Problem(f"{label}: \"{new}\" isn't a callsign (letters and numbers, 6 at most; the SSID is separate)")
            if name.endswith(".code"):
                new = new.upper().replace(" ", "")
                if not re.fullmatch(r"[0-9A-D*#]*", new):
                    raise Problem(f"{label}: \"{new}\" can only have 0 to 9, A to D, * and #")
            if not new and name.startswith("aprs_") and isinstance(x, MemSetting):
                obj = radio._memobj                        # emptied: all zeros, as the radio has it when unset
                for part in x._path.split("."):
                    obj = getattr(obj, part)
                obj.set_raw(b"\x00" * len(obj.get_raw()))
                continue
            try:
                if isinstance(v.get_value(), bool):
                    v.set_value({"On": True, "Off": False}[new])
                elif isinstance(v.get_value(), float):
                    v.set_value(float(new))
                elif isinstance(v.get_value(), int):
                    v.set_value(int(new))
                else:
                    v.set_value(new)
            except KeyError:
                raise Problem(f"{label}: \"{new}\" isn't On or Off")
            except Exception as e:
                raise Problem(f"{label}: \"{new}\" isn't valid ({e})")
            batch.append(x)
        try:
            radio.set_settings(RadioSettings(batch))
        except InvalidValueError as e:                     # the band limits check each other
            raise Problem(str(e))


# ------------------------------------------------------------------ CSV
def cmd_export_csv(mod, a):
    from chirp import import_logic
    from chirp.drivers import generic_csv
    radio = open_image(mod, a.img)
    out = generic_csv.CSVRadio(None)
    out.erase_memory(0)                                    # CHIRP's blank CSV starts with a sample channel
    n = 0
    for m in memories(radio):
        out.set_memory(import_logic.import_mem(out, radio.get_features(), m))
        n += 1
    out.save(a.out)
    return {"count": n}


def erase(radio, number):
    from chirp import chirp_common
    radio.set_memory(chirp_common.Memory(number, True))


def parse_mhz(text, what):
    from chirp import chirp_common
    try:
        f = chirp_common.parse_freq(text.strip())
        if f > 0:
            return f
    except (ValueError, AttributeError):
        pass
    raise Problem(f"{what} \"{text}\" isn't a frequency in MHz")


def check(radio, m):
    from chirp import chirp_common
    bad = [str(x) for x in radio.validate_memory(m) if isinstance(x, chirp_common.ValidationError)]
    if bad:
        raise Problem("; ".join(bad))


def set_channel(radio, c):
    """Put a channel, as `channel()` gives it, in the image. "old" is the number it had (None: new)."""
    from chirp import chirp_common
    lo, hi = radio.get_features().memory_bounds
    try:
        n = int(c["number"])
    except ValueError:
        n = 0
    if not lo <= n <= hi:
        raise Problem(f"the channel number has to be {lo} to {hi}")
    old = c.get("old")
    if n != old and not radio.get_memory(n).empty:
        raise Problem(f"channel {n} is already used")
    rf = radio.get_features()
    m = radio.get_memory(old) if old else chirp_common.Memory(n)
    m.empty, m.number, m.immutable = False, n, []
    m.freq = parse_mhz(c["rx"], "RX")
    m.duplex = c["duplex"]
    m.offset = parse_mhz(c["shift"], "TX" if m.duplex == "split" else "the offset") \
        if m.duplex in ("+", "-", "split") else 0
    name = c["name"].strip()
    if len(name) > rf.valid_name_length or radio.filter_name(name).rstrip() != name:
        raise Problem(f"the name can have {rf.valid_name_length} characters at most, and only ones the radio has "
                      f"(it would become \"{radio.filter_name(name).rstrip()}\")")
    m.name, m.mode, m.skip = name, c["mode"], "" if c["scan"] == "Yes" else "S"
    m.power = next((x for x in rf.valid_power_levels if str(x) == c["power"]), rf.valid_power_levels[-1])
    m.tmode = ""
    chirp_common.split_tone_decode(m, parse_tone(c["txtone"], "TX tone"), parse_tone(c["rxtone"], "RX tone"))
    check(radio, m)
    radio.set_memory(m)
    m = radio.get_memory(n)                                # now it has the radio's own settings too
    for e in m.extra:
        if e.get_name() in c:
            v = e.value
            v.set_value(c[e.get_name()] == "On" if isinstance(v.get_value(), bool) else c[e.get_name()])
    radio.set_memory(m)
    if old and old != n:
        erase(radio, old)
    if channel(radio.get_memory(n))["tx"] == "off" and m.duplex != "off":
        emit(f"channel {n}: this radio can't transmit there, so it's receive only")


def slot(radio, n):
    """Everything the radio keeps for channel n, as it stores it."""
    o = radio._memobj
    return bytes(o.memory[n].get_raw()), bytes(o.names[n - 1].get_raw()), int(o.scanadd[n - 1]), \
        int(o.channelflags.used[n - 1])


def put_slot(radio, n, data):
    o = radio._memobj
    o.memory[n].set_raw(data[0])
    o.names[n - 1].set_raw(data[1])
    o.scanadd[n - 1], o.channelflags.used[n - 1] = data[2], data[3]


def cmd_edit(mod, a):
    """--ops, a list done in order, all or nothing:
    {"set": channel}, {"change": {field: value}, "numbers": [..]}, {"delete": [..]},
    {"settings": {name: value}} and
    {"layout": {"to": from or null}, "from": image}, which moves and copies whole channels."""
    radio = open_image(mod, a.img)
    for op in json.loads(a.ops):
        if "settings" in op:
            set_settings(radio, op["settings"])
        elif "set" in op:
            set_channel(radio, op["set"])
        elif "change" in op:
            for n in op["numbers"]:
                c = dict(channel(radio.get_memory(n)), old=n)
                c.update(op["change"])
                try:
                    set_channel(radio, c)
                except Problem as e:
                    raise Problem(f"channel {n} {c['name']}: {e}. Nothing was changed.")
        elif "delete" in op:
            for n in op["delete"]:
                erase(radio, n)
        else:
            src = open_image(mod, op["from"]) if op.get("from") else radio
            take = {int(to): (slot(src, frm), src.get_memory(frm)) if frm else None
                    for to, frm in op["layout"].items()}
            for to, got in take.items():
                if got is None:
                    erase(radio, to)
                    continue
                got[1].number = to
                try:
                    check(radio, got[1])
                except Problem as e:
                    raise Problem(f"{got[1].name.strip() or 'a channel'} can't go in channel {to}: {e}. "
                                  "Nothing was changed.")
                put_slot(radio, to, got[0])
    radio.save_mmap(a.out)
    return describe(radio)


# ------------------------------------------------------------------ CSV in
def tidy_csv(path, taken, bounds, name_len):
    """A CSV as CHIRP's reader wants it, from what people's files really look like: other encodings,
    semicolons or tabs, decimal commas, short rows, no channel numbers. taken: {number: (name, Hz)} in the
    radio. Returns (text, how many rows couldn't be used); says what it changed."""
    import csv
    import io
    from chirp import chirp_common
    base = os.path.basename(path)
    with open(path, "rb") as f:
        raw = f.read()
    for enc in ("utf-16",) if raw[:2] in (b"\xff\xfe", b"\xfe\xff") else ("utf-8-sig", "cp1252", "latin-1"):
        try:
            text = raw.decode(enc)
            break
        except UnicodeDecodeError:
            continue
    else:
        raise Problem(f"{base} isn't a text file")
    lines = [x for x in text.splitlines() if x.strip() and not x.startswith("#")]
    if not lines:
        raise Problem(f"{base} is empty")
    sep = max(",;\t", key=lines[0].count)
    rows = list(csv.reader(io.StringIO("\n".join(lines)), delimiter=sep))
    known = {k.lower(): k for k in chirp_common.Memory.CSV_FORMAT}
    head = [known.get(h.strip().lower(), h.strip()) for h in rows[0]]
    if "Frequency" not in head:
        raise Problem(f"{base} has no Frequency column. Its first line has to name the columns the way CHIRP and "
                      "RepeaterBook's CHIRP export do (Location, Name, Frequency, ...).")
    number = ("Frequency", "Offset", "rToneFreq", "cToneFreq", "TStep")
    lo, hi = bounds
    recs, bad = [], 0
    for i, r in enumerate(rows[1:], 2):
        if len(r) > len(head):
            r = r[:len(head)]
        d = dict(zip(head, [x.strip() for x in r] + [""] * (len(head) - len(r))))
        for k in number:
            if k in d and sep != ",":
                d[k] = d[k].replace(",", ".")
        if not d["Frequency"]:
            continue
        for k, usual in (("Offset", "0"), ("rToneFreq", "88.5"), ("cToneFreq", "88.5"), ("DtcsCode", "023"),
                         ("DtcsPolarity", "NN"), ("RxDtcsCode", "023"), ("CrossMode", "Tone->Tone"), ("Mode", "FM"),
                         ("TStep", "5.00")):
            d[k] = d.get(k) or usual
        try:
            d["_hz"] = chirp_common.parse_freq(d["Frequency"])
        except ValueError:
            emit(f"not used: line {i}: \"{d['Frequency']}\" isn't a frequency")
            bad += 1
            continue
        recs.append(d)
    if not recs:
        raise Problem(f"no channels found in {base}")
    used, homeless = set(), []
    for d in recs:
        loc = d.get("Location", "")
        n = int(float(loc)) if loc.replace(".", "", 1).isdigit() else 0
        if n and n not in used:
            used.add(n)
            d["Location"] = str(n)
        else:
            homeless.append((d, loc))
    free = (n for n in range(lo, hi + 1) if n not in taken and n not in used)
    for d, loc in homeless:
        name = d.get("Name", "")
        same = next((n for n, x in taken.items() if x == (name[:name_len], d["_hz"]) and n not in used), None)
        n = same or next(free, None)
        if n is None:
            emit(f"not used: {name or d['Frequency']}: no free channel left")
            bad += 1
            continue
        used.add(n)
        d["Location"] = str(n)
        why = f"channel {loc} is in the file twice" if loc.isdigit() and int(loc) else "it has no channel number"
        emit(f"note: {name or d['Frequency']} goes in channel {n} ({why})")
    recs = [d for d in recs if d.get("Location", "").isdigit() and int(d["Location"])]
    for d in recs:
        name = d.get("Name", "")
        if len(name) > name_len:
            emit(f"note: channel {d['Location']}: \"{name}\" is cut to \"{name[:name_len]}\"")
        try:
            zero = not float(d["Offset"])
        except ValueError:
            zero = False
        if d.get("Duplex") in ("+", "-") and zero:
            emit(f"note: channel {d['Location']} {name}: \"{d['Duplex']}\" but no offset, so it's simplex")
    cols = [k for k in chirp_common.Memory.CSV_FORMAT if any(k in d for d in recs)]
    out = io.StringIO()
    w = csv.DictWriter(out, cols, restval="", extrasaction="ignore", lineterminator="\n")
    w.writeheader()
    w.writerows(recs)
    return out.getvalue(), bad


def cmd_import_csv(mod, a):
    from chirp import errors, import_logic
    from chirp.drivers import generic_csv
    radio = open_image(mod, a.img)
    rf = radio.get_features()
    taken = {} if a.clear_others else {m.number: (m.name.strip(), m.freq) for m in memories(radio)}
    text, bad_rows = tidy_csv(a.csv, taken, rf.memory_bounds, rf.valid_name_length)
    src = generic_csv.CSVRadio(None)
    src.clear()
    src._blank()
    try:
        src.load_from(text)
    except errors.InvalidDataError:
        for e in src.errors:
            emit("not used: " + e)
        raise Problem(f"none of the channels in {os.path.basename(a.csv)} could be used (see above)")
    for e in src.errors:
        emit("not used: " + e)
    lo, hi = radio.get_features().memory_bounds
    changed = same = 0
    skipped, seen = bad_rows + len(src.errors), set()
    for m in src.get_memories(0, 10 ** 6):
        if m.empty:
            continue
        if not lo <= m.number <= hi:
            emit(f"not used: Location {m.number} ({m.name.strip()}): this radio has {lo} to {hi}")
            skipped += 1
            continue
        old = radio.get_memory(m.number)
        try:
            new = import_logic.import_mem(radio, src.get_features(), m)
            check(radio, new)
        except Exception as e:
            emit(f"not used: channel {m.number} ({m.name.strip()}): {e}")
            skipped += 1
            seen.add(m.number)                             # still in the file: don't clear it
            continue
        seen.add(m.number)
        was = slot(radio, m.number)
        if not old.empty:
            new.extra = old.extra                          # PTT ID, busy lock...: not in a CSV, keep them
        radio.set_memory(new)
        if not old.empty and channel(radio.get_memory(m.number)) == channel(old):
            put_slot(radio, m.number, was)
            same += 1
        else:
            changed += 1
    cleared = 0
    if a.clear_others:
        for m in memories(radio):
            if m.number not in seen:
                erase(radio, m.number)
                cleared += 1
    radio.save_mmap(a.out)
    return dict(describe(radio), changed=changed, same=same, skipped=skipped, cleared=cleared)


# ------------------------------------------------------------------ the radio
def cmd_read(mod, a):
    pipe = connect(a.port, mod.TDH9)
    try:
        radio = download(mod, pipe, "Reading")
    finally:
        pipe.close()
    radio.save_mmap(a.out)
    return describe(radio)


def cmd_show(mod, a):
    return describe(open_image(mod, a.img))


def reread(mod, port):
    """Read the radio back after a write, giving its port time to come back if it restarted."""
    end = time.monotonic() + REOPEN_S
    while True:
        pipe = None
        try:
            pipe = open_pipe(port, mod.TDH9)
            return download(mod, pipe, "Checking")
        except Exception as e:
            if time.monotonic() > end:
                raise Problem(f"written, but reading it back to check failed ({e})")
            time.sleep(1)
        finally:
            if pipe is not None:
                try:
                    pipe.close()
                except Exception:
                    pass


def cmd_write(mod, a):
    want = open_image(mod, a.img)
    if a.settings:
        set_settings(want, json.loads(a.settings))
    pipe = connect(a.port, mod.TDH9)
    try:
        before = download(mod, pipe, "Backing up")
        before.save_mmap(a.backup)
        emit(f"the radio as it is now is saved: {a.backup}")
        if type(before) is not type(want):
            raise Problem(f"the radio is a {model_name(type(before))} and these channels are from a "
                          f"{model_name(type(want))}. Nothing was written. Switch the radio to that mode, or export "
                          "the channels to CSV, read the radio and import them.")
        if a.base and not a.force:
            base = open_image(mod, a.base)
            n = len(differences(base, before)) + (p2_values(base) != p2_values(before))
            if n:
                return {"asked": True, "changed_blocks": n}
        if want.has_p2() and not before.has_p2():
            emit("the radio's firmware has no P2 settings: only channels and stock settings are written")
            src, want = want, type(want)(None)
            from chirp import memmap
            want._mmap = memmap.MemoryMapBytes(bytes(src.get_mmap().get_packed()[:8 + src._memsize]))
            want.process_mmap()
        todo, p2_todo = differences(want, before), want.has_p2() and p2_values(want) != p2_values(before)
        if not todo and not p2_todo:
            return {"nothing": True}
        emit(f"{len(todo)} blocks differ" + (", and the P2 settings" if p2_todo else ""))
        want.set_pipe(pipe)
        want._p2_as_read = None if p2_todo else (want._p2_block() if want.has_p2() else None)
        progress(want, "Writing")
        try:
            want.sync_out()
        except Exception as e:
            raise Problem(f"the write stopped part way: {e}. Write again; the radio as it was is in {a.backup}")
    finally:
        pipe.close()
    after = reread(mod, a.port)
    bad = differences(want, after)
    p2_bad = want.has_p2() and p2_values(want) != p2_values(after)
    if bad or p2_bad:
        raise Problem("the radio doesn't hold what was written: "
                      + ", ".join(([f"{len(bad)} blocks differ, first at 0x{bad[0]:04X}"] if bad else [])
                                  + (["the P2 settings differ"] if p2_bad else []))
                      + f". Write again; the radio as it was is in {a.backup}")
    after.save_mmap(a.out)
    return dict(describe(after), written=True)


# ------------------------------------------------------------------ command line
def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--driver", help="tdh8.py to use")
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("read")
    p.add_argument("--port", required=True)
    p.add_argument("--out", required=True)
    p = sub.add_parser("show")
    p.add_argument("--img", required=True)
    p = sub.add_parser("export-csv")
    p.add_argument("--img", required=True)
    p.add_argument("--out", required=True)
    p = sub.add_parser("edit")
    p.add_argument("--img", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--ops", required=True, help="what to change, as JSON: see cmd_edit")
    p = sub.add_parser("import-csv")
    p.add_argument("--img", required=True)
    p.add_argument("--csv", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--clear-others", action="store_true", help="empty the channels that aren't in the CSV")
    p = sub.add_parser("write")
    p.add_argument("--port", required=True)
    p.add_argument("--img", required=True)
    p.add_argument("--backup", required=True, help="where to save the radio as it was")
    p.add_argument("--out", default=os.devnull, help="where to save the radio as it is afterwards")
    p.add_argument("--base", help="the image as it was read: stop if the radio changed since")
    p.add_argument("--force", action="store_true", help="write even if it changed")
    p.add_argument("--settings", help='P2 and APRS settings to change, as JSON: {"p2_speed": "Fast"}')
    a = ap.parse_args(argv)
    run = {"read": cmd_read, "show": cmd_show, "export-csv": cmd_export_csv, "import-csv": cmd_import_csv,
           "edit": cmd_edit,
           "write": cmd_write}[a.cmd]
    try:
        r = dict(run(load_driver(a.driver), a), ok=True)
    except Problem as e:
        r = {"ok": False, "error": str(e)}
    except ImportError as e:
        r = {"ok": False, "error": f"this Python can't load CHIRP ({e})"}
    except Exception as e:
        import traceback
        emit(traceback.format_exc().rstrip())
        r = {"ok": False, "error": f"{type(e).__name__}: {e}"}
    emit(RESULT + json.dumps(r))
    return 0 if r["ok"] else 1


if __name__ == "__main__":
    OUT = os.fdopen(os.dup(1), "w", encoding="utf-8")
    sys.exit(main())
