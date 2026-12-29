# Changelog

## 1.5.0

Everything new here is in H9 OPS IS. H9 OPS gets the same version number and works as before.

### H9 OPS IS: iGate
- **iGate** (Settings → APRS-IS, off by default): what your radio hears goes on to APRS-IS, with
  your callsign as the iGate. Receive-only: nothing from the internet is transmitted because of it.
- **Held back:** NOGATE and RFONLY packets, packets that came from the internet, questions to every
  station, your own packets repeated by a digipeater, placeholder callsigns, and messages to you
  while "Keep my messages off the internet" is on.
- **Never late:** with no connection a packet is skipped, not kept for later.
- The Log marks each packet IGATED, HELD or MISSED; tap one to see why. The APRS-IS status line
  counts them.
- **Server by region** (Settings → APRS-IS): pick North America, South America, Europe and Africa, Asia,
  or Australia and New Zealand, so the app doesn't land on a server across the world. Or type your own.
- **Beacon page:** the automatic beacon comes first, with **Off** as its first choice.
- **Fixed:** packets from APRS-IS were saved without saying so: after an app restart, and in exported
  packet logs, they looked like the radio had heard them directly. (Ones saved before stay that way.)
- **Fixed:** an overlong line from an APRS-IS server is thrown away as it arrives, instead of filling
  the phone's memory; and a line that arrives in two parts no longer loses its first half.

## H9 OPS Desktop 0.7.0

- **PROGRAM tab (Linux):** program the TD-H9 from the same tool that flashes it, over USB-C or a
  K1 cable. Read the radio, change it, write it back; it saves the radio first, then reads it
  back and compares. Needs CHIRP installed (`chirp/install.sh`). On Windows the tab points to CHIRP.
  - **Channels:** every per-channel option, edit several at once, copy, paste, move, sort, undo;
    CSV import (CHIRP's columns, RepeaterBook's CHIRP export) and export; HAM and GMRS mode.
  - **Radio settings:** all of them, with the P2 firmware settings and 25 FM presets, and a Find box.
  - **APRS settings:** APRS, digipeater and GPS.
- **HELP tab:** what every setting does, radio modes, and fixes for "radio not found" and other
  common problems, with search. Click a setting's name in PROGRAM to jump to it.
- **Setup guide:** firmware P2.6 is the one to download. P2.5 stays in the repository.

## 1.4.6

### H9 OPS IS: beacon
- **Smart beaconing you can tune** (Settings → Beacon → Smart beaconing): *Classic* (as before),
  *More often* (driving: every minute at 80 km/h and up, 10 min parked, earlier at corners; on
  foot: every 2 min, 10 min standing), or *My own numbers* for the fast and slow speed (km/h or
  mph) and rate and the corner angle.
- **A notification after each automatic beacon**: "radio ✓ · APRS-IS ✓", or which half didn't
  go and why. A failure that repeats shows once, then every 30 minutes; it can be turned off on
  the Beacon page. The APRS-IS status line shows the last beacon too, also when none went out.
- **The Beacon page warns on the spot** when beacons can't reach APRS-IS ("Keep my messages off
  the internet" on, passcode not accepted, APRS-IS off) or the radio (its PIN not saved).
- After an automatic beacon that went nowhere, the next try waits 2 minutes (it was every 30 s).

## 1.4.5

- **The radio card closes as you scroll.** Scrolling the Stations, Messages or Log list closes
  the card from the bottom up, in step with your finger, down to its top line (link state and
  battery); the tabs and filter rows move up with it. Back at the top it's open again. Let go
  half-way and it glides to open or closed. Tap the one-line card to go back to the top.
- A row no longer stays highlighted when a swipe starts on it.

## 1.4.4

- **Firmware version.** The radio card shows the radio's firmware (`P2.6`, `P2.5` ...; P2 to
  P2.3 don't say, so "P2–P2.3"), with "(P2.6 out)" when a newer one is available. Tap the card
  for the full version (`V1.0.38.P2.6`). Exported logs include it, and Program radio says
  which firmware the radio has when P2 settings over Bluetooth need P2.6.
- After programming over Bluetooth, the app waits 2 s before reconnecting, so Android has let
  go of the programmer's connection (the first try was sometimes refused).

## 1.4.3

- **Firmware P2.6 is tested on a radio** (2026-12-22): flashed and working. P2.5 stays
  available.
- **Stations: All · RF · Via.** RF is every station your own radio heard and passed to the
  phone, straight from the station or through a digipeater (or gated onto RF by an iGate).
  Via is what came from APRS-IS (H9 OPS IS). In 1.4.1–1.4.2, "Direct" left out digipeated
  stations and put them under Via.

## 1.4.2

### H9 OPS and H9 OPS IS: Program radio

- **Band limits.** Radio settings → **Band Limits & TX**: the VHF and UHF transmit range limits the TD-H9 stores (18.0-600.0 MHz, 0.1 MHz steps), with the 200 TX, 350 TX and 500 TX switches now in the same place. Stock firmware V1.0.38 reads these limits at power-on and uses them only in Normal mode (HAM mode always uses 136-174 / 400-520 MHz; GMRS has its own channels), so a change takes effect after the radio is turned off and on. A limit the radio hasn't stored shows its built-in value and is left as it is unless you change it; a lower limit has to stay below its upper one.
- **Restoring a file or backup is compared with the radio first.** Write reads the radio and shows what would change (channels added, changed or cleared, settings old → new) before anything is written; a file for another model or mode (a GMRS image on a Normal radio, say) is refused. After a normal read and edit, Write also stops if the radio changed since it was read (on the keypad, say), so it can't undo those changes; tap Write again to see the difference.

### CHIRP driver (h9ops.4)

- **TD-H9 Specific → Band Limits & TX**: the same four limits in desktop CHIRP and PocketCHIRP, with the 200/350/500 TX switches moved there. Unstored limits keep the radio's bytes.

## 1.4.1

### H9 OPS and H9 OPS IS

- **Stations: All · Direct · Via.** **Direct** is stations your own radio heard on RF, straight
  from the station: no digipeater, not gated in by an iGate. **Via** is everything else:
  digipeated, iGated, and in H9 OPS IS everything from APRS-IS. A station stays under Direct
  while one of its last 30 packets was heard direct, so a later APRS-IS or digipeated copy
  doesn't move it. The choice is remembered.
- **Program radio writes to the developer log** (Settings → developer log): which link, the
  phone and Android version, the radio found and its signal, the Bluetooth link size and
  subscriptions, the radio's model and firmware features, each handshake or block retry and
  why, the write plan, the PIN answer, every read-back check, and the exact error. Export the
  log after a failed write and it shows where it stopped. (It logs whether a PIN is saved and
  how many digits, never the PIN.)

## 1.4.0

### H9 OPS and H9 OPS IS: program the radio from the app

- **⋮ → Program radio…** (also in Settings → Tabs and shortcuts): read the radio over
  Bluetooth (firmware P2.5 or later) or USB-C, edit its channels, import a CHIRP CSV (a route
  list, RepeaterBook's CHIRP export, a CHIRP export), change any radio setting CHIRP has, and
  write it back. Without a computer or CHIRP.
- Every read and every write is backed up first (**Backups**); a write sends only what changed
  and reads it all back to check. **Open** and **Save** use CHIRP `.img` files.
- **Import CSV** puts channels in the first empty channels or at the file's own numbers, with a
  preview of where each one goes, what it replaces and every row left out and why. It imports
  exactly as CHIRP does: checked byte for byte against CHIRP itself on every build.
- **Radio settings**: all of CHIRP's (menus, buttons, DTMF, Bluetooth, GPS, APRS ...), grouped as
  in CHIRP, plus the P2 firmware settings. Measured from the CHIRP driver and checked against
  it. A value the radio holds that isn't one of the options shows as `?` and is kept.
- Over Bluetooth the app's radio link pauses while programming (the radio takes one phone
  connection) and reconnects when it's done. With a radio PIN set, writing uses the PIN saved
  in the app. P2 settings are written over USB-C; over Bluetooth they need P2.6.
- Tested on a radio (P2.5, 2026-12-20): reading and writing over Bluetooth.
- No new permissions in H9 OPS (still no internet); USB-C programming uses Android's USB host,
  which asks when the radio is plugged in.

## Firmware P2.6

- **P2 settings over Bluetooth.** Scan Speed, APRS Mute, SQ Tail, RX Filter, PTT Beep and MDC
  can now be written over Bluetooth (PocketCHIRP, and the phone programmer coming to H9 OPS),
  not only over USB. With P2.5 a Bluetooth write of those settings went to a spare flash area
  and didn't change them. With a radio PIN set, they need the PIN like any other write.
- Nothing else changes from P2.5: the firmware differs from it in four places (the Bluetooth
  write path, one feature bit apps read, the version text, and a 10-byte routine in unused
  space), checked by unpacking both and comparing. Radio Info shows `V1.0.38.P2.6`.
- **New, not yet tested on a radio** (emulator-tested). P2.5 stays available and is tested.
- Download [`TD-H9-V1.0.38.P2.6.fw`](TD-H9-V1.0.38.P2.6.fw), or make it with
  [`firmware/p26-patcher.html`](firmware/p26-patcher.html) or
  [`firmware/patch_p26.py`](firmware/patch_p26.py) (SHA-256
  `7971612f937e2cf3ac743435ad214844d8d7859ea7247f31068a5837382f890d`).

## CHIRP driver h9ops.3

- The P2 settings are written back only when they changed, and over Bluetooth only on P2.6.
- A DTMF code byte that isn't a DTMF digit no longer breaks the Settings tab.

## Firmware P2.5

- **Programming over Bluetooth.** A phone can read and write the radio's channels and settings
  over Bluetooth LE with CHIRP's protocol, on service `AE30` (write `AE01`, replies on `AE02`):
  for PocketCHIRP with the H9 OPS PocketCHIRP driver, and the phone programmer coming to H9 OPS.
  Stock did this through TIDRADIO's phone-app service, which P2 replaced with the Bluetooth KISS
  TNC, so P2 to P2.4 couldn't be programmed over Bluetooth.
- **PIN for programming.** With a radio PIN set, writing over Bluetooth needs the PIN first
  (`H9PP` + PIN on the KISS service, reply `U`); the unlock ends when the phone disconnects or
  60 s after the last block written. Reading never needs it. No PIN: open, as in stock.
- Nothing else changes: the radio, H9 OPS and CHIRP over USB work as with P2.4. Radio Info shows
  `V1.0.38.P2.5`. Download [`TD-H9-V1.0.38.P2.5.fw`](TD-H9-V1.0.38.P2.5.fw), or make it with [`firmware/p25-patcher.html`](firmware/p25-patcher.html) or
  [`firmware/patch_p25.py`](firmware/patch_p25.py) (SHA-256 `b140b34b64ed4723a8707c9bae8f8f6ee0360a6a981ae6bcd218284a82a7248c`).
  Tested on a radio (2026-12-20): reading and writing over Bluetooth.

## 1.3.6

### H9 OPS and H9 OPS IS

- **Settings → Units:** imperial (mi, ft, mph, in) or metric (km, m, km/h, mm), and °F or °C,
  set separately. Speeds, heights, distances, weather and its graphs, alert areas, tracks,
  position rounding, SmartBeaconing text, the map-size picker, and the map's elevation and
  contour lines (10 m steps in metric) follow it. Display only: packets, history and exports
  keep APRS's own units.

## 1.3.5

### H9 OPS IS

- **Runs with the app closed.** While APRS-IS or the automatic beacon is on, they keep running
  in the background with an "APRS-IS" notification (status, and Turn off), so messages arrive
  and beacons go out with the app closed. They come back after the phone restarts.
- Settings → APRS-IS: a button to let H9 OPS IS run unrestricted on battery, so Android doesn't
  pause it while the phone sleeps.

### H9 OPS

- No changes (same version number as H9 OPS IS).

## 1.3.4

- **H9 OPS:** back to never acking messages an iGate brings from the internet (as before 1.3.3):
  H9 OPS isn't meant to be on the internet.
- **H9 OPS IS:** keeps 1.3.3's acks: with "Keep my messages off the internet" off, messages
  from internet stations are acked over the radio too (the iGate carries the ack back), as well
  as over APRS-IS.

## 1.3.3

### H9 OPS and H9 OPS IS (H9 OPS IS only from 1.3.4)

- **Acks for messages from internet stations over the radio.** A message an iGate brings from
  APRS-IS (a third-party packet) is now acknowledged when "Keep my messages off the internet"
  is off, so the iGate carries the ack back and the sender stops retrying. With it on (NOGATE)
  they still aren't acked: the ack couldn't get back.

## 1.3.2

### H9 OPS

- **Send beacon now** (⋮ menu, and Settings → Beacon): your position for everyone, over the
  radio, once, when you tap it. Symbol, comment, rounding, course, speed, altitude or a fixed
  position in **Settings → Beacon**; your path from Settings → Station (NOGATE when it's set).
  Shows on your own list and map as `SENT · RF`. H9 OPS still never beacons by itself.

### H9 OPS IS

- **Beacons over the radio too.** Settings → Beacon → **Send over**: the radio (no internet
  needed), APRS-IS, or both. Send beacon now asks which when both are possible. The automatic
  beacon over the radio keeps going with APRS-IS off.
- Own beacons show as `SENT · RF`, `SENT · APRS-IS` or `SENT · RF + APRS-IS`.
- The beacon settings moved from the APRS-IS page to **Settings → Beacon** (nothing to set
  again).

## 1.3.1

### H9 OPS IS

- **Acks for messages from APRS-IS.** With "Send to APRS-IS" off and the beacon on, messages
  that reached you over APRS-IS were never acked, so the sender kept retrying. Acks and
  rejects now go to APRS-IS whenever you're logged in with your passcode and "Keep my messages
  off the internet" is off. The status line says when messages from APRS-IS can't be acked.

### H9 OPS

- No changes (same version number as H9 OPS IS).

## 1.3.0

### H9 OPS IS: the APRS-IS edition (new app)

A second app from the same code: everything in H9 OPS plus APRS-IS. It installs next to H9 OPS
(`io.github.deadly447.h9ops.is`, blue icon). Release tag `is-v1.3.0`, file `H9-OPS-IS-1.3.0.apk`.
Details: [README → H9 OPS IS](README.md#h9-ops-is-aprs-is-edition).

- **APRS-IS receive:** stations, weather, objects and messages around you, on the same lists and
  map as the radio. Range 1 to 500 km around your fixed position, the phone, or the map; your
  own APRS-IS filter on top; 2000 stations kept. Default server `rotate.aprs2.net`.
- **Labels:** `APRS-IS`, `APRS-IS · GATE`, `RF DIRECT`, `RF · VIA …`, `SENT · APRS-IS`.
- **Optional sending** to APRS-IS (messages, acks, objects, bulletins, shared positions), with
  your passcode.
- **Beacon to APRS-IS:** fixed interval or SmartBeaconing (driving, on foot), rounding, course,
  speed, altitude, fixed position; **⋮ → Send beacon now**. Your beacon shows on your own list
  and map.
- **"Your packet was heard"** notifications, and aprs.fi / QRZ.com links on stations.
- **Online map:** OpenStreetMap, USGS Topo or your own tiles as the main map, offline map
  underneath, tiles kept on the phone (200 MB default).
- Bottom line shows the APRS-IS link (OFF / CONNECTING / RX ONLY / ON).
- Packets from APRS-IS reach the screen once a second in a batch, so busy areas stay smooth.

### H9 OPS

- **Settings as pages:** a list of sections (Station, Map, Radio, Tabs and shortcuts, Data and
  developer), each with a summary and its own page and Save. Unsaved changes are asked about;
  long notes sit behind **What's this?**.
- **Raw GPS (NMEA) and Maidenhead grid-square positions** are decoded.
- If the app stops with an error, the error is written to the developer log (even with
  developer mode off), so an export shows what happened.
- Still no internet permission: the build fails if an H9 OPS APK ever has it.

## APRS decoder beta (D7beta1)

- **`APRS-1.0.15-D7beta1.bin`**: TIDRADIO's APRS chip firmware 1.0.15 with the rewritten "D7"
  packet decoder, tested on real APRS traffic since November. Optional; flashed on Windows with
  PTT + 7 and H9 OPS Desktop's APRS CHIP tab or H9 APRS Updater. APRS Info shows `D7beta1`.
  Details and how to go back: [firmware/README.md](firmware/README.md#aprs-decoder-beta-aprs-chip).
- TIDRADIO's official **`APRS-1.0.15.bin`** is in the repository too, for going back to stock.
- H9 OPS Desktop 0.6.1's APRS CHIP tab has flashed the beta on a radio (Windows).

## H9 OPS Desktop 0.6.1

- **APRS CHIP tab updates the APRS chip on Windows.** Pick the radio's COM port (the TD-H9 is
  listed first), tick PTT + 7, **UPDATE**. The COM port is opened the way the Windows updaters
  open it. On Linux the tab still checks the file only.

## H9 OPS Desktop 0.6.0 and H9 APRS Updater

- **H9 APRS Updater** ([`tools/aprs-updater/`](tools/aprs-updater/)): updates the TD-H9's
  separate APRS chip with TIDRADIO's `APRS-x.y.z.bin` from **Windows** (radio on with PTT + 7).
  A small PowerShell window: nothing to install.
- **H9 OPS Desktop: APRS CHIP tab** (between Firmware and Maps). Checks an `APRS-x.y.z.bin`
  (size, that it's built for the APRS chip, refuses a `.fw`) and shows its SHA-256. Sending the
  update from H9 OPS Desktop is off for now: updates from Linux left the radio at *APRS Info:
  Querying...*, though the same file from Windows works. Use H9 APRS Updater for the update.
- Linux installer: the radio's serial port is kept away from ModemManager, and the logged-in user
  can use it without the `dialout` group.

## H9 OPS Desktop 0.5.0

- The Firmware Flasher is now **H9 OPS Desktop**, with two tabs: **Firmware** (the flasher, as
  before) and **Maps**.
- **Maps:** pick an area (coordinates, a box, a Google Maps or OpenStreetMap link, or the text
  from H9 OPS → Get a map for your area) and tick **street map** (OpenStreetMap, worldwide),
  **terrain** (worldwide), **USGS topo** or **satellite** (US only), each with a detail level.
  It shows the sizes before downloading, makes the files in a folder and checks every tile it
  wrote. Copy them to the phone and choose them in H9 OPS. Presets remember areas.
- Windows: opens without administrator; the Firmware tab has **Restart as administrator** for
  flashing. The `.exe` is `H9-OPS-Desktop.exe` on the Releases page.

## Firmware Flasher 0.4.3

- **H9 OPS Firmware Flasher** ([`tools/h9flash/`](tools/h9flash/)): updates the TD-H9's
  main firmware from **Linux or Windows**. It backs up the whole flash first, writes only
  the firmware area (channels and settings are never touched), reads everything back and
  compares, and restarts the radio. It refuses a radio whose chip key or flash size isn't a
  TD-H9's, and a `.fw` file that fails its checks.
- Finds the radio by itself in update mode, loads your newest `.fw` download, and lists
  recent ones to pick from.
- Windows: one `.exe` from the Releases page (asks for administrator). Linux: an installer
  with an app-menu entry and a udev rule, so no sudo is needed.

## Firmware P2.4

- **PTT Beep** (**Analog Set → PTT Beep**): a short beep in your own speaker
  when you press PTT, before the radio keys up. Not sent on the air.
- **MDC-1200 PTT ID** (**Analog Set → MDC**): a Motorola-style ID burst with
  your unit ID at the start of each transmission, the end, or both. Unit ID
  0000–9999 and a 200–800 ms lead are set in the same menu. Only voice
  transmissions you key with PTT get a burst; APRS packets from the radio or
  the app never do.
- **Bluetooth KISS input:** bytes before a frame are dropped (so they can't use
  up a PIN unlock), and several frames in one write all go through.
- **Version request:** the radio tells apps its firmware version, for coming
  app versions.
- The user manual QR codes are gone from **Radio Info**, to make room.
- Radio Info shows `V1.0.38.P2.4`. Make it with
  [`firmware/p24-patcher.html`](firmware/p24-patcher.html) or
  [`firmware/patch_p24.py`](firmware/patch_p24.py). The app works the same
  with P2, P2.1, P2.2 and P2.4.
- **CHIRP driver** (h9ops.2): PTT Beep, MDC Send, MDC Lead and MDC ID under
  **Settings → P2 Firmware** on P2.4.

## Firmware P2.2

- **Settings saved only when they change:** confirming Scan Speed, APRS Mute,
  SQ Tail or RX Filter with the value already set no longer rewrites the
  radio's settings memory (which also holds the radio PIN).
- Internal tidying: the APRS mute check on channel B now lives in one place.
  It works as before.
- Radio Info shows `V1.0.38.P2.2`. The app and the CHIRP driver work the
  same with P2, P2.1 and P2.2.

## Firmware P2.1

- **CHIRP settings:** Scan Speed, APRS Mute, SQ Tail and RX Filter can be read
  and set from CHIRP (**Settings → P2 Firmware**), with the new
  [CHIRP driver](chirp/). Changes apply on the radio at once; the radio PIN is
  never sent.
- **CHIRP uploads over USB-C and K1:** APRS, GNSS, SMS and Morse settings now
  stick. Stock firmware garbles them over a cable (it writes that part of its
  memory without erasing it first).
- Radio Info shows `V1.0.38.P2.1`. The app works the same with P2 and P2.1.
- **CHIRP driver** ([`chirp/`](chirp/)): Fred Trimble's TD-H9 test driver with
  P2.1 settings, receive-only channels read as Duplex off, a fix for the
  Settings tab failing on settings the radio holds out of range, and retries.
  Linux installer included; on Windows, load it with File → Load Module.

## 1.2.3

- **Packet frequency:** each packet is tagged with the frequency of the radio's
  APRS receive channel when it arrived, for example `144.410 · VIA RIDGE` in
  the packet log and "heard direct on 144.39 MHz" in its details. It's kept in
  the history and in exports. Needs firmware P2 or later; with older firmware
  packets simply show no frequency.
- The radio card (battery, channels) refreshes every 30 seconds instead of
  every minute, so a channel change shows up sooner.

## 1.2.2

- Stations relayed from the internet by an iGate (for example SMS messages)
  show NET · and the iGate's name instead of DIRECT.

## 1.2.1

- A topo or terrain file (MBTiles, or picture PMTiles) chosen as the street
  map is now added under Terrain by itself, instead of being refused.

## 1.2.0

- **Terrain on the map:** hill shading, contour lines (every 40 ft zoomed in,
  200 ft index lines, up to 1,000 ft zoomed out) and the elevation under a
  crosshair in the middle of the map. It comes from a second offline file:
  **⋮ → Map file… → Get terrain for your area…** gives the command for
  Mapterhorn's free elevation data (about 15 m detail). **⛰** on the map shows
  or hides it.
- **Topo maps:** a picture map (PMTiles or MBTiles of PNG, JPEG or WebP, for
  example a USGS topo map exported from QGIS) can be added under Terrain
  instead, and is shown over the street map. See [MAPS.md](MAPS.md#terrain).

## 1.1.2

- New app icon in the app's own look: "H9" inside the radio card's corner
  brackets, white and amber on black. Themed icons on Android 13+ work too.

## 1.1.1

- No changes to the app. Store listing and screenshots for F-Droid
  (`fastlane/metadata`), an Obtainium guide, the roadmap, and the P2
  firmware patcher are in this release.

## 1.1.0

- **Map tab:** stations on an offline map (a Protomaps PMTiles file for your
  area), with details, Navigate, trails, full screen, and a one-line radio
  card while it's open. **⋮ → Map file… → Get a map for your area…** gives the
  exact command for your area, sends it to your computer, and links to the
  free pmtiles tool and the guide ([MAPS.md](MAPS.md)). The app still has no
  internet access. Without a map, stations show on a plain grid.
- **Map overlays:** GPX, KML and KMZ trail plans and search areas.
- **Smart timed positions:** 🚗 Smart and 🚶 Smart in 📍 → Every….
- **Weather:** 30-day history of the weather stations heard, as cards with
  the nearest town and temperature, and small graphs.
- **Alerts** (watched callsigns, areas, emergency packets), **objects** and
  **bulletins**.
- **Two rows of tabs and buttons**, a shorter ⋮ menu, and **Settings → Tabs
  and shortcuts…** to arrange them.
- Packet history kept for 30 days; export by time range.

## 1.0.0

First public release.

- Lists the APRS stations a TD-H9 hears, with a raw packet log, station
  details (position, weather, telemetry, recent packets) and exports.
- APRS text messaging through the radio: acknowledgements, retries, delivery
  ticks, quiet mode and NOGATE.
- Send your position to one station as a message, exact or rounded, once or
  on a timer.
- Track recording with GPX export.
- Radio card: link state, battery, and channels A and B (frequency, channel,
  power, bandwidth, APRS), read from the radio every minute.
- Radio PIN, TX delay, developer log and night red.
- Needs H9 OPS firmware P2 on the radio.
