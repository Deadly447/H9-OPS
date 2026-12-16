# H9 OPS roadmap

Ideas, not promises: no dates, and the order can change. Suggestions are
welcome in the issues.

## Field use

- [ ] **Team list.** Pin your group's callsigns and see each one at a glance:
      last heard, battery (if they send telemetry), distance and direction
      from you. For nets, searches and keeping track of who's checked in.
- [ ] **Digipeater paths and "who you hear".** Lines on the map from each
      station to the digipeater that relayed it, and a small view of which
      digipeaters you hear and how often. Handy for testing an antenna or
      picking a spot to set up.
- [ ] **Topo maps.** Raster maps (USGS topo, hillshade) alongside the street
      map, for contour lines in the backcountry. Still offline, from a file
      you make once.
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

Not planned: KISS over the network (a TNC on a PC or Pi). The app would need
internet permission for that, and having none is one of its promises.

## Firmware

- [ ] **One offline page that makes and flashes P2.4** from Chrome or Edge
      over USB, instead of the patcher plus a command-line flasher.
- [ ] **P2.4 for newer TIDRADIO firmware** when TIDRADIO releases one, so
      nobody is stuck needing V1.0.38.
