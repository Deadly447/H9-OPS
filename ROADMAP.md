# H9 OPS roadmap

Ideas, not promises: no dates, and the order can change. Suggestions are
welcome in the issues.

## Field use

- [ ] **Team list.** Pin your group's callsigns and see each one at a glance:
      last heard, battery (if they send telemetry), distance and direction
      from you. For nets, searches and keeping track of who's checked in.
      Each person can also have their MDC-1200 unit ID (see below).
- [ ] **Who's talking.** The radio decodes the MDC-1200 PTT ID bursts it
      hears and tells the app the unit ID. The app shows a "talking" banner
      with the team member's name and makes their marker pulse on the map,
      with a log of who keyed up when. Made for a TOC watching the map.
- [ ] **Digipeater paths and "who you hear".** Lines on the map from each
      station to the digipeater that relayed it, and a small view of which
      digipeaters you hear and how often. Handy for testing an antenna or
      picking a spot to set up.
- [x] **Topo maps.** Terrain (hill shading, contours, elevation), USGS topo
      or satellite alongside the street map, all offline from files you make
      once. [H9 OPS Desktop](tools/h9flash/) makes them with no command line.
- [ ] **Weather warnings.** Recognise National Weather Service warning
      bulletins sent over APRS and alert on them, like emergency packets.
- [x] **Units** (1.3.6): imperial or metric, °F or °C.
- [x] **Send beacon now over the radio** (1.3.2): your position for everyone,
      once, when you tap it. H9 OPS still never beacons by itself.
- [x] **Settings as pages** (1.3.0): one page per section, each with its own
      Save, long notes behind "What's this?".

## Getting the app

- [ ] **F-Droid.** The app already fits F-Droid's rules (open source, no
      internet, no trackers, no non-free libraries), and its store listing
      and screenshots are in `fastlane/metadata/`. Next: submit it to
      F-Droid's build server.
- [ ] **Reproducible builds,** so anyone can check that a release APK was
      built from this source (and F-Droid can ship the same signed APK).
- [x] Obtainium install and update guide: [docs/OBTAINIUM.md](docs/OBTAINIUM.md).

## H9 OPS IS (APRS-IS edition)

A second app from the same code, for when the internet is up: **H9 OPS IS**. It
installs next to H9 OPS, which stays exactly as it is, with no internet
permission.

- [x] **H9 OPS IS 1.3.0:** the radio over Bluetooth plus APRS-IS. Stations,
      weather and messages around you from APRS-IS, on the same map and lists
      as the radio, marked APRS-IS or RF. Your own filter on top of the range
      (up to 500 km, 2000 stations). Optional sending to APRS-IS.
- [x] **Online map as the main map:** OpenStreetMap, USGS Topo or your own
      tiles, offline map underneath, tiles kept on the phone.
- [x] **Beacon to APRS-IS:** fixed interval or SmartBeaconing, fixed position,
      rounding, course, speed and altitude; Send beacon now; your own beacon
      on your list and map.
- [x] **Beacons over the radio too (1.3.2):** Send over the radio, APRS-IS or
      both; works with no internet.
- [x] **"Your packet was heard"** notifications; aprs.fi and QRZ.com links.
- [x] **Releases of H9 OPS IS** next to H9 OPS's (tags `is-v…`), installable
      with Obtainium.
- [x] **H9 OPS IS moved to its own repo** ([Deadly447/H9-OPS-IS](https://github.com/Deadly447/H9-OPS-IS)):
      built from the same code here, released there, so the two apps have one
      release stream each and don't get confused. Obtainium adds each by its own
      repo URL, no title filter.
- [ ] **Callsign lookup:** a station's licence details (name, class, grid,
      dates) from public databases, with what the app has heard of it.
- [x] **Acks for APRS-IS messages (1.3.1, 1.3.4):** H9 OPS IS acks messages
      from APRS-IS when logged in with a passcode and "Keep my messages off the
      internet" is off. H9 OPS never acks internet messages.
- [ ] **Acks for APRS-IS messages over APRS-IS only** (security review,
      December): today they also go out over the radio, so anyone on the
      internet can key your transmitter by messaging you. Messages an iGate
      put on the air are still acked on the air.
- [ ] **Line-length cap on APRS-IS:** stop reading a server line at about
      1 KB, so a bad server can't run the app out of memory.
- [x] **Keeps running with the app closed (1.3.5):** APRS-IS and the automatic
      beacon in a background service, back after a restart.

## Other apps and radios

The firmware already offers the standard BLE KISS service, so other BLE KISS
apps can receive through a TD-H9 today. These would open it up further, and let
H9 OPS work with radios and TNCs other than the TD-H9.

**Firmware**

- [ ] **Let other apps transmit.** A radio menu setting, "Allow other apps",
      so apps that don't know the H9 OPS PIN unlock can transmit while it's on.
- [ ] **Bluetooth pairing instead of the radio PIN.** The radio pairs with a
      passkey shown on its screen, like a headset. Every app then works through
      normal Android pairing, and unpaired devices still can't transmit.
- [ ] **KISS over classic Bluetooth.** The serial profile that many APRS apps
      on Android, Windows and Linux use instead of BLE.
- [ ] **KISS over the USB-C cable,** so a computer can use the TD-H9 as a TNC
      with any APRS program, no Bluetooth needed.
- [ ] **All the standard KISS settings** (persistence, slot time, TX tail,
      full duplex), honoured like other TNCs do. TX delay already works.
- [ ] **A tested-apps list** in the firmware README: which APRS apps and
      programs work with the TD-H9, and how to set each one up.

**App**

- [ ] **Any KISS radio or TNC.** Connect over BLE KISS, classic Bluetooth
      serial KISS, or a USB cable from the phone, not only to a TD-H9.
- [ ] **Device profiles.** Everything on a TD-H9 with H9 OPS firmware (radio
      card, PIN, transmit timing); packets, messaging, map, weather, alerts and
      tracks on any other KISS radio, with TD-H9-only settings hidden; and the
      known quirks of popular radios handled (for example switching a radio
      into KISS mode and back).

Not planned for H9 OPS: KISS over the network (a TNC on a PC or Pi). The app would
need internet permission for that, and having none is one of its promises. It
would fit H9 OPS IS.

## Firmware

- [x] **H9 OPS Desktop** for Linux and Windows: flashes the firmware (backup,
      write, read back and compare) and makes offline maps.
- [x] **P2.4:** PTT beep and MDC-1200 PTT ID (send, unit ID, lead) on voice
      transmissions, set from the radio or CHIRP.
- [x] **APRS chip updates from Windows:** H9 OPS Desktop's APRS CHIP tab
      (0.6.1, tested on a radio) and H9 APRS Updater.
- [x] **APRS decoder beta (D7beta1):** a better packet decoder for the APRS
      chip, public as a beta.
- [ ] **APRS decoder out of beta:** after field reports from more radios.
- [ ] **APRS chip updates from Linux.** Under investigation: an update from
      Linux leaves the radio at *APRS Info: Querying...* (Windows fixes it),
      though USB captures of both look the same. Once found, the APRS CHIP tab
      sends the update itself, on Linux and Windows.
- [x] **Beacon you can tune and see** (1.4.6, H9 OPS IS): smart beaconing presets or your own
      numbers; a notification after each automatic beacon saying where it went or why not.
- [x] **Radio card closes as the list scrolls** (1.4.5): in step with the finger, down to its
      top line; open again at the top.
- [x] **Firmware version in the app** (1.4.4): the radio card shows it (P2.6, P2.5 ...),
      with a note when a newer P2 is out; the Radio dialog and exported logs give the full
      version, and the programmer says which firmware the radio has when P2 settings over
      Bluetooth need P2.6.
- [x] **P2.5: programming over Bluetooth** (public 2026-12-20). The radio answers CHIRP's
      protocol on service AE30 (stock did it on TIDRADIO's phone-app service, which P2 replaced
      with BLE KISS); writing needs the radio PIN when one is set. Reading and writing work on
      a radio; PocketCHIRP reads with it.
- [x] **Band limits and compare before restoring** (1.4.2): the VHF/UHF transmit range limits
      the radio stores (used in Normal mode) in Program radio → Radio settings and the CHIRP
      driver (h9ops.4); restoring a file or backup first shows what would change, and a file for
      another model or mode is refused. To try on a radio.
- [x] **Stations: All · RF · Via** (1.4.3): RF is everything your own radio heard, digipeated
      included; Via is APRS-IS (H9 OPS IS). Before, digipeated stations went under Via.
- [x] **Stations: All · Direct · Via** (1.4.1): Direct is heard on RF by your own radio; digipeated,
      iGated and APRS-IS stations go under Via.
- [x] **Programmer in the developer log** (1.4.1): steps, retries and errors, for reports.
- [x] **A programmer in H9 OPS** (1.4.0, both editions): read, back up, edit channels and
      settings, import a CHIRP CSV and write the radio over Bluetooth (P2.5+) or USB-C. CSV
      import and settings are checked against CHIRP itself. Reading and writing over Bluetooth
      work on a radio (P2.5). Over USB some phones (Galaxy S26+) need a USB-A to C cable on an
      OTG adapter, as the radio's port doesn't make a phone act as host.
- [x] **P2.6: P2 settings over Bluetooth** (public 2026-12-20, tested on a radio 2026-12-22).
      Scan speed, APRS mute, SQ tail, RX filter, PTT beep and MDC can be written over
      Bluetooth, not only over USB. The CHIRP driver (h9ops.3) writes them over Bluetooth only
      on P2.6. To confirm on a radio.
- [x] **P2 settings from the app** (1.4.0): in Program radio → Radio settings. Over USB-C with
      P2.1+, over Bluetooth with P2.6 (to confirm on a radio).
- [ ] **PocketCHIRP writing over Bluetooth:** reading works; the first write test got no
      acknowledgement for block 0. Being looked into.
- [ ] **A browser page that flashes P2.6** from Chrome or Edge over USB, for
      computers H9 OPS Desktop doesn't run on (Mac, Chromebook).
- [ ] **P2.6 for newer TIDRADIO firmware** when TIDRADIO releases one, so
      nobody is stuck needing V1.0.38.
