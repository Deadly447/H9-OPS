#!/usr/bin/env python3
"""Builds tdh9_p2_pocketchirp.py (the PocketCHIRP driver) from tdh8.py.

    python3 make_pocketchirp.py          # writes tdh9_p2_pocketchirp.py
    python3 make_pocketchirp.py --check  # fails if it is out of date (the tests run this)

The PocketCHIRP driver is tdh8.py with three changes:
  * None of tdh8.py's models are registered. Only the TD-H9 is offered, under its
    own names (TD-H9 (P2), TD-H9-HAM (P2), TD-H9-GMRS (P2)), so it can't clash
    with PocketCHIRP's built-in TIDRADIO drivers or be mistaken for them.
  * Images saved as TD-H9 (by desktop CHIRP with tdh8.py) open with it.
  * Asking CHIRP's platform whether the port is Bluetooth can't fail: PocketCHIRP
    has its own serial ports, which desktop CHIRP's check may not know.
Edit tdh8.py, never the generated file, then run this again.
"""
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "tdh8.py")
OUT = os.path.join(HERE, "tdh9_p2_pocketchirp.py")

HEADER = '''# PocketCHIRP driver for the TIDRADIO TD-H9 running H9 OPS P2 firmware.
#
# GENERATED from tdh8.py by make_pocketchirp.py: edit tdh8.py, then run
# make_pocketchirp.py. Load it in PocketCHIRP with Load Driver (.py), then
# choose TIDRADIO TD-H9 (P2). Works on a stock TD-H9 too, without the
# P2 Firmware settings group.
#
'''

# Registration lines removed from tdh8.py: the PocketCHIRP driver registers its own.
DROP = re.compile(r"^@(directory\.register|directory\.detected_by\(\w+\)|_compat\('[^']*'\))\s*$")

SAFE_BLE = '''

def _is_ble(pipe):
    """h9ops (PocketCHIRP): whether the port is Bluetooth, without failing on
    a serial port this platform doesn't know. Only messages depend on it."""
    try:
        return bool(platform.get_platform().is_ble_serial(pipe))
    except Exception:
        return False
'''

TAIL = '''

# ---- PocketCHIRP: the models this driver offers -----------------------------

def _compat_p2(model):
    """Images saved as this model (desktop CHIRP's tdh8.py) open here too."""
    mc = getattr(directory, 'model_compat', None)
    return mc('TIDRADIO', model) if mc else (lambda cls: cls)


@_compat_p2('TD-H9')
@directory.register
class TDH9P2(TDH9):
    """TIDRADIO TD-H9 (Normal) on H9 OPS P2 firmware, for PocketCHIRP"""
    MODEL = 'TD-H9 (P2)'


@_compat_p2('TD-H9-HAM')
@directory.register
@directory.detected_by(TDH9P2)
class TDH9P2_HAM(TDH9_HAM):
    """TIDRADIO TD-H9 HAM on H9 OPS P2 firmware, for PocketCHIRP"""
    MODEL = 'TD-H9-HAM (P2)'


@_compat_p2('TD-H9-GMRS')
@directory.register
@directory.detected_by(TDH9P2)
class TDH9P2_GMRS(TDH9_GMRS):
    """TIDRADIO TD-H9 GMRS on H9 OPS P2 firmware, for PocketCHIRP"""
    MODEL = 'TD-H9-GMRS (P2)'
'''


def build():
    with open(SRC) as f:
        lines = f.read().split("\n")
    out = [l for l in lines if not DROP.match(l)]
    text = "\n".join(out)
    text = text.replace("platform.get_platform().is_ble_serial(", "_is_ble(")
    # the helper goes right after the module's logger
    anchor = "LOG = logging.getLogger(__name__)\n"
    assert anchor in text, "tdh8.py no longer has its logger line"
    text = text.replace(anchor, anchor + SAFE_BLE, 1)
    # tdh8.py starts with its GPL header; ours goes before it
    return HEADER + text.rstrip("\n") + "\n" + TAIL


def main():
    text = build()
    if "--check" in sys.argv:
        with open(OUT) as f:
            if f.read() != text:
                sys.exit("tdh9_p2_pocketchirp.py is out of date: run make_pocketchirp.py")
        return
    with open(OUT, "w") as f:
        f.write(text)
    print("wrote", OUT)


if __name__ == "__main__":
    main()
