# H9 OPS Firmware Flasher (h9flash)

Update the TD-H9's **main firmware** from **Linux or Windows**: backs up the whole flash, writes
only the firmware area, reads everything back and compares, and restarts the radio. Not the APRS
chip: that has its own tool.

Free software under the GPL-3.0, like the rest of H9 OPS.

## Linux: install (once)

Get the repository ([download ZIP](https://github.com/Deadly447/H9-OPS/archive/refs/heads/main.zip)
or `git clone https://github.com/Deadly447/H9-OPS`), then from its folder:

```bash
bash tools/h9flash/install.sh
```

This puts `h9flash` and `h9flash-gui` in `~/.local/bin` and **H9 OPS Firmware Flasher** in the app menu,
installs `python3-tk` and `zenity` if they're missing, installs a udev rule (so it runs without sudo, and the
desktop doesn't try to mount the radio as a disk), loads the `sg` driver now and at boot, and
downloads the BR23 flash loader (pinned version, checksum checked).

## Windows

Download `H9-OPS-Firmware-Flasher.exe` from the newest **Firmware Flasher** release on the
[Releases page](https://github.com/Deadly447/H9-OPS/releases) and run it. Nothing to install.

- It asks for **administrator** permission when it opens: Windows only lets programs send the
  radio its update commands with that.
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

## Command line

```bash
h9flash probe                          # is the radio there, and what does it call itself (name only)
h9flash check TD-H9-V1.0.38.P1.fw      # check a file (no radio needed)
h9flash info                           # identify the radio (writes nothing to flash)
h9flash backup ~/TD-H9-backup.bin      # save the whole 1 MiB flash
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

2026-12-15, Ubuntu laptop:

- Update mode (PTT + 3) shows up as USB `4c4a:2342`, disk name `BR23UBOOT1.00` (the chip's ROM
  update mode), as `/dev/sgN`.
- The BR23 flash loader uploads and runs. Chip key `0xF181`, flash ID `0x856014` (1 MiB),
  transfer size 4096 bytes.
- Two full backups were byte-identical.
- Stock `TD-H9-V1.0.38.fw` written, verified and restarted; then P2 the same way.

2026-12-16, Windows 11 PC, the `.exe`:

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

The JieLi UBOOT/loader command layouts, the MengLi key decoding and the SG_IO approach follow
[jl-uboot-tool](https://github.com/kagaimiq/jl-uboot-tool) by kagaimiq (MIT licence).
`h9flash get-loader` downloads that project's `br23loader.bin` from a pinned commit; it isn't
stored in this repo.
