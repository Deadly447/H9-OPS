# H9 OPS

**H9 OPS** (H9 Operations Suite) is a small, private Android app for the
TIDRADIO TD-H9 handheld. The radio decodes APRS itself and passes each packet
to the phone over Bluetooth LE; H9 OPS lists the stations it hears, keeps a raw
packet log, shows the radio's battery and channel settings, and sends and
receives APRS text messages through the radio. It also shows stations on an
offline map, keeps weather stations' readings as small graphs, and can send
your position on a smart timer.

Two people with a TD-H9 and this app each can message each other radio to
radio, with acknowledgements, retries and delivery ticks. H9 OPS doesn't
beacon on its own (automatic beaconing stays on the radio): it sends your
position as a message to one station, when you tap 📍 or on a timer you set,
and a beacon for everyone only when you tap **⋮ → Send beacon now**.

> [!IMPORTANT]
> **H9 OPS needs custom firmware on the radio: H9 OPS firmware P2.6 (earlier P2 builds work too).**
> TIDRADIO's stock firmware has no Bluetooth KISS service, so with it the app
> finds the radio but can't connect ("This radio has no KISS service").
> See [Step-by-step setup](#step-by-step-setup) below.

> [!NOTE]
> **H9 OPS IS** is a second app for when the internet is up. Everything in H9 OPS plus
> APRS-IS: stations around you from the internet, an online map, and an optional beacon.
> It installs next to H9 OPS, which keeps no internet permission. It lives in its own repo —
> [**Deadly447/H9-OPS-IS**](https://github.com/Deadly447/H9-OPS-IS) — so the two apps don't get
> mixed up. See [H9 OPS IS](#h9-ops-is-aprs-is-edition).

<p align="center">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1_stations.png" width="24%" alt="Stations list with the radio card and the two rows of tabs and tools">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2_map.png" width="24%" alt="Map tab with team tracks, search segments and an approximate shared position">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3_weather.png" width="24%" alt="Weather stations as cards with town and temperature">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4_graphs.png" width="24%" alt="Weather graphs for one station over 24 hours">
</p>
<p align="center">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5_messages.png" width="24%" alt="A message conversation with delivery ticks">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6_getmap.png" width="24%" alt="Get a map for your area: the command for a box around you">
</p>
<p align="center"><sub>Made-up stations and places. The map shows the plain grid used before a map file is added.</sub></p>

## Step-by-step setup

### 1. Download everything first

| What | Download | For |
|---|---|---|
| **H9 OPS firmware P2.6** *(tested on a radio)* | [`TD-H9-V1.0.38.P2.6.fw`](https://github.com/Deadly447/H9-OPS/raw/main/TD-H9-V1.0.38.P2.6.fw) | the radio |
| **Official TD-H9 firmware V1.0.38** | [`TD-H9-V1.0.38.fw`](https://github.com/Deadly447/H9-OPS/raw/main/TD-H9-V1.0.38.fw) | going back to stock, if you ever want to |
| **H9 OPS Desktop** | Windows: [`H9-OPS-Desktop.exe`](https://github.com/Deadly447/H9-OPS/releases/download/desktop-v0.7.0/H9-OPS-Desktop.exe) · Linux: [this repository as a ZIP](https://github.com/Deadly447/H9-OPS/archive/refs/heads/main.zip) | flashing the radio, programming it (Linux for now) and making offline maps |
| **CHIRP-next** | Windows: [chirpmyradio.com](https://chirpmyradio.com/projects/chirp/wiki/Download) · Linux: the newest `chirp-…-py3-none-any.whl` from the newest `next-…` folder at [archive.chirpmyradio.com/chirp_next](https://archive.chirpmyradio.com/chirp_next/) | programming channels and settings |
| **H9 OPS CHIRP driver** | Windows: [`tdh8.py`](https://github.com/Deadly447/H9-OPS/raw/main/chirp/tdh8.py) · Linux: in the repository ZIP above (`chirp/`) | CHIRP, with the P2 firmware settings |
| **H9 OPS PocketCHIRP driver** *(optional, beta)* | [`tdh9_p2_pocketchirp.py`](https://github.com/Deadly447/H9-OPS/raw/main/chirp/tdh9_p2_pocketchirp.py), plus PocketCHIRP and PocketCHIRP CHIRP Engine from Google Play | programming from an Android phone with PocketCHIRP (the app can also program the radio itself, ⋮ → Program radio…) |
| **H9 OPS app** (radio only) or **H9 OPS IS** (radio + APRS-IS), or both | **H9 OPS:** latest APK from [H9-OPS releases](https://github.com/Deadly447/H9-OPS/releases/latest) · **H9 OPS IS:** latest APK from [H9-OPS-IS releases](https://github.com/Deadly447/H9-OPS-IS/releases/latest), or with Obtainium ([which one?](#5-install-the-app-on-android)) | the Android phone |
| **H9 OPS APRS decoder, beta** (optional) | [`APRS-1.0.15-D7beta1.bin`](https://github.com/Deadly447/H9-OPS/raw/main/APRS-1.0.15-D7beta1.bin) | the radio's separate APRS chip: a better packet decoder ([details](firmware/README.md#aprs-decoder-beta-aprs-chip)) |
| **Official APRS chip firmware 1.0.15** | [`APRS-1.0.15.bin`](https://github.com/Deadly447/H9-OPS/raw/main/APRS-1.0.15.bin) | going back to TIDRADIO's APRS decoder, if you ever want to |
| **H9 APRS Updater** (optional) | Windows: [`H9-APRS-Updater.bat`](https://github.com/Deadly447/H9-OPS/raw/main/tools/aprs-updater/H9-APRS-Updater.bat) and [`H9-APRS-Updater.ps1`](https://github.com/Deadly447/H9-OPS/raw/main/tools/aprs-updater/H9-APRS-Updater.ps1), in the same folder | updating the radio's separate APRS chip with TIDRADIO's `APRS-x.y.z.bin` |

> [!TIP]
> If a download opens in the browser instead of saving (common with `.py`, `.bin` and `.fw`
> files), **right-click the link → Save link as…** to save it straight to disk.

You also need a **USB-C data cable** (one that carries data, not just charge). On Windows, CHIRP
works most reliably with a **K1 programming cable** instead of the radio's USB-C port.
Newer versions of the desktop tool show up on the [Releases page](https://github.com/Deadly447/H9-OPS/releases) as **H9 OPS Desktop**.

### 2. Install H9 OPS Desktop

**Windows:** nothing to install. Run `H9-OPS-Desktop.exe`. If Windows says *"Windows protected
your PC"*, click **More info → Run anyway** (the file isn't code-signed; its SHA-256 is on its
release). Flashing needs administrator: click **RESTART AS ADMINISTRATOR** on the Firmware tab
before you flash (making maps doesn't need it).

**Linux:** unzip the repository, open a terminal in its folder and run:

```bash
bash tools/h9flash/install.sh
```

It asks for your password (sudo) while it installs the USB rule; after that it runs without it.
Then open **H9 OPS Desktop** from the app menu.

### 3. Flash the radio

1. Charge the radio. Turn it **off** and plug the USB-C data cable straight into the computer
   (not through a hub).
2. In H9 OPS Desktop, open the **FIRMWARE** tab (on Windows, **RESTART AS ADMINISTRATOR** first).
   Hold **PTT + 3** while turning the radio on: it starts in update mode, and the tool
   finds it within a few seconds (**BR23 IN UPDATE MODE**). If Windows offers to
   format the radio's disk, click **Cancel**.
3. It loads your newest `.fw` download by itself. Check it shows
   `TD-H9-V1.0.38.P2.6.fw` with a green **checks OK** (or click it in **Recent downloads**, or
   **OPEN…**).
4. Click **UPDATE** and confirm. It backs up the whole radio to `h9-backups` in your home folder,
   writes the firmware (channels and settings are never touched), reads it all back, compares,
   and restarts the radio. Don't unplug it until the log says **update: done**.
5. On the radio, **Menu → Radio Info** should show `V1.0.38.P2.6`.

If anything goes wrong, just put the radio in update mode again and click UPDATE again: update
mode is built into the radio's chip, so it can always be retried. More in
[firmware/README.md](firmware/README.md#flashing).

**APRS chip (optional).** The radio's APRS side is a separate chip with its own firmware
(*Menu → Radio Info → APRS Info*). To update it on Windows: radio off, hold **PTT + 7** while
turning it on, then use H9 OPS Desktop's **APRS CHIP** tab (pick the TD-H9's COM port, tick
PTT + 7, **UPDATE**), or [H9 APRS Updater](tools/aprs-updater/). On Linux the tab checks the
`.bin` only, for now. The [APRS decoder beta](firmware/README.md#aprs-decoder-beta-aprs-chip),
`APRS-1.0.15-D7beta1.bin`, is flashed this way.

### 4. Program the radio: CHIRP and H9 OPS Desktop

**Windows:**

1. Install CHIRP-next.
2. Put `tdh8.py` somewhere you'll find it again, e.g. `C:\chirp-h9\tdh8.py`.
3. In CHIRP: **Help → Developer Mode**, restart CHIRP, then **File → Load Module** and choose
   `tdh8.py`. Do this each time you start CHIRP, before downloading from the radio.

**Linux:** in the repository folder, with the CHIRP wheel you downloaded:

```bash
bash chirp/install.sh ~/Downloads/chirp-…-py3-none-any.whl
```

It installs CHIRP with the driver and adds **CHIRP (TD-H9)** to the app menu. If it says it
added you to `dialout`, log out and back in once.

With CHIRP installed, H9 OPS Desktop's **PROGRAM** tab programs the radio too: **READ RADIO**,
change channels, radio settings or APRS settings, then **WRITE TO RADIO** (it backs up first and
checks what it wrote). Its **HELP** tab explains every setting. Use it or CHIRP, one at a time.
[How it works](tools/h9flash/README.md#program). It's Linux only for now; on Windows use CHIRP.

**Then:** radio on normally (not in update mode), connected by USB-C (or K1), and in CHIRP
**Radio → Download from radio**: the radio's port (`/dev/ttyACM0` on Linux, the COM port on
Windows), vendor **TIDRADIO**, model **TD-H9**. **Save the image** before you change anything.
The P2 firmware settings (Scan Speed, APRS Mute, SQ Tail, RX Filter, PTT Beep, MDC) are under
**Settings → P2 Firmware**. More in [chirp/README.md](chirp/README.md).

**From a phone instead (beta):** PocketCHIRP runs CHIRP drivers on Android. Install
**PocketCHIRP** and **PocketCHIRP CHIRP Engine** from Google Play, copy
`tdh9_p2_pocketchirp.py` to the phone's Download folder, load it with **Load Driver (.py)**, and
choose **TIDRADIO TD-H9 (P2)**. **Over Bluetooth this needs P2.5 or P2.6:** earlier firmware
doesn't answer programming over Bluetooth, and the P2 settings are written over Bluetooth only
with P2.6 (with P2.5, over USB). Close H9 OPS first. If the radio has a PIN, PocketCHIRP can
read but not write (writing needs the PIN, which it can't send). Over USB-C, some phones need a
USB-A to C cable on an OTG adapter. Steps in [chirp/README.md](chirp/README.md#pocketchirp-android).

### 5. Install the app on Android

First pick which app you want (you can have both side by side):

| | **H9 OPS** | **H9 OPS IS** |
|---|---|---|
| What it is | The radio only | The radio plus APRS-IS (the internet side of APRS) |
| Internet | None: no internet permission at all | Yes, for APRS-IS and the online map |
| Map | Your offline map file | Online map (OpenStreetMap), offline map underneath |
| Release file | `H9-OPS-x.y.z.apk` | `H9-OPS-IS-x.y.z.apk` |
| Where to get it | [Deadly447/H9-OPS](https://github.com/Deadly447/H9-OPS) | [Deadly447/H9-OPS-IS](https://github.com/Deadly447/H9-OPS-IS) |

Each app lives in its own repository, so there's no filter to get right — you
add whichever repo matches the app you want (or both, as two entries).

**With Obtainium (automatic updates, recommended).**

1. In Obtainium tap **Add App** and paste the repo for the app you want:
   - **H9 OPS** (no internet): `https://github.com/Deadly447/H9-OPS`
   - **H9 OPS IS** (adds APRS-IS): `https://github.com/Deadly447/H9-OPS-IS`
2. Leave **Include prereleases** off. Tap **Add**, then **Install**.
3. Want both apps? Add both repos, as two separate entries.

More in [docs/OBTAINIUM.md](docs/OBTAINIUM.md).

**Without Obtainium.** Download the APK on the phone — H9 OPS from
[H9-OPS releases](https://github.com/Deadly447/H9-OPS/releases/latest), H9 OPS IS
from [H9-OPS-IS releases](https://github.com/Deadly447/H9-OPS-IS/releases/latest) —
open it, and allow the install when Android asks (it may ask you to allow installs
from your browser or file manager first).

Then:

1. Open the app and allow what it asks for (Bluetooth, to find the radio; H9
   OPS IS also asks for location when it needs your position).
2. Carry on with [Getting started](#getting-started): **⋮ → Choose radio**, pick the entry ending
   in **(BLE)**, and **Connect**. Don't pair the radio in Android's Bluetooth settings.
3. H9 OPS IS: turn on APRS-IS under **Settings → APRS-IS**. See
   [H9 OPS IS](#h9-ops-is-aprs-is-edition).

### 6. Make a map for your area

1. In H9 OPS Desktop, open the **MAPS** tab.
2. **Place:** type your coordinates (for example `37.87, -109.34`), paste a Google Maps or
   OpenStreetMap link, or click **PICK ON A MAP…**, and pick how many miles each way.
3. Tick the maps you want: **Street map** (roads, trails, places) and **Terrain** (hill shading and
   contours) are a good start; **USGS topo** and **Satellite** are US only. Click **ESTIMATE
   SIZES** to see how big they'll be, then **MAKE MAPS**.
4. Copy the files from the folder (**SHOW IN FOLDER**) to the phone, then in H9 OPS:
   **⋮ → Map file… → Choose the map file…** for the street map, and **Map file… → Terrain** for
   the terrain, topo or satellite file. More in [MAPS.md](MAPS.md).

## Why it works this way

I built H9 OPS for emergency preparedness: for the day the cell towers are
down, the power is out, or you're simply somewhere with no signal, and you
still need to know where your people are and talk to them. Every design choice
comes back to four things.

- **Self-reliance when the grid is down.** Nothing in the app depends on the
  internet, a cell signal, a server or an account. Phone and radio are
  enough: messages go radio to radio, positions come off the air, and the
  map, the weather history and your tracks live on the phone. If it works on
  a good day, it works the same on a bad one.
- **Privacy.** The app has no internet permission at all, so it can't send
  anything anywhere, and nobody has to take my word for that: Android shows
  it on the install screen. No analytics, no ads, no sign-in, no cloud. Your
  data stays on your phone and isn't included in cloud backups.

  Privacy matters on the air too. Normal APRS beacons are picked up by iGates
  and posted on APRS-IS, where anyone can look them up on public map sites
  and follow where someone is and where they've been. If a family member is
  out hiking or walking around town, that's their location on the open
  internet for anyone to see. H9 OPS limits that: it never beacons on its
  own, it sends a position as a message to the one station you choose, when
  you choose, and it marks those messages so iGates don't put them on the
  internet. (Anyone listening on the frequency nearby can still hear them,
  as with any radio. Encryption is possible to fix this.)
- **Safety.** You decide when your position leaves the phone: a tap, or a
  timer you set that always has an end time. Positions can be rounded, the
  app never beacons on its own (only when you tap Send beacon now), and
  messages ask iGates not to put them on the internet (NOGATE).
- **Security.** Less to go wrong and less to trust: no third-party code
  besides two small open-source map libraries bundled with the app, offline
  maps instead of a map service that sees where you look, and the source is
  here for anyone to read and build.

The trade-off is a little more setup, such as making your own map file once
(see [MAPS.md](MAPS.md)). That's on purpose: the setup happens while things
are calm, so nothing has to be fetched when they aren't.

## Who it's for

H9 OPS is for **local, close contact when the grid is down**: families,
neighborhoods, and local groups who need to know where their people are and
reach them when the phones, power and internet don't work, without giving up
their privacy to do it.

- **Families and households:** check on each other and share where you are,
  radio to radio, with no cell signal.
- **Neighborhoods and local groups:** a few radios and phones become a private
  local network for an outage, a storm or an evacuation. The TD-H9 can also
  work as a digipeater, so one radio left on a hill, a rooftop or a mast
  repeats everyone else's packets and stretches the group's range.
- **Anyone who wants their data kept close:** the app can't send anything to
  the internet, and there's nothing to sign up for.
- **TD-H9 owners who want the radio to stay the radio they know:** the H9 OPS
  firmware is TIDRADIO's own with a few targeted fixes, not a replacement.

**What it isn't.** H9 OPS doesn't do internet maps, aprs.fi or iGating. It does
fewer things on purpose, so the things it does keep working when nothing else
does.

**Encrypted messages.** My own research has shown that encrypting messages
between H9 radios works, for even more privacy. It isn't part of the public
release.

## Contents

- [Step-by-step setup](#step-by-step-setup)
- [Why it works this way](#why-it-works-this-way)
- [Who it's for](#who-its-for)
- [Radio firmware (P2.6)](#radio-firmware-p26)
- [Install](#install)
- [Getting started](#getting-started)
- [Messaging](#messaging)
- [Map](#map)
- [Weather](#weather)
- [Alerts, objects and bulletins](#alerts-objects-and-bulletins)
- [Privacy](#privacy)
- [H9 OPS IS (APRS-IS edition)](#h9-ops-is-aprs-is-edition)
- [More features](#more-features)
- [Building the APK](#building-the-apk)
- [What it decodes](#what-it-decodes)
- [License](#license)
- [Roadmap](ROADMAP.md)

## Radio firmware (P2.6)

The app talks to the radio through services that only exist in the custom
firmware. **P2.6** is the one to use (tested on a radio 2026-12-22); the app also works
with earlier P2 builds. It is
based on TD-H9 firmware V1.0.38 and adds:

| Feature | What it does for the app |
|---|---|
| Bluetooth LE KISS TNC | Every APRS packet the radio decodes goes to the phone, and frames from the phone are transmitted on the APRS channel |
| Radio PIN | The radio only transmits for phones that send the PIN first |
| Radio info | Battery voltage, channel A and B frequency, channel number, power, bandwidth, and the APRS switch, read every minute |
| Transmit timing | The transmitter is held for the packet's real length, and TX delays over 500 ms key the radio earlier |
| Bluetooth watchdog | Restarts a stuck Bluetooth link on the radio and reports what it found (developer log) |

It also adds scan speed, APRS mute on channel B, battery percent, and squelch
tail and receive filter options, lets [CHIRP](chirp/) read and set them
(since P2.1), and saves them only when they change (P2.2). P2.4 adds a PTT beep
and an MDC-1200 PTT ID on voice transmissions. **P2.5** lets a phone program the radio over
Bluetooth (CHIRP's protocol, for PocketCHIRP and [the app's programmer](#program-the-radio)); with a radio
PIN set, writing needs the PIN. **P2.6** also takes the P2 settings (scan speed, SQ tail, MDC
and the rest) over Bluetooth, not only over USB. See [firmware/README.md](firmware/README.md).

**Getting it:** download the ready-made
[`TD-H9-V1.0.38.P2.6.fw`](TD-H9-V1.0.38.P2.6.fw)
from this repository, or make it from the official V1.0.38 file (also here,
[`TD-H9-V1.0.38.fw`](TD-H9-V1.0.38.fw)) yourself, offline, with
[`firmware/p26-patcher.html`](firmware/p26-patcher.html) (in a browser) or
[`firmware/patch_p26.py`](firmware/patch_p26.py); all
check the file before and after. Flash
it with the
[H9 OPS Desktop](tools/h9flash/) on Linux or Windows (backs up the radio first and
verifies what it wrote) or TIDRADIO's own updater. Earlier builds in the files
(`TD-H9-V1.0.38.P2.5.fw`, `TD-H9-V1.0.38.P2.4.fw`, `TD-H9-V1.0.38.P2.2.fw`, `TD-H9-V1.0.38.P2.1.fw`,
`TD-H9-V1.0.38.P2.fw`) still work with the app. If
none of that works for you,
[ask for the firmware](https://github.com/Deadly447/H9-OPS/issues/new?template=firmware-request.yml)
and I'll send it directly. Steps and flashing:
[firmware/README.md](firmware/README.md).

Flashing any firmware is at your own risk: keep the official file (flashing
it returns the radio to stock), and don't flash a radio you can't afford to
recover.

## Install

Two apps, from the same code and the same releases: **H9 OPS** (radio only,
no internet permission) and **H9 OPS IS** (adds APRS-IS and an online map).
Install either or both: [Step-by-step setup → 5. Install the app](#5-install-the-app-on-android)
has the comparison and the steps, with or without Obtainium.

Requirements:

- Android 8.0 or later, with Bluetooth LE.
- A TD-H9 running H9 OPS firmware P2.6 (earlier P2 builds work too).
- An amateur radio licence to transmit (listening needs none).

Both apps are signed with the same key (certificate in
[docs/OBTAINIUM.md](docs/OBTAINIUM.md#check-its-the-real-app-optional)), so
updates install over the old version and keep your data. H9 OPS itself still
has no internet permission; Obtainium does the checking for updates.

## Getting started

1. Turn the radio on.
2. Open H9 OPS, tap **⋮ → Choose radio**, and pick the entry ending in
   **(BLE)**, for example `TD-H9-1234(BLE)`. Don't pair it in Android's
   Bluetooth settings: the radio can't pair, and the app doesn't need it.
3. Tap **Connect**. The radio card turns to *LISTENING* and shows the
   battery and both channels.
4. Check channel B (the APRS channel): **144.390** (North America), **Wide**
   (not Narrow), with the radio's APRS switch on. On Narrow the radio still
   connects but decodes almost nothing. The app reads these settings from the
   radio and warns only when one is wrong.
5. **Stations** shows each station once, newest first: symbol, callsign, how
   long ago, and whether it was heard direct or through a digipeater. Tap one
   for its position, speed, altitude, comment, weather, telemetry and recent
   packets. **All · RF · Via** above the list: **RF** is every station your own
   radio heard and passed to the phone, whether straight from the station or
   through a digipeater; **Via** (H9 OPS IS) is stations from APRS-IS.
6. **Log** shows every packet in order. Tap one for the raw text.

The app keeps listening in the background (there is a notification with a
Stop button) and reconnects by itself if the radio goes out of range or is
switched off and on.

The radio gets a new Bluetooth address every time it powers on. When the
phone sees your radio's name at a new address it asks once, **"It's my
radio"** or **"Not now"**. Say "Not now" if you didn't just restart the radio:
something nearby may be imitating it.

### Missing packets while charging

Charging the radio while it listens can make it miss packets, sometimes all of them. The app stays
connected and everything looks normal; the list just stops growing.

**Why:** chargers, cables and the battery's own charging circuit switch power on and off very fast, and
that can give off radio noise on the same frequencies the radio listens to. APRS signals are often weak, so
the noise buries them before they can be decoded. On one TD-H9 we measured, the background noise on the APRS
channel was about 20 dB higher (100 times the power) while charging, and no packets got through for more
than 30 minutes. It doesn't happen every time: the same radio has also received normally while charging.

**What to do:**

- Unplug the radio when you need APRS.
- Try another charger and cable, or a power bank.
- Keep the charger and cable away from the radio and its antenna. A clip-on ferrite on the cable may help.
- Or charge a spare battery away from the radio.

A few quiet minutes are normal where there isn't much traffic. If it stays quiet, unplug the charger first.

## Messaging

1. Tap **⋮ → Settings** and enter your callsign with an SSID, for example
   `N0CALL-7`. Use a different SSID from the one the radio beacons with, so
   the radio's own APRS doesn't also answer your messages.
2. Open **Messages → New message**, enter the other station's callsign and
   tap **Open**. Type up to 67 characters and tap **→**. Or tap a station in
   the Stations list and press **Message**.
3. The phone hands the message to the radio, and the radio transmits it on
   its APRS channel. When the other station acknowledges it, the message shows
   **✓ Delivered**. Without a reply it is sent again after 30 s, 1, 2 and 4
   minutes (5 times in all), then marked as failed; tap it to send again.
4. Messages to your callsign pop up as a notification and are acknowledged
   automatically, 3 seconds later (the sending TD-H9 can't hear anything for a
   moment right after it transmits). Repeats are acknowledged but shown once.

**Settings:**

- **Path** (default `WIDE1-1`): the digipeater path. `WIDE1-1,WIDE2-1` for
  longer range; empty for direct only.
- **Keep my messages off the internet** (on by default) adds `NOGATE` to the
  path, so iGates that follow the convention don't forward your messages to
  APRS-IS. Not every iGate honours it, and anyone listening on the frequency
  can still read them: APRS is plain text.
- **Quiet mode** (off by default): acknowledge only stations you've
  messaged. An acknowledgement is a transmission, so without quiet mode anyone
  can message your callsign to check you're on the air, and
  direction-finding can locate the reply.

### Send my position

In a conversation, tap **📍** to send your position to that station only. It
takes one fix from the phone's GPS and sends it as a message, not a beacon,
so APRS maps don't plot it.

- **Exact**, or **rounded** to about 0.1, 1, 10 or 60 miles. Rounding snaps the
  position to the centre of a grid cell, so any spot in that cell sends the
  same report.
- The other phone shows it on your station in the Stations list; tapping it
  in the conversation opens it in a map app.
- It is plain text: anyone listening on the frequency can read it. For real
  privacy also turn off the radio's own APRS beacon, or the radio keeps
  broadcasting your exact position.

On the air it looks like `POS 40.0417,-105.2583 1mi @0515z` (rounded) or
`POS 40.04103,-105.26120 @0515z` (exact); the time is when the fix was taken
(UTC).

### Send a beacon

A beacon is your position for everyone in radio range (and, through any
iGate that hears it, for aprs.fi, unless NOGATE is on). **⋮ → Send beacon
now** sends one over the radio, once, with what's in **Settings → Beacon**:
symbol, comment, rounding (about 200 m, 2 km, 20 km or 110 km), course,
speed and altitude, or a fixed position instead of the GPS. It uses your path
from Settings → Station. H9 OPS never sends one by itself; the radio's own
beacon is there for that. Your beacon shows on your own list and map as
`SENT · RF`.

### Send my position regularly

📍 → **Every…** sends your position to that station every 5, 10, 15 or 30
minutes, or every 1 or 2 hours, or **Smart**, with the same precision choices.

- **🚗 Smart / 🚶 Smart** (SmartBeaconing) send more often when you move and
  rarely when you don't. Driving: the phone checks the GPS every minute and
  sends every 3 minutes at 60 mph or faster, every 6 at 30 mph, every 30 when
  parked, soon after a turn, and once when you stop. On foot: checks every 2
  minutes; every 5 minutes at 4 mph, every 10 at 2 mph, every 30 below 1 mph.
  Checking the GPS this often costs more battery than a fixed timer.

- **Stop** after 1, 4, 12 (default) or 24 hours, or "until I turn it off", so
  a forgotten timer can't keep reporting where you are.
- It runs with the app closed and the screen off, as long as the radio
  connection is on, and the radio notification says who is getting your
  position. Android may delay a wake-up by a few minutes in deep sleep.
- A new position replaces one still waiting for an acknowledgement.
- Each position is a transmission: direction-finding can locate you from
  them, whatever the precision setting says.

## Map

The **Map** tab shows every station with a position on an **offline map**:
amber for beacons, blue for positions shared by message, purple for objects,
with a dashed circle where a position is only approximate. Tap a station for
its details, Navigate, or (for your own objects) Remove. Long-press the map to
place an object, draw an alert area, or navigate there. Buttons: full screen,
my position, fit all stations, and station trails. On the Map tab the radio
card shrinks to one line; tap it to open it.

**The map file.** H9 OPS never downloads maps (it has no internet access). You
make one file for your area on a computer, once: **⋮ → Map file… → Get a map
for your area…** gives you the exact command for a box around where you are,
a button to send it to your computer, and links to the free tool and the
guide. Full steps: **[MAPS.md](MAPS.md)**. Without a map file, stations still
show on a plain grid.

**Terrain.** A second file adds the shape of the ground: hill shading, contour
lines (40 ft zoomed in, with 200 ft index lines) and the elevation under a
crosshair in the middle of the map. **⋮ → Map file… → Get terrain for your
area…** gives the command for [Mapterhorn](https://mapterhorn.com)'s free
elevation data, the same way as the street map. A picture map, such as a USGS
topo map exported as MBTiles, works there too. **⛰** on the map shows or hides
it. Steps: **[MAPS.md → Terrain](MAPS.md#terrain)**.

**Overlays.** **⋮ → Map overlays… → Add file…** draws GPX, KML or KMZ files
(trail plans, search segments, waypoints from CalTopo, Gaia, onX, Google Earth
or ATAK) in green on the map. Tick to show or hide; tap one to zoom to it or
remove it.

## Weather

Weather stations heard on the air are kept for 30 days. **Weather** lists them
as cards: station, nearest town (read from your map file, so no internet),
when it was last heard, wind and humidity, and the temperature. Tap one for
small graphs of temperature, humidity, pressure (with its 3-hour trend), wind
and gusts, and rain over 24 hours, 3, 7 or 30 days; drag across a graph to read
it. Only stations that transmit show up: CWOP stations (CW…, DW… callsigns on
aprs.fi) upload over the internet and are never on the air.

## Alerts, objects and bulletins

- **Alerts:** a notification when a callsign you watch is heard (`N0CALL-*`
  for every SSID), when a station enters or leaves an area you drew on the
  map, or on any emergency packet (its own channel, vibrates).
- **Objects:** long-press the map → **Place an object here…** (command post,
  aid, shelter, team, staging and more). It's resent every 5, 10 or 30
  minutes until you remove it.
- **Bulletins:** 📢 on the Messages tab lists the bulletins heard and sends
  your own, once or repeated for 1 or 4 hours.

## Privacy

- **No internet access at all.** H9 OPS doesn't ask for the INTERNET
  permission, so Android won't let it reach any server: no APRS-IS, no
  analytics, no update checks. (APRS-IS is in the separate H9 OPS IS app; the
  build checks every H9 OPS release has no INTERNET permission.)
- **Data stays on the phone.** Messages, heard packets (30 days), weather
  history, tracks, the map file and overlays are kept in the app's private
  storage, excluded from cloud backup and device-to-device transfer.
- **The map can't reach the internet either.** It runs inside the app and
  answers only its own pages and the map file; any other request is refused.
  Links in Map file… (the guide, the pmtiles tool) open in your browser.
- **Notifications don't show message text on the lock screen.**
- **Location only when you send it.** Bluetooth scanning is declared "never
  for location". The app reads the GPS when you tap 📍, while you record a
  track, or for a timed position you set up yourself (its notification says
  so the whole time). It never asks for "Allow all the time".
- **Nothing is transmitted unless you send something:** a message, a
  position, a beacon you tap, or the automatic acknowledgement of a message
  sent to you.
- **Almost no libraries.** The app itself uses only the Android framework.
  The map page bundles two JavaScript libraries, Leaflet and
  protomaps-leaflet (BSD licences, in `app/src/main/assets/map/vendor/`),
  which run offline inside the app.

Limits worth knowing:

- **APRS has no sender check.** Anyone can transmit under any callsign, so a
  message, beacon or position "from" a friend may not be from them.
- **NOGATE is a request.** Most iGates honour it; any listener can still
  upload what they hear.
- **The Bluetooth link to the radio isn't encrypted** (the radio can't pair).
  Someone nearby with a Bluetooth sniffer can see what goes to and from the
  radio, including the radio PIN.

## H9 OPS IS (APRS-IS edition)

**H9 OPS IS** is H9 OPS plus [APRS-IS](https://www.aprs-is.net/), the internet
side of APRS. Use it when the phone has a connection and you want to see more
than the radio hears. It's a separate app (`io.github.deadly447.h9ops.is`,
blue icon) that installs next to H9 OPS; H9 OPS itself is unchanged and still
has no internet permission. It has its own repository,
[**Deadly447/H9-OPS-IS**](https://github.com/Deadly447/H9-OPS-IS): download
`H9-OPS-IS-x.y.z.apk` from its [Releases](https://github.com/Deadly447/H9-OPS-IS/releases/latest)
page, or add that repo to Obtainium — no filter needed
(see [5. Install the app](#5-install-the-app-on-android)).

Everything below is **off until you turn it on** in **Settings**.

**Receiving (Settings → APRS-IS).**
- Stations, weather, objects and messages around you from APRS-IS, on the same
  lists and map as the radio's. Pick your region's servers, or use your own
  (until you do, it's `rotate.aprs2.net`, which can be anywhere in the world).
- A range of 1 to 500 km, centred on your fixed position, else the phone's
  location, else where the map was last showing. Up to 2000 stations kept.
- Your own APRS-IS filter on top of the range: buddies (`b/`), callsign
  prefixes (`p/`), packet types (`t/`), an area box (`a/`), groups (`g/`).
- Every station and packet says how it came: `APRS-IS` (or `APRS-IS · GATE`
  when an iGate heard it on RF), `RF DIRECT` or `RF · VIA` a digipeater.
- **"Your packet was heard"**: a notification when one of your radio packets
  shows up on APRS-IS, saying which iGate heard you and through which
  digipeater.
- aprs.fi and QRZ.com links on each station (they open in your browser).

**Sending (optional).**
- **Send to APRS-IS too:** your messages, acks, objects, bulletins and shared
  positions also go to APRS-IS. It needs your passcode (worked out from your
  callsign, or enter your own), and "Keep my messages off the internet" off.
- **Acks to and from internet stations:** with "Keep my messages off the
  internet" off, messages from internet stations are acknowledged, both over
  APRS-IS and over the radio when an iGate brings them (the iGate carries the
  ack back). H9 OPS never acks internet messages: it isn't meant to be on the
  internet.
- **Beacon (Settings → Beacon):** **Send over** the radio (no internet
  needed), APRS-IS, or both. Automatic: **Off**, every N minutes, or SmartBeaconing for
  driving or on foot; symbol, comment, rounding (to about 200 m, 2 km, 20 km or
  110 km), optional course, speed and altitude, or a fixed position for a home
  station. **⋮ → Send beacon now** sends one straight away and asks where to
  when both are possible. Radio beacons use your path (with NOGATE when it's
  set); the automatic one over the radio keeps going with APRS-IS off. Your
  beacons show on your own list and map as `SENT · RF`, `SENT · APRS-IS` or
  `SENT · RF + APRS-IS`.
  - **Smart beaconing numbers:** *Classic* (driving every 3 min at 100 km/h,
    30 min parked), *More often* (every minute at 80 km/h, 10 min parked,
    earlier at corners), or *My own numbers*: fast and slow speed (km/h or
    mph) and rate, and the corner angle.
  - **After each automatic beacon** a quiet notification says where it went
    (`radio ✓ · APRS-IS ✓`) or why not (`APRS-IS ✗ (not connected)`); the
    APRS-IS status line shows the last one too. The Beacon page warns right
    away when something stops beacons reaching APRS-IS ("Keep my messages off
    the internet", passcode, APRS-IS off) or the radio (a PIN not saved).

**iGate (optional).** **Settings → APRS-IS → iGate** passes on what your radio
hears to APRS-IS, unchanged, with your callsign as the iGate. It needs your own
callsign and the radio connected, and keeps going with the app closed.
- It publishes **other people's** packets, your team's included, unless they're
  marked NOGATE. "Keep my messages off the internet" covers only your own
  packets and messages to you.
- Held back: NOGATE and RFONLY packets, packets that came from the internet,
  questions to every station, your own packets repeated by a digipeater, and
  placeholder callsigns. Repeats do go: the servers sort those out.
- With no internet, packets are skipped, not sent late.
- Receive-only: it can't carry messages back to the stations it hears, so it
  helps most where no other iGate hears your area. Where others do, leave it
  off: it adds little, and can keep messages from reaching those stations.
- The Log marks each packet `IGATED`, `HELD` or `MISSED`; tap one to see why.
- **Your callsign doesn't show on aprs.fi?** Sites show only the first copy of
  a packet. Where another iGate gets it in first, that's normal. To check that
  yours arrive, open your server's status page (`http://` the server, port
  14501) and find your callsign under Clients.

> [!WARNING]
> Anything sent to APRS-IS is public: sites like aprs.fi show it to anyone
> and keep it, and it can't be taken back.

**Online map (Settings → Map).** The main map is OpenStreetMap (or USGS Topo,
or your own tile server), with your offline map file underneath wherever
there's no online tile. Tiles you've looked at stay on the phone (200 MB by
default) and keep working without the internet. The globe button on the map
turns it off and on.

The bottom line shows the APRS-IS link: **APRS-IS OFF**, **CONNECTING**,
**RX ONLY** (logged in without sending) or **ON**. The radio card shows what
the range is centred on and how many packets have come in.

**With the app closed:** while APRS-IS or the automatic beacon is on, H9 OPS
IS keeps running in the background and after the phone restarts, with an
"APRS-IS" notification (status, and Turn off). Phones that put apps to sleep
(Samsung especially) need **Settings → APRS-IS → Let it run in the
background** (battery: unrestricted).

## More features

### Program the radio

**⋮ → Program radio…** reads the radio, keeps a backup, and lets you change its channels and
settings on the phone, then writes them back. No computer or CHIRP needed.

- **Read · Bluetooth** needs firmware P2.5 or later. **Read · USB-C** works with any firmware;
  some phones (Galaxy S26+) need a USB-A to C cable on a USB-C OTG adapter. Over Bluetooth the
  app's radio link pauses while it programs and reconnects afterwards.
- Tap a channel to edit it; **Show empty** lists all 199. **Import CSV** adds channels from a
  CHIRP CSV (a route list, RepeaterBook's CHIRP export) to the first empty channels or the
  file's own numbers, with a preview of where each goes and what's left out, and why.
- **Radio settings**: everything CHIRP has, grouped as in CHIRP, plus the P2 firmware settings.
  `?` is a value the radio holds that isn't one of the options; it's kept unless you change it.
  **Band Limits & TX** has the VHF and UHF transmit range limits the radio uses in Normal mode
  (HAM and GMRS modes keep their own); a change takes effect when the radio is turned on again.
- **Write to radio** backs the radio up, writes only what changed, and reads it back to check.
  With a radio PIN set, it uses the PIN saved under Settings → Radio. P2 settings go over
  USB-C (over Bluetooth they need P2.6).
- **Restoring a backup or file** reads the radio first and shows what would change before
  anything is written; a file for another model or mode is refused. If the radio was changed
  (on the keypad, say) after you read it, Write stops instead of undoing that.
- **Backups**, **Open** and **Save** use CHIRP `.img` files, so a saved file opens in desktop
  CHIRP too.

Imports and settings work exactly as in CHIRP: every build checks them against CHIRP itself.

### Radio info

The radio card at the top shows the link state, the battery (percent, voltage
and a bar), the radio's firmware (P2.4 and later say which; "P2–P2.3" for older
ones, with a note when a newer P2 is out) and both channels:

```
RADIO LINK ● LISTENING        62% · 7.74V
TD-H9-1234 · BLE · PIN LOCKED · P2.6
    FREQ MHz   CH   PWR  BW  USE
▶A  146.520    04   HI   W   TX
 B  144.390    18   LO   W   APRS
[            DISCONNECT            ]
```

▶ and TX mark the selected side (the one PTT transmits on); APRS marks the
channel the APRS receiver is on. Tap the card for the details.

### Radio PIN

Without a PIN, any phone within Bluetooth range can connect to the radio
(when yours isn't connected) and make it transmit. With a PIN set, the radio
transmits only for phones that send the PIN first.

1. **⋮ → Settings → Radio PIN**: type a PIN (4–8 characters) or tap
   **Generate**.
2. Tap **Set on radio…**, then on the radio open **Menu → APRS → APRS Mute**
   and press confirm (keep the same setting). That tells the radio you have
   it in hand.
3. Within a minute, tap **Set**. Enter the same PIN on any other phone that
   should use this radio and tap **Save** (no radio step needed).

To change a forgotten PIN, repeat steps 2–3. After 5 wrong PINs the radio
refuses unlocks until you confirm APRS Mute again or restart it; when the
radio says the PIN is wrong, the app stops sending so retries can't use up
the tries. The PIN is stored sealed by the Android Keystore. Receiving is not
protected by the PIN.

### Recording a track

**Record track** (in ⋮, or **Tracks → Record track**) records this phone's GPS track, and every station
position the radio hears, until you stop it. It needs no signal: phone and
radio are enough. The footer shows **● REC** while it records.

- **Tracks** lists them (date, distance, time, stations heard). Tap one
  to **Export GPX…** (save, or share to a map app: ATAK, CalTopo, OsmAnd,
  Organic Maps and others open it) or to delete it.
- Stations heard at two or more places become their own tracks; the rest are
  waypoints. Positions shared rounded are marked as rounded, never as exact.

### Exports

**⋮ → Export packet log…** saves the newest 1,000 packets, the last 24 hours,
7 days or everything kept (30 days) as text, or **Share…** sends it straight
to another app.

### Developer mode

**Settings → Data and developer → Developer mode** keeps a log for testing the radio and the app:
Bluetooth connection steps and disconnects (with the reason in words), signal
strength, frames sent to the radio, every message's sends, acks and retries,
GPS fix quality, radio PIN replies, and the radio's watchdog counters. Message
text, the PIN and coordinates are never written to it. It stays on the phone
(about 2 MB at most) until you export or clear it: **⋮ → Developer log**.
If the app ever stops with an error, the error and where it happened are
written there too, even with developer mode off, so an export shows it.

### Look

Under the radio card are two rows: the tabs (**Stations, Messages, Log, Map**)
and four buttons (**Weather, Tracks, Objects, Alerts**). Everything else is in
**⋮**. **Settings → Tabs and shortcuts** moves any of them between row 1,
row 2 and ⋮. Clearing stations or messages is in **Settings → Data and
developer**.

**Settings** is a list of sections, each with a one-line summary: **Station**
(callsign, path, NOGATE, quiet mode), **Beacon**, **Map**, **Units**
(imperial or metric, °F or °C), **Radio** (PIN, TX delay, channel B check),
**Tabs and shortcuts** and **Data and developer**. Each
opens its own page with its own **Save**; leaving with unsaved changes asks
first. Longer explanations are behind **What's this?**.

**Units:** imperial (mi, ft, mph, in) or metric (km, m, km/h, mm), and °F or
°C, set separately. Speeds, heights, distances, weather and its graphs, alert
areas, tracks and the map's elevation and contour lines follow it. Only the
display changes: packets, history and exports keep APRS's own units.

True black, amber accent, callsigns in JetBrains Mono. **⋮ → Night red**
switches everything to red for use in the dark. The font is bundled under the
SIL Open Font License (`app/src/main/assets/fonts/OFL.txt`).

## Building the APK

With the Android SDK installed:

```sh
./gradlew testDebugUnitTest assembleDebug
# app/build/outputs/apk/debug/app-debug.apk
```

Or open the folder in Android Studio and use *Build → Build APK(s)*.

GitHub Actions (`.github/workflows/build.yml`) runs the tests and builds the
APK on every push. Builds of `main` are signed with the release key from the
repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and
`KEY_PASSWORD`, and a change of `versionName` in `app/build.gradle` publishes
a release. In a fork without those secrets the APK is signed with a
throwaway debug key and no release is published.

## What it decodes

Plain and compressed positions, Mic-E (with status and altitude), objects and
items, status text, messages, weather reports, telemetry (with the station's
own channel names, units, equations and bit labels from its
PARM/UNIT/EQNS/BITS messages) and third-party (iGate-relayed) packets.
Anything else is shown as raw text in the log.

The decoder lives in `app/src/main/java/io/github/deadly447/h9ops/aprs/` and
has no Android code, so it is unit-tested on its own, including frames
captured from a TD-H9 over Bluetooth.

## License

GNU General Public License v3.0: see [LICENSE](LICENSE).
