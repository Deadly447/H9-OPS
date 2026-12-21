# CHIRP driver for the TD-H9 (H9 OPS)

Program a TD-H9 running H9 OPS firmware P2.1 or later with [CHIRP](https://chirpmyradio.com)
over the radio's own USB-C port or a K1 cable: channels, settings, and P2.1's own
settings under **Settings → P2 Firmware** (Scan Speed, APRS Mute, SQ Tail, RX Filter; on P2.4
also PTT Beep, MDC Send, MDC Lead and MDC ID).

`tdh8.py` is Fred Trimble's TD-H9 test driver from
[CHIRP issue #12216](https://chirpmyradio.com/issues/12216) (beta 120926.1, GPL), with
the changes below. `tdh8-16494-orig.py` is his file unchanged, so `diff -u` shows every
change. Both are GPL-2.0-or-later, as their headers say.

## Install

### Linux

1. Install CHIRP-next: download the newest `chirp-…-py3-none-any.whl` from
   <https://archive.chirpmyradio.com/chirp_next/> (the newest `next-…` folder).
2. Run:

   ```bash
   bash install.sh /path/to/chirp-…-py3-none-any.whl   # or just: bash install.sh, if CHIRP is installed
   ```

It installs `python3-wxgtk4.0` and `pipx` if missing, CHIRP from the wheel, the driver in
`~/.local/share/chirp-h9/`, a udev rule that keeps ModemManager off the radio's USB-C port,
adds you to `dialout` if needed (log out and back in once), and a **CHIRP (TD-H9)** app-menu
entry that starts CHIRP with the driver loaded. CHIRP shows "Module Loaded" in the title
and a red background when it runs with it: that's normal.

### Windows

1. Install CHIRP-next from <https://chirpmyradio.com>.
2. Copy `tdh8.py` somewhere, e.g. `C:\chirp-h9\tdh8.py`.
3. In CHIRP: **Help → Developer Mode**, restart CHIRP, then **File → Load Module** and
   choose `tdh8.py`. Load it before opening a file or downloading. It lasts until CHIRP
   closes; a shortcut ending in `--module C:\chirp-h9\tdh8.py` may load it for you.

On Windows the K1 cable is the reliable connection. The radio's USB-C port may not work
there: the radio describes its USB port in a way Linux corrects and Windows may not.

### PocketCHIRP (Android)

**Beta:** [PocketCHIRP](https://www.pocketchirp.com) runs CHIRP drivers on an Android phone.
`tdh9_p2_pocketchirp.py` is this driver for it, with the same P2 settings.

> **Over Bluetooth this needs firmware P2.5 or P2.6.** P2 to P2.4 don't answer programming over
> Bluetooth (stock did it through TIDRADIO's phone-app service, which P2 replaced with the
> Bluetooth KISS TNC). P2.5 answers it on service `AE30`, the channel PocketCHIRP uses; reading
> works on a radio (2026-12-20); in the first test, writing from PocketCHIRP over Bluetooth
> didn't go through (the radio didn't acknowledge the first block), which is being looked into.
> The P2 settings (Settings → P2 Firmware) are written over Bluetooth only with **P2.6**; with
> P2.5 the driver leaves them out over Bluetooth and says so, so write them over USB. With a
> radio PIN set, writing over Bluetooth needs the PIN,
> which PocketCHIRP can't send: it can read but not write. PocketCHIRP writes every block, and
> the radio rewrites a 4 KB flash sector for each one, so a write over Bluetooth is slow.
> Over USB-C, some phones (Galaxy S26+) don't see the radio on a C-to-C cable: use a USB-A to C
> cable on a USB-C OTG adapter.

1. Install **PocketCHIRP** and **PocketCHIRP CHIRP Engine** from Google Play (both are needed).
2. Download [`tdh9_p2_pocketchirp.py`](https://github.com/Deadly447/H9-OPS/raw/main/chirp/tdh9_p2_pocketchirp.py)
   to the phone's **Download** folder.
3. In PocketCHIRP, **Load Driver (.py)** and choose it.
4. Choose vendor **TIDRADIO**, model **TD-H9 (P2)**. PocketCHIRP has its own TD-H9
   driver too; that one doesn't show the P2 settings. The HAM and GMRS radios are found
   automatically (TD-H9-HAM (P2), TD-H9-GMRS (P2)).
5. Connect:
   - **USB-C:** a data cable between phone and radio. If the phone doesn't see the radio with a
     USB-C to USB-C cable, try a USB-A to USB-C cable on a USB-C OTG adapter.
   - **Bluetooth** (P2.5 or P2.6, see above): fully close H9 OPS first.
     Android lets two apps share one Bluetooth connection, and the app's radio polling gets
     mixed into PocketCHIRP's reads.
6. Read from the radio, **save a backup**, then change and write as usual. The P2 settings are
   under **Settings → P2 Firmware**.

Images open in either driver: one saved by desktop CHIRP (model TD-H9) opens in PocketCHIRP
with this driver loaded, and one saved by PocketCHIRP (TD-H9 (P2)) opens in desktop CHIRP with
`tdh8.py`.

`tdh9_p2_pocketchirp.py` is generated from `tdh8.py` by `make_pocketchirp.py`: edit `tdh8.py`,
then run `python3 make_pocketchirp.py`. It offers only the TD-H9 models, under their own
names, so it can't clash with PocketCHIRP's own TIDRADIO drivers, and its check for a
Bluetooth port can't fail on PocketCHIRP's own serial ports.

## Use

Radio on normally (not in update mode). **Radio → Download from radio**: port
`/dev/ttyACM0` on Linux (USB-C) or the COM port on Windows, vendor **TIDRADIO**, model
**TD-H9**. Save the image before you change anything.

## Changes to the beta

- **P2.1 settings.** On P2.1 and later the download also reads the 32-byte block at address 0x3F00;
  the firmware answers it with its own settings (`P` `2` `01` header). They appear under
  **Settings → P2 Firmware**, are kept in the `.img` after the main image (older images
  still load), and are written back on upload. A radio without P2.1 shows no such group
  and nothing extra is written to it.
- **P2.4 settings** (h9ops.2). When the firmware's header says so (byte 3, bit 1), the group
  also shows **PTT Beep** (Off / On), **MDC Send** (Off / Start / End / Both), **MDC Lead**
  (200–800 ms) and **MDC ID** (4 digits; CHIRP takes hex, the radio menu 0000–9999). They are
  written back only when they change. Older firmware gets none of these bytes.
- **P2 settings only when changed** (h9ops.3). After a download, the P2 window is written back
  only if its settings changed (an image opened from a file is still written whole). Over
  Bluetooth, P2.5 and older store clone writes with stock's flash writer, which doesn't know
  the window: the block would land in flash at 0x3F00 and the settings wouldn't change. So
  over Bluetooth changed P2 settings are written only when the firmware says it handles the
  window there (header byte 3, bit 2: P2.6); otherwise use USB.
- **DTMF codes with stray bytes** (h9ops.3). A byte in a DTMF code that isn't a DTMF digit
  made the Settings tab fail; that code now shows empty, like other unreadable codes.
- **Band limits** (h9ops.4). **Settings → TD-H9 Specific → Band Limits & TX** shows the VHF
  and UHF transmit range limits the radio stores at image 0x0CC8–0x0CCF (BCD, tenths of a MHz),
  with the 200 TX, 350 TX and 500 TX switches moved there. Stock V1.0.38 reads them at power-on
  and uses them only in Normal mode (HAM mode always uses 136–174 / 400–520 MHz; GMRS has its
  channel table), so a change takes effect after turning the radio off and on. A limit the radio
  hasn't stored shows its built-in value and its bytes are kept unless you change it; a lower
  limit must stay below its upper one.
- **Receive-only channels.** The TD-H9 stores "no transmit" as TX bytes `65 66 66 66`.
  The beta read that as "split 666.66665 MHz"; it now reads as Duplex **off**, and
  setting off writes the radio's own bytes back.
- **Out-of-range settings.** A value the radio holds that CHIRP can't show (Morse never
  set, a garbled APRS callsign, …) used to leave the setting empty, and the Settings tab
  failed with `__str__ returned non-string`. It now shows a safe default and is left
  exactly as the radio has it unless you change it. Also fixed: a crash when the APRS
  symbol table byte is neither `/` nor `\`.
- **Block retries.** A block that times out or comes back wrong, or a write the radio
  doesn't acknowledge, is tried again (3 tries) instead of failing the whole transfer.
- **Prompts** describe USB-C and K1 instead of the mic connector.
- **Short answers.** A block answer with the checksum byte missing (some Bluetooth links) is
  recognised by its length, whatever the port is called. A shorter answer is an error and the
  block is read again; before, a lost byte could slip into the image unnoticed.
- **Images from the PocketCHIRP driver** (model TD-H9 (P2) and its HAM and GMRS models) open
  here as the TD-H9.

## Tests

```bash
git clone --depth 1 https://github.com/kk7ds/chirp ~/chirp-src   # CHIRP source, once
CHIRP_SRC=~/chirp-src python3 -m pytest -q test_tdh8_h9.py test_pocketchirp.py
H9_IMG=/path/to/your.img CHIRP_SRC=~/chirp-src python3 -m pytest -q test_tdh8_h9.py
```

A simulated TD-H9 speaks the programming protocol, with lost blocks and lost
acknowledgements injected, and a simulated P2.1 answers the settings block the way the
firmware does. With `H9_IMG` the tests also check a real radio image. Never commit radio
images: they hold your channels.
