# H9 OPS Desktop

One program for **Linux and Windows** with five tabs:

- **Firmware:** update the TD-H9's **main firmware** (h9flash): backs up the whole flash, writes
  only the firmware area, reads everything back and compares, and restarts the radio. Not the
  APRS chip: that's the next tab.
- **Program:** read the radio, edit its channels and every setting, and write them back, over
  USB-C or a K1 cable (h9prog). **Linux for now**, and it needs CHIRP installed; on Windows the
  tab points to CHIRP with the [H9 OPS driver](../../chirp/).
- **APRS chip:** update the TD-H9's separate APRS chip with TIDRADIO's `APRS-x.y.z.bin` (h9aprs).
  Windows; on Linux the tab checks the file only, for now (see below).
- **Maps:** make the offline map files H9 OPS uses (h9maps): pick an area and the map types,
  see how big they'll be, and save them to a folder. Copy them to the phone yourself.
- **Help:** what every channel and radio setting does, and fixes for common problems (radio not
  found, wrong mode, cable, HAM/GMRS mode), with a search box.

## Linux: install (once)

```bash
bash tools/h9flash/install.sh
```

This puts `h9ops-desktop` (and the command-line `h9flash` and `h9maps`) in `~/.local/bin` and
**H9 OPS Desktop** in the app menu,
installs `python3-tk` and `zenity` if they're missing, installs a udev rule (so it runs without sudo, and the
desktop doesn't try to mount the radio as a disk), loads the `sg` driver now and at boot, and
downloads the BR23 flash loader (pinned version, checksum checked).

For the **PROGRAM** tab, install CHIRP too, with the wheel from
[archive.chirpmyradio.com/chirp_next](https://archive.chirpmyradio.com/chirp_next/):
`bash chirp/install.sh ~/Downloads/chirp-…-py3-none-any.whl`.

## Windows

Download `H9-OPS-Desktop.exe` and run it. Nothing to install.

- Making maps needs nothing special. **Flashing needs administrator**: Windows only lets programs
  send the radio its update commands with that. Click **RESTART AS ADMINISTRATOR** on the
  Firmware tab when you're about to flash.
- The first time, Windows SmartScreen may say "Windows protected your PC": click **More info →
  Run anyway**. The file isn't code-signed; check its SHA-256 against the one published with it.
- The first time it reads a radio it downloads the BR23 flash loader (needs internet once).
- In update mode Windows may offer to **format** the radio's disk: click **Cancel**.
- It finds the radio by itself: only a USB disk that reports the JieLi BR23 chip or its UBOOT
  loader is ever used, never a hard disk or a USB stick. Then the same chip-key and flash-size
  checks as on Linux.
- Backups go to `h9-backups` in your user folder. The recent downloads list looks in
  `Downloads`, `Desktop`, `h9-firmware` and the last folder you opened.

## Update mode

Radio off, USB-C cable in the side of the radio, then hold **PTT + 3** while turning it on.
Plug it straight into the laptop, not through a hub. Charge the battery first.

## The window

Open **H9 OPS Firmware Flasher** from the app menu (or run `h9flash-gui`); on Windows, the `.exe`.

- **FIRMWARE**: the newest `.fw` download is loaded and checked as soon as the window opens.
  RECENT DOWNLOADS lists the five newest `.fw` files from Brave's downloads (`~/snap/brave`),
  `~/Downloads`, `~/h9-firmware`, `~/Desktop` and the last folder you opened; click one to load
  it. A new download while the window is open is loaded by itself (noted in the log). Links
  aren't followed and hidden folders (browser profiles) aren't searched. OPEN… uses Ubuntu's
  own file window (zenity) and remembers the folder. UPDATE stays off unless the file passes.
- **RADIO**: finds the radio by itself when it enters update mode and runs PROBE.
  - PROBE asks the radio its name only.
  - READ INFO loads the flash loader into RAM and reads the chip key and flash size.
  - BACK UP… saves the whole flash.
  - None of the three write to flash. A radio with the wrong key or flash size shows
    WRONG RADIO and UPDATE stays off.
- **UPDATE**: the same steps as `h9flash flash`, with a progress bar and a confirm window first
  that names the file.
- **LOG**: everything it did, same wording as the command line.

## Program

Radio on normally (not update mode), USB-C cable in, CHIRP closed.

1. **READ RADIO.** A copy goes to `h9-backups` in your home folder every time.
2. Change what you like. Nothing reaches the radio yet; changed settings turn amber.
   - **CHANNELS:** double-click to edit, Ctrl or Shift-click several to edit them together; add,
     delete, copy, paste, move, sort, undo and redo. **IMPORT CSV…** reads CHIRP's columns
     (RepeaterBook's CHIRP export too).
   - **RADIO SETTINGS:** everything the CHIRP driver knows, with the P2 firmware settings first and
     the 25 FM presets. **Find** narrows the list; click a name for what it does.
   - **APRS SETTINGS:** APRS, digipeater and GPS.
3. **WRITE TO RADIO.** It saves the radio as it is, writes, reads it back and compares. If the
   radio changed since you read it, it asks first; if it's in another mode (Normal, HAM, GMRS), it
   refuses.

**OPEN .IMG…** and **SAVE .IMG…** use CHIRP's own image files, so either program opens the
other's. Normal/HAM/GMRS mode is changed on the radio (hold PTT + \* while turning it on), which
can wipe the programming: save an image first.

The work is done by `h9prog_worker.py` with CHIRP's Python and the H9 OPS driver
([`chirp/tdh8.py`](../../chirp/)); `H9OPS_CHIRP_PYTHON` picks another Python.

## APRS chip

The TD-H9's APRS side is its own small ARM chip with its own firmware: TIDRADIO's
`APRS-x.y.z.bin` (not a `.fw`). Updating it doesn't touch the main firmware or the radio's
settings. **The update works from Windows; on Linux this tab only checks the file** (see below).

1. **APRS FIRMWARE.** The newest `APRS*.bin` in your downloads is loaded for you (or **OPEN…**).
   It's checked: size, and that it's an ARM program built for the APRS chip; a `.fw` is refused.
   The SHA-256 shows underneath.
2. **APRS update mode.** Radio off, USB-C cable in, **hold PTT + 7** while turning it on (APRS
   update screen). The radio's COM port shows in **PORT**, marked **TD-H9**.
3. Tick **The radio was turned on holding PTT + 7**. Normal mode uses the same port, so the
   window can't tell the two apart: that's what the tick is for. Unplugging clears it.
4. **UPDATE.** The file goes in 128-byte blocks; the radio answers each one and confirms at the
   end. The radio then says the update was successful and restarts by itself. Check
   *Menu → Radio Info → APRS Info*.

If the radio doesn't answer the first block, nothing was sent (not in APRS update mode). If an
update stops part way, or a radio ever shows *APRS Info: Querying...*, put it in APRS update mode
again and run the update again from Windows. [H9-APRS-Updater](../aprs-updater/) does the same
update in a small PowerShell window, if you'd rather not use this tab.

TIDRADIO's protocol has no read-back, so like their updater this checks the radio's answer to
every block and the final "done", not the chip's contents. The COM port is opened the way the
Windows updaters open it (38400 8N1, DTR and RTS on; DTR off at the end).

**Linux.** Updates sent from Linux left the radio at *APRS Info: Querying...*, while the same
file sent from Windows works, and USB captures of both look the same. Until that's understood the
tab only checks the file on Linux. For testing only, if you can recover the radio from Windows:
`h9aprs flash APRS-1.0.15.bin --experimental`, or start H9 OPS Desktop with
`H9OPS_APRS_SEND=1`. On Linux it talks to the radio straight over USB, not through `cdc_acm`
(which polls the radio's notification endpoint every few ms with failing transfers; Windows polls
it once), and sends the same requests Windows does. That alone didn't fix it.

## Maps

1. **Area.** Type or paste a place: coordinates (`37.87, -109.34`), a box (west,south,east,north,
   as [bboxfinder.com](https://bboxfinder.com) gives it: **PICK ON A MAP…** opens it), a Google
   Maps or OpenStreetMap link, or the text from H9 OPS → **Get a map for your area**. For a point,
   pick 15, 40 or 100 miles each way (or type your own). The box and its size show underneath.
2. **Maps.** Tick any of:

   | Map | What | Source | Detail (zoom) |
   |---|---|---|---|
   | Street map | roads, trails, tracks, water, places | Protomaps' daily world map, from OpenStreetMap; worldwide | 13–15 |
   | Terrain | hill shading, contours, elevation readout | Mapterhorn; worldwide | 10–12 |
   | USGS topo | topographic map sheets | USGS The National Map (public domain); US only | 13–16 |
   | Satellite | aerial photos | USGS The National Map (public domain); US only | 13–16 |

   **ESTIMATE SIZES** shows the tiles and size of each before downloading anything.
3. **MAKE MAPS** saves `<name>-street.pmtiles`, `-terrain.pmtiles`, `-topo.mbtiles`,
   `-satellite.mbtiles` in the folder (default `h9-maps` in your home folder). **STOP** stops;
   topo and satellite carry on where they stopped next time. **Presets** remember an area and
   its maps by name.
4. **Copy the files to the phone**, then in H9 OPS: **⋮ → Map file… → Choose the map file…**
   for the street map, and **Map file… → Terrain** for terrain, topo or satellite (one at a time).

How: street map and terrain are cut out of the big world files with ranged downloads (only the
index pages and the tiles inside your area come down), written as a new PMTiles file and read
back so every tile is checked. Topo and satellite come square by square, four at a time.

Rough sizes for a 30 × 30 mile area in open country: street map 3 MB (zoom 15), terrain 10 MB
(12), topo 60 MB (15), satellite 100 MB (15). Cities and more detail make bigger files.

## Command line

```bash
h9maps --area "37.87, -109.34" --miles 40 --street 15 --terrain 12 --estimate   # sizes only
h9maps --area "37.87, -109.34" --miles 40 --street 15 --terrain 12 --name abajos # make them
h9aprs check APRS-1.0.15.bin           # check an APRS chip file (nothing is sent)
h9aprs ports                           # serial ports, the TD-H9's first
h9aprs flash APRS-1.0.15.bin --experimental   # testing only: see "APRS chip"
h9flash probe                          # is the radio there, and what does it call itself (name only)
h9flash check TD-H9-V1.0.38.P1.fw      # check a file (no radio needed)
h9flash info                           # identify the radio (writes nothing to flash)
h9flash backup ~/TD-H9-4795.bin        # save the whole 1 MiB flash
h9flash flash TD-H9-V1.0.38.P1.fw      # back up, write, read back and compare, restart
```

After `info` or `backup`, turn the radio off and on to leave update mode. `flash` restarts it
for you (`--no-reset` to stay in update mode).

## What it does, and what it won't do

`flash`:

1. Checks the `.fw` file: header and entry checksums, chip `AC695X`, and that `flash.bin` is
   exactly 0xDA000 bytes.
2. Finds the radio (Linux: JieLi USB ID `4c4a`, or a disk named UBOOT/DEVICE/UDISK; Windows: a USB
   disk reporting BR23 or UBOOT) and checks it reports the BR23 chip family.
3. If the radio is in the chip's ROM update mode (`UBOOT1.00`), uploads the BR23 flash loader
   into its RAM and starts it. Nothing is written to flash for this.
4. Reads the chip key and flash ID. It refuses to go on unless the key is `0xF181` (what TD-H9
   firmware is built for) and the flash is 1 MiB.
5. Saves the whole flash to `~/h9-backups/TD-H9-flash-<date>.bin`.
6. If the radio already has exactly this firmware, writes nothing. Otherwise it erases
   0x000000–0x0D9FFF (64K blocks up to 0x0CFFFF, then 4K sectors), writes `flash.bin`
   there, reads it all back and compares. Any sector that doesn't match is erased and written
   again, then checked again.
7. Restarts the radio.

It never touches 0x0DA000 and up (channels and settings, Bluetooth info, the radio's key/MAC),
never erases the whole chip, and never writes the chip key. Those limits are enforced in the
code that sends the commands, not just in the plan.

If something goes wrong mid-update, don't turn the radio off: run the same command again. The
update mode is in the chip's ROM, so it can always be retried, or the stock
`TD-H9-V1.0.38.fw` written back.

## Tested on real hardware

2026-12-15, TD-H9-4795, Ubuntu laptop:

- Update mode (PTT + 3) shows up as USB `4c4a:2342`, disk name `BR23UBOOT1.00` (the chip's ROM
  update mode), as `/dev/sgN`.
- The BR23 flash loader uploads and runs. Chip key `0xF181`, flash ID `0x856014` (1 MiB),
  transfer size 4096 bytes.
- Two full backups were byte-identical.
- Stock `TD-H9-V1.0.38.fw` written, verified and restarted; then P2 the same way.

2026-12-16, Windows 11 PC, flasher 0.4.2 `.exe`:

- Found by itself as `\\.\PhysicalDrive2` (reports `BR23 / UBOOT1.00`). Loader downloaded once,
  uploaded and run; chip key `0xF181`, 1 MiB flash, 4096-byte transfers.
- Windows makes the odd transfer fail (error 31, a few per megabyte, at random addresses): each
  is retried and goes through. Backups matched; P2.1 and then P2.4 were written and verified.

Tests against a simulated radio: `python3 -m pytest -q tools/h9flash/` (the window tests need
a display, e.g. `xvfb-run`). `test_h9flash_win.py` checks the Windows pass-through structures and
runs a whole update through them with a simulated Windows; on Windows it also talks to the
machine's own disks, read-only. The Windows `.exe` is built and tested on a Windows machine by
`.github/workflows/h9flash-windows.yml`.

If it fails on another laptop: `lsusb`, `sudo dmesg | tail -20` and the log from the window.
If the window says NO PERMISSION, run install.sh again and replug the radio.

## Credits

`pmtiles_tile.py` is from Protomaps' [pmtiles](https://github.com/protomaps/PMTiles) Python package
(BSD 3-Clause; licence in the file).

The JieLi UBOOT/loader command layouts, the MengLi key decoding and the SG_IO approach follow
[jl-uboot-tool](https://github.com/kagaimiq/jl-uboot-tool) by kagaimiq (MIT licence).
`h9flash get-loader` downloads that project's `br23loader.bin` from a pinned commit; it isn't
stored in this repo.
