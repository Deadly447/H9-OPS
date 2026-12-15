# H9 OPS firmware P2.1

**P2.1** is the TD-H9 firmware H9 OPS is built for: TIDRADIO's official
firmware V1.0.38 with additions. The radio works as before; the stock menus,
channels and settings stay. The Radio Info screen shows `V1.0.38.P2.1`.

| Added | What it does |
|---|---|
| Bluetooth LE KISS TNC | Every APRS packet the radio decodes goes to the phone, and the phone's frames are transmitted on the APRS channel. This is what H9 OPS needs. |
| Radio PIN | The radio only transmits for phones that send the PIN first. |
| Radio info | Battery, channel A and B frequency, channel, power, bandwidth and the APRS switch, for the app's radio card. |
| Transmit timing | The transmitter is held for the packet's real length; longer TX delays key the radio earlier. |
| Bluetooth watchdog | Restarts a stuck Bluetooth link and reports what it found. |
| Scan speed | **Menu → Scan → 7 Scan Speed:** Slow (stock), Normal, Fast. |
| APRS mute on B | APRS packets on channel B stay out of the speaker while they're still decoded, only while APRS is on and listening on B. **Menu → APRS → 8 APRS Mute** turns it off. |
| Battery percent | The status bar shows the charge as `78%`, red at 10% and below. |
| SQ Tail and RX Filter | **Analog Set:** a shorter squelch tail (less crunch at the end of a transmission) and wider receive audio, both off (stock) until you change them. |
| CHIRP settings *(new in P2.1)* | Scan Speed, APRS Mute, SQ Tail and RX Filter can be read and set from CHIRP, under **Settings → P2 Firmware**, with the [H9 OPS CHIRP driver](../chirp/). Changes apply at once. The radio PIN is never sent. |
| CHIRP uploads over USB-C and K1 *(new in P2.1)* | APRS, GNSS, SMS and Morse settings written by CHIRP over the USB-C port or a K1 cable now stick. Stock only does that over Bluetooth; over a cable it garbles them. |

P2.1 is P2 plus the two CHIRP rows. H9 OPS works the same with either.

## Getting P2.1

This repository doesn't contain any TIDRADIO firmware. You make P2.1 yourself
from TIDRADIO's official file, offline, in a minute:

1. **Get the official firmware.** Download the TD-H9 USB-C firmware update
   from TIDRADIO's firmware page (<https://tidradio.com/pages/tidradio-firmware>)
   and unzip it. You need `TD-H9-V1.0.38.fw`
   (SHA-256 `c4d0beb5281f3a06d7a56083e1744b925f78ff9917c8364e006418ff0bbd0cd6`).
2. **Make P2.1.** Either:
   - **In a browser:** download [`p21-patcher.html`](p21-patcher.html)
     (Raw → save), open it, and choose `TD-H9-V1.0.38.fw`. It saves
     `TD-H9-V1.0.38.P2.1.fw`. Nothing is uploaded; the page works offline.
   - **With Python 3:** put [`patch_p21.py`](patch_p21.py) and
     [`p21-patch.json`](p21-patch.json) in one folder and run
     `python3 patch_p21.py TD-H9-V1.0.38.fw`.

   Both check the official file before changing anything and check the result
   afterwards (P2.1's SHA-256 is
   `d71372b015f9175459dec3f73f97dd221a0d4f4cbabc7f87065729d4bcd71340`). A
   different or damaged file is refused and nothing is written.
3. **Flash it** (below).

**TIDRADIO's page only offers a newer version, or the patcher won't take your
file?** P2.1 is made for V1.0.38 only.
[Ask for the firmware](https://github.com/Deadly447/H9-OPS/issues/new?template=firmware-request.yml)
and I'll get it to you directly.

## Flashing

Flashing any firmware is at your own risk. Keep `TD-H9-V1.0.38.fw`: flashing
it again returns the radio to stock (your extra P2.1 settings are simply
ignored by stock).

Flash P2.1 the same way as an official update, with TIDRADIO's own updater
from the same download (Windows):

1. Turn the radio off and connect it to the computer with a data USB-C cable.
2. Hold **PTT + 3** while turning the radio on: it starts in update mode.
3. Run TIDRADIO's updater, choose `TD-H9-V1.0.38.P2.1.fw` instead of the
   official file, and start the update.
4. When the radio restarts, check **Radio Info** shows `V1.0.38.P2.1`, then
   connect H9 OPS.

Update mode is built into the radio's chip, so a failed or interrupted update
can always be started again the same way.

## Questions and problems

[Open a firmware request](https://github.com/Deadly447/H9-OPS/issues/new?template=firmware-request.yml)
for the firmware itself, or a normal issue for problems with the app.
