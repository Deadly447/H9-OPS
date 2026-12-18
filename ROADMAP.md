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

- [ ] **H9 OPS IS, first test build** (in testing): the radio over Bluetooth
      plus APRS-IS. Stations, weather and messages around the phone from
      APRS-IS, marked "APRS-IS", on the same map and lists as the radio.
      Optional, off by default: sending to APRS-IS (messages, acks, objects,
      bulletins, shared positions) and a position beacon (rounding optional).
      Default server rotate.aprs2.net, or your own.
- [ ] **Online map as the main map** (in testing): OpenStreetMap by default
      (or USGS Topo, or your own tile server), with your offline map file
      underneath wherever there's no online tile. Tiles you've looked at stay on
      the phone (200 MB by default) and keep working without the internet.
- [ ] **More of APRS-IS** (in testing): your own APRS-IS filter on top of the
      range (buddies, callsign prefixes, packet types, areas, groups), up to
      500 km and around your own beacon, 2000 stations kept; raw GPS (NMEA) and
      grid-square positions understood (in H9 OPS too).
- [ ] **Better beacon** (in testing): SmartBeaconing (driving or on foot),
      optional course, speed and altitude, or a fixed position for a home
      station.
- [ ] **"Your packet was heard"** (in testing): a notification when one of your
      radio packets shows up on APRS-IS, saying which iGate heard you and through
      which digipeater.
- [ ] **aprs.fi and QRZ.com links** on a station (in testing).
- [ ] **Send beacon now** (in testing): one beacon to APRS-IS on demand, from
      the ⋮ menu or Settings.
- [ ] **Smoother with busy areas** (in testing): APRS-IS packets reach the
      screen once a second in a batch; stations marked APRS-IS or RF (direct
      or via a digipeater); the bottom line shows the APRS-IS link.
- [ ] **Releases of H9 OPS IS** next to H9 OPS's, installable with Obtainium.
- [ ] **Keeps running with the app closed** (in the background service, like
      the radio connection).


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
- [ ] **Firmware version in the app.** The radio already answers a version
      request (P2.4); the app will show it on the radio card and warn when the
      firmware is older than the app expects.
- [ ] **P2 settings from the app.** Scan speed, APRS mute, SQ tail, RX filter,
      PTT beep and MDC, set over Bluetooth, without CHIRP or a cable.
- [ ] **A browser page that flashes P2.4** from Chrome or Edge over USB, for
      computers H9 OPS Desktop doesn't run on (Mac, Chromebook).
- [ ] **P2.4 for newer TIDRADIO firmware** when TIDRADIO releases one, so
      nobody is stuck needing V1.0.38.
