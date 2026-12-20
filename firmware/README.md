# H9 OPS firmware P2.6

**P2.6** is the newest TD-H9 firmware for H9 OPS: TIDRADIO's official
firmware V1.0.38 with additions. The radio works as before; the stock menus,
channels and settings stay. The Radio Info screen shows `V1.0.38.P2.6`.

> **P2.6 is new (2026-12-20) and hasn't been tested on a radio yet**; it was checked in an
> emulator and against P2.5 byte by byte (see below). **P2.5** is tested on a radio and stays
> here. P2.6 only changes how the P2 settings are written over Bluetooth, so if anything is
> wrong with it, flash P2.5 and everything else is the same.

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
| CHIRP settings | Scan Speed, APRS Mute, SQ Tail and RX Filter can be read and set from CHIRP, under **Settings → P2 Firmware**, with the [H9 OPS CHIRP driver](../chirp/). Changes apply at once. The radio PIN is never sent. |
| CHIRP uploads over USB-C and K1 | APRS, GNSS, SMS and Morse settings written by CHIRP over the USB-C port or a K1 cable now stick. Stock only does that over Bluetooth; over a cable it garbles them. |
| Settings saved only when changed | Confirming Scan Speed, APRS Mute, SQ Tail or RX Filter with the value already set no longer rewrites the radio's settings memory, which also holds the radio PIN. |
| PTT Beep *(new in P2.4)* | **Analog Set → PTT Beep:** a short beep in your own speaker when you press PTT, before the radio keys up. It isn't sent on the air. Off until you turn it on. |
| MDC-1200 PTT ID *(new in P2.4)* | **Analog Set → MDC:** a Motorola-style MDC-1200 ID burst with your unit ID, on voice transmissions you key with PTT. **Send:** Off (default), Start, End or Both. **ID:** 0000–9999 (default 0001). **Lead:** 200, 300 (default), 500 or 800 ms of carrier before the burst, so the other radio's squelch is open when it starts. APRS packets, from the radio or the app, never get a burst. |
| Cleaner Bluetooth KISS input *(new in P2.4)* | Bytes before a frame are dropped, so they can't use up a PIN unlock, and several frames in one write all go through. |
| Firmware version for apps *(new in P2.4)* | The radio answers a version request over Bluetooth, for coming versions of the app. |
| Programming over Bluetooth *(new in P2.5)* | A phone can read and write the radio's channels and settings over Bluetooth LE, with the same protocol CHIRP uses over USB (Bluetooth service `AE30`: write `AE01`, replies on `AE02`). For PocketCHIRP with the [H9 OPS PocketCHIRP driver](../chirp/#pocketchirp-android), and the app's own programmer (**⋮ → Program radio…**, 1.4.0). Stock firmware did this through TIDRADIO's phone-app service, which P2 replaced with the Bluetooth KISS TNC, so P2 to P2.4 couldn't be programmed over Bluetooth. |
| P2 settings over Bluetooth *(new in P2.6)* | Scan Speed, APRS Mute, SQ Tail, RX Filter, PTT Beep and MDC can be set over Bluetooth too, from PocketCHIRP or the app's programmer, not only over USB. With P2.5 those writes went to a spare flash area instead (harmless, but the settings didn't change), so the CHIRP driver only writes them over Bluetooth on P2.6. With a radio PIN set, they need the PIN like any other write. |
| PIN for programming *(new in P2.5)* | With a radio PIN set, **writing** over Bluetooth needs the PIN: the phone sends it first (`H9PP` + PIN on the KISS service; reply `U`), and the unlock lasts while the phone stays connected and 60 s after the last block written. Wrong PINs count toward the same 5 tries as the transmit PIN. **Reading** never needs it. With no PIN set, programming over Bluetooth is open, as in stock. |

P2.6 lets the P2 settings be written over Bluetooth; nothing else changes from P2.5 (the
firmware differs from P2.5 in four places: the Bluetooth write path, one feature bit the apps
read, the version text, and a 10-byte routine in unused space). P2.5 added programming over
Bluetooth to P2.4; the radio, H9 OPS and CHIRP over USB work as with P2.4. P2.4 added PTT Beep, MDC-1200 and the KISS input changes to
P2.2, and the CHIRP driver can set the new options. To make room, the user manual QR codes are gone from **Radio Info**. P2.2
saves settings only when they change (and moved the APRS mute check on B into one place); P2.1
added the two CHIRP rows to P2. H9 OPS works the same with P2, P2.1, P2.2, P2.4, P2.5 and P2.6.

**Notes for apps that program over Bluetooth** (how TIDRADIO's firmware stores what it's sent,
unchanged since P2.5): send each command in one write (a block write is 37 bytes, so ask for an
ATT MTU of at least 40); the radio ACKs every block whether or not it was stored, so read back
to check; it ACKs `E` (leave programming mode) and is busy for a moment after it; and each
32-byte block written makes it erase and rewrite a whole 4 KB flash sector, so write only the
blocks that changed. The P2 settings block (`0x3F00`) can be written over Bluetooth when the
window's byte 3 has bit 2 set (P2.6); on P2.5 write it over USB only.

## Getting P2.6 (or P2.5)

**Easiest:** download the ready-made [`TD-H9-V1.0.38.P2.6.fw`](../TD-H9-V1.0.38.P2.6.fw)
from this repository (SHA-256
`7971612f937e2cf3ac743435ad214844d8d7859ea7247f31068a5837382f890d`) and flash it (below).
**P2.5**, tested on a radio: [`TD-H9-V1.0.38.P2.5.fw`](../TD-H9-V1.0.38.P2.5.fw) (SHA-256
`b140b34b64ed4723a8707c9bae8f8f6ee0360a6a981ae6bcd218284a82a7248c`, with its
[browser patcher](p25-patcher.html) and [Python patcher](patch_p25.py)).
P2.4 is still here too ([`TD-H9-V1.0.38.P2.4.fw`](../TD-H9-V1.0.38.P2.4.fw), SHA-256
`3c9509842295995e8b15d16b0ad7d3f115aec771b9ba0737767b37d1e998b669`, with its
[patcher](p24-patcher.html)).
TIDRADIO's official V1.0.38 file is here too, [`TD-H9-V1.0.38.fw`](../TD-H9-V1.0.38.fw), for
going back to stock.

**Or make P2.6 yourself** from the official file, offline, in a minute:

1. **Get the official firmware:** [`TD-H9-V1.0.38.fw`](../TD-H9-V1.0.38.fw) from this
   repository, or the TD-H9 USB-C firmware update from TIDRADIO's firmware page
   (<https://tidradio.com/pages/tidradio-firmware>), unzipped
   (SHA-256 `c4d0beb5281f3a06d7a56083e1744b925f78ff9917c8364e006418ff0bbd0cd6`).
2. **Make P2.6.** Either:
   - **In a browser:** download [`p26-patcher.html`](p26-patcher.html)
     (Raw → save), open it, and choose `TD-H9-V1.0.38.fw`. It saves
     `TD-H9-V1.0.38.P2.6.fw`. Nothing is uploaded; the page works offline.
   - **With Python 3:** put [`patch_p26.py`](patch_p26.py) and
     [`p26-patch.json`](p26-patch.json) in one folder and run
     `python3 patch_p26.py TD-H9-V1.0.38.fw`.

   (For P2.5 the same with `p25-patcher.html`, or `patch_p25.py` and `p25-patch.json`.)

   Both check the official file before changing anything and check the result
   afterwards (P2.6's SHA-256 is
   `7971612f937e2cf3ac743435ad214844d8d7859ea7247f31068a5837382f890d`). A
   different or damaged file is refused and nothing is written.
3. **Flash it** (below).

**TIDRADIO's page only offers a newer version, or the patcher won't take your
file?** P2.6 and P2.5 are made for V1.0.38 only.
[Ask for the firmware](https://github.com/Deadly447/H9-OPS/issues/new?template=firmware-request.yml)
and I'll get it to you directly.

## Flashing

Flashing any firmware is at your own risk. Keep `TD-H9-V1.0.38.fw`: flashing
it again returns the radio to stock (your extra P2 settings are simply
ignored by stock).

### With H9 OPS Desktop (Linux or Windows)

The **Firmware** tab of [H9 OPS Desktop](../tools/h9flash/) backs up the radio's whole flash first,
writes only the firmware area (channels and settings are never touched), reads everything back
and compares, and restarts the radio.

1. **Get it.** Windows: `H9-OPS-Desktop.exe` from the newest **H9 OPS Desktop** release on the
   [Releases page](https://github.com/Deadly447/H9-OPS/releases) (on "Windows protected your
   PC", click More info → Run anyway), then **RESTART AS ADMINISTRATOR** on the Firmware tab.
   Linux: `bash tools/h9flash/install.sh` from this repository, then open it from the app menu.
2. Turn the radio off and connect it with a data USB-C cable, straight to the computer.
3. Hold **PTT + 3** while turning the radio on: it starts in update mode, and the flasher
   finds it. If Windows offers to format the radio's disk, click Cancel.
4. Load `TD-H9-V1.0.38.P2.6.fw` (your newest download is loaded for you) and click **UPDATE**.
5. When the radio restarts, check **Radio Info** shows `V1.0.38.P2.6`, then connect H9 OPS.

### With TIDRADIO's updater (Windows)

1. Turn the radio off and connect it to the computer with a data USB-C cable.
2. Hold **PTT + 3** while turning the radio on: it starts in update mode.
3. Run TIDRADIO's updater from the official download, choose `TD-H9-V1.0.38.P2.6.fw`
   instead of the official file, and start the update.
4. When the radio restarts, check **Radio Info** shows `V1.0.38.P2.6`, then
   connect H9 OPS.

Update mode is built into the radio's chip, so a failed or interrupted update
can always be started again the same way.

## APRS decoder beta (APRS chip)

The TD-H9's APRS side is a separate small chip with its own firmware (TIDRADIO's
`APRS-1.0.15.bin`). [`APRS-1.0.15-D7beta1.bin`](../APRS-1.0.15-D7beta1.bin) is that firmware with
a rewritten **packet decoder** (the receive side): the "D7" decoder, tested on real APRS traffic
since November. Everything else in the APRS chip is TIDRADIO's, and the radio's main firmware,
channels and settings aren't touched. It has been tested on radios running P2.x.

- **SHA-256:** `bbf8a9d4e6385ce104c15276cf98df37f9f2cc20fff29fc5c863a88c654b4dab`
- **Beta:** it works on the radios it's been tested on; reports of what it decodes (and misses)
  are welcome, through the link below.

**Flashing it (Windows):** radio off, USB-C data cable in, hold **PTT + 7** while turning the
radio on (APRS update screen). Then either H9 OPS Desktop's **APRS CHIP** tab (pick the TD-H9's
COM port, open the `.bin`, tick PTT + 7, **UPDATE**) or
[H9 APRS Updater](../tools/aprs-updater/). The radio says the update was successful and restarts
by itself. *Menu → Radio Info → APRS Info* then shows **D7beta1**. On Linux, H9 OPS Desktop only
checks the file for now.

**Going back:** flash TIDRADIO's [`APRS-1.0.15.bin`](../APRS-1.0.15.bin) (also in this repository,
SHA-256 `1dbbc10425f186f22a4d82d73f139f1e3cc3388931b73eb8ed18b6e3087ccd33`) the same way (APRS
Info shows `V1.0.15`). APRS
update mode is built into the chip, so an update can always be run again.

## Questions and problems

[Open a firmware request](https://github.com/Deadly447/H9-OPS/issues/new?template=firmware-request.yml)
for the firmware itself, or a normal issue for problems with the app.
