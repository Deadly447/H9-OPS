"""What the HELP tab says. SECTIONS is [(title, [(name, heading, text)])]; `name` is the setting's name in
the PROGRAM tab when there is one (test_h9help.py checks that every setting shown there is explained here)."""

import re

SECTIONS = [
    ("Radio not found", [
        ("", "Start here", """Go down this list in order. Most problems are one of the first three.

1. Is the radio in the right mode for the tab you're on?
     PROGRAM     just turn it on normally
     FIRMWARE    hold PTT + 3 while turning it on (update mode)
     APRS CHIP   hold PTT + 7 while turning it on (APRS update mode)
2. Is it a data cable? Many USB-C cables only charge.
3. Is it a USB-C to USB-C cable? Some radios and computers don't see each other over one. Try a USB-A to USB-C cable.
4. Plug straight into the computer, not through a hub or dock, and try another port.
5. Push the plug all the way in. A radio case or belt clip can hold it out.
6. Close anything else that could be using the radio, such as CHIRP.
7. Charge the battery, turn the radio off and on, and plug it in again."""),
        ("", "PROGRAM says \"no radio found\"", """The computer doesn't see the radio's USB port at all, so it's the cable, the USB port or the radio's power, not a setting. The radio has to be on: with it off, there's nothing to see.

On Linux, run  ls /dev/ttyACM*  with the radio plugged in and on. It should list /dev/ttyACM0. If it doesn't, change the cable first."""),
        ("", "The port is there, but \"the radio didn't answer\"", """The cable works and the radio isn't listening:

  - It may be in update mode (PTT + 3) or APRS update mode (PTT + 7). Turn it off and on again normally.
  - It may be receiving or transmitting. Turn the volume up a little, pick a quiet channel and try again.
  - With more than one USB device plugged in, check the port menu: the radio's port says TD-H9.
  - With a K1 cable (the two-pin plug), push the plug in hard. It often looks in when it isn't."""),
        ("", "FIRMWARE keeps saying \"waiting for update mode\"", """Turn the radio off, plug the cable in, then hold PTT and 3 together and turn it on while holding both. The screen stays dark or shows an update screen: that's right.

Some TD-H9s use PTT + 2 instead of PTT + 3. If 3 just starts the radio normally, try 2.

If Windows offers to format a disk, click Cancel. That disk is the radio."""),
        ("", "It worked before and stopped", """Unplug the cable, turn the radio off, wait a few seconds, turn it on and plug it in again. If it still isn't found, close this program and start it again."""),
    ]),
    ("Errors and fixes", [
        ("", "\"Another program is using the radio's port\"", """Only one program can talk to the radio at a time. Close the one it names (often CHIRP) and try again."""),
        ("", "\"You don't have permission to use the port\"", """Linux only lets members of the dialout group use serial ports. In a terminal, run:

  sudo usermod -aG dialout $USER

then log out and back in. You only do this once."""),
        ("", "\"This tab uses CHIRP, and it wasn't found\"", """The PROGRAM tab borrows CHIRP to talk to the radio. Install it with chirp/install.sh from the H9 OPS download, then start this program again."""),
        ("", "\"The radio is a TD-H9 (GMRS mode) and these channels are from...\"", """The file came from a radio in another mode, and the two store channels differently. Nothing was written. Either switch the radio to the mode in the message, or EXPORT the channels to a CSV, READ this radio and IMPORT the CSV. See "Radio modes"."""),
        ("", "\"The radio isn't as it was when you read it\"", """Something was changed on the radio itself after you read it. WRITE ANYWAY replaces that with what's on the page. To keep it, cancel and READ again."""),
        ("", "\"The write stopped part way\"", """The cable moved or the radio turned off. The radio may hold half of the changes. Plug it back in and WRITE again. If you want it back as it was, OPEN .IMG the file the message names and write that."""),
        ("", "\"The radio doesn't hold what was written\"", """After every write, this program reads the radio back and compares. Something didn't stick: WRITE again. If it keeps happening, try another cable. On TIDRADIO's stock firmware, APRS and GPS settings don't save properly over a cable; P2 firmware fixes that."""),
        ("", "I wrote a channel, but don't see it on the radio", """The radio is probably in frequency (VFO) mode. Switch it to channel (MR) mode. If the channel is there but is skipped when scanning, set Scan to Yes."""),
        ("", "I can hear the repeater, but it doesn't hear me", """Check, in this order: the offset and its direction (+ or \u2212), the TX tone, then the power. A repeater ignores you if the TX tone is wrong. You don't need an RX tone to use one."""),
        ("", "I hear nothing on a channel that should be busy", """Set RX tone to Off. With an RX tone set, the radio stays silent unless the other station sends exactly that tone. Also check that the mode matches: FM for most repeaters, AM for aircraft."""),
        ("", "TX says \"off\" for a channel I didn't set to receive only", """The radio can't transmit on that frequency in the mode it's in, so the channel can only listen."""),
        ("", "Some rows of my CSV weren't used", """The log says which rows and why. The usual reasons: a frequency the radio doesn't cover, a digital mode (DMR, D-STAR, Fusion), or no free channel left. Names are cut to 8 characters. Rows without a channel number go in the first free channels."""),
        ("", "I made a mess of it", """Before you write: UNDO, or READ the radio again.

After you write: every read and write saves the radio first, in the h9-backups folder in your home folder. OPEN .IMG the newest "before-write" file and write it back."""),
    ]),
    ("Radio modes", [
        ("", "Normal, HAM and GMRS", """The TD-H9 is three radios in one, and its mode decides where it can transmit:

  NORMAL   The widest range. Its limits are the VHF and UHF limits stored in the radio.
  HAM      Set up for the amateur bands.
  GMRS     Set up for GMRS. Channels 1 to 54 only take GMRS frequencies; put anything else from 55 up.

After READ RADIO, the PROGRAM tab says which mode the radio is in."""),
        ("", "Changing the mode", """1. READ the radio first, so there's a backup, and EXPORT your channels to a CSV.
2. Turn the radio off.
3. Hold PTT and * (star) while turning it on.
4. Pick the mode on the screen.

Owners report that changing the mode wipes the radio's channels and settings. Afterwards, READ the radio and IMPORT your CSV. A backup .IMG from one mode can't be written to a radio in another. That's also why the mode isn't under RADIO SETTINGS: it has to be changed on the radio."""),
        ("", "Keys to hold while turning it on", """  PTT + 3   update mode, for the FIRMWARE tab (PTT + 2 on some radios)
  PTT + 7   APRS update mode, for the APRS CHIP tab
  PTT + *   change between Normal, HAM and GMRS

To get out of any of them, turn the radio off and on again."""),
    ]),
    ("Programming", [
        ("", "How it works", """1. READ RADIO copies everything from the radio to this page.
2. Change what you like. Nothing goes to the radio yet.
3. WRITE TO RADIO saves a backup, sends the changes, then reads the radio back to check.

A setting's name turns amber when you've changed it and it isn't in the radio yet. On RADIO SETTINGS and APRS SETTINGS, click a setting's name to see what it does."""),
        ("", "Working with channels", """  Double-click          edit a channel
  Ctrl-click            pick several, then EDIT changes them all at once
  Shift-click           pick a run of channels
  \u25b2 \u25bc  (Alt + arrows)    move the picked channels up or down
  COPY, PASTE           (Ctrl+C, Ctrl+V) pastes into free channels, never over one
  SORT                  by name or frequency; pick several to sort only those
  UNDO, REDO            (Ctrl+Z, Ctrl+Y) for changes to channels"""),
        ("", "CSV files", """A CSV is a spreadsheet of channels. EXPORT makes one that opens in LibreOffice, Excel or CHIRP. IMPORT reads CHIRP's columns, which is also what RepeaterBook's CHIRP export gives you.

The Location column is the channel number. IMPORT replaces channels with the same number and leaves the rest alone, unless you tick "IMPORT clears channels not in the CSV".

A CSV holds channels only, and not their PTT ID, Busy Lock, Hopping RX or Scramble. For a full copy of the radio, use SAVE .IMG."""),
        ("", ".IMG files and backups", """An .IMG is a full copy of the radio's channels and settings, and CHIRP can open it too. One is saved in the h9-backups folder in your home folder every time you read or write.

Keep them private: they hold your callsign, your channels, and your fixed position if you set one."""),
    ]),
    ("Channel settings", [
        ("number", "Channel", "The channel's number on the radio, 1 to 199. Change it to move the channel."),
        ("name", "Name", "What the radio shows for the channel, up to 8 characters."),
        ("rx", "RX MHz", "The frequency you listen on. For a repeater, it's the one the repeater is listed under."),
        ("tx", "Transmit", """Where the radio transmits:

  Same as RX      talking straight to another radio (simplex)
  RX + offset     GMRS repeaters, and many others
  RX \u2212 offset     the rest: the repeater's listing says which
  Own frequency   any other transmit frequency
  Receive only    PTT does nothing: for weather, aircraft and public safety"""),
        ("shift", "Offset", "How far the transmit frequency is from RX. In the US it's usually 0.6 MHz on 2 meters, and 5 MHz on 70 cm and GMRS."),
        ("txtone", "TX tone", """A tone sent under your voice. Repeaters ignore you without the right one. It's also called CTCSS, PL or "access tone" (127.3), or DCS or DPL when it's a code (D023N). N is normal, I is inverted. Off sends none."""),
        ("rxtone", "RX tone", "The radio stays silent unless the other station sends this tone. It hides other people on the same frequency from you. It doesn't make you private: they can still hear you. Leave it Off if you're not sure."),
        ("mode", "Mode", """  FM    wide, 25 kHz: most amateur and GMRS repeaters
  NFM   narrow, 12.5 kHz: public safety, business, MURS, FRS
  AM    aircraft
  NAM   narrow AM

On the wrong one, voices sound faint, or loud and distorted."""),
        ("power", "Power", "Low, Mid or High. Low saves the battery and is enough for people nearby."),
        ("scan", "Scan", "Yes: the radio includes this channel when it scans. No: it skips it."),
        ("pttid", "PTT ID", """Sends the radio's own ID as touch-tone beeps when you talk: BOT when you press PTT, EOT when you let go, BOTH for both. Off for normal use. This isn't MDC: see MDC Send."""),
        ("bcl", "Busy Lock", "On: PTT does nothing while someone else is using the channel, so you can't talk over them. With it on, noise or interference can also stop you from transmitting."),
        ("freqhop", "Hopping RX", "TIDRADIO's frequency hopping. It only works between radios that both have it on, so leave it Off for repeaters and other brands."),
        ("scramble", "Scramble", "Garbles your voice so other radios can't follow it. Everyone needs the same number. It's simple scrambling, not encryption, and it's easy to undo. Leave it Off for repeaters."),
    ]),
    ("P2 settings", [
        ("", "What these are", "Settings that H9 OPS P2 firmware adds to the radio. If the tab says the radio has none, it's on TIDRADIO's stock firmware or a P2 before P2.1. They take effect as soon as they're written."),
        ("p2_speed", "Scan Speed", "How fast the radio steps through channels when it scans. Slow is TIDRADIO's speed. Fast covers more, but can pass over a weak or very short transmission."),
        ("p2_mute", "APRS Mute", "On: you don't hear APRS packets on channel B, but the radio still decodes them. It only mutes while APRS is on and listening on channel B, so B sounds normal otherwise."),
        ("p2_sqtail", "SQ Tail", "How quickly the speaker closes when the other station stops talking. Shorter means less of the crunch of noise at the end. If weak stations sound chopped, go back a step toward Stock."),
        ("p2_rxfilter", "RX Filter", "How much of the received audio gets through. Wide and Wide+ sound clearer and less muffled, with more hiss on weak signals. Stock is TIDRADIO's setting."),
        ("p2_txbeep", "PTT Beep", "A short beep in your own speaker when you press PTT, before the radio transmits. Nobody else hears it."),
        ("p2_mdc_send", "MDC Send", "Sends your unit ID as a short data burst, the way Motorola radios do. Radios and apps that read MDC-1200 show who's talking; on others it's a quick chirp. Choose the start of a transmission, the end, or both."),
        ("p2_mdc_lead", "MDC Lead", "How long the radio transmits before the burst, so the other radio or the repeater is listening in time. If your ID gets missed, try a longer one."),
        ("p2_mdc_id", "MDC ID", "Your radio's unit ID: four characters, 0 to 9 and A to F. Give every radio in the group its own. The radio's own menu only takes 0000 to 9999."),
    ]),
    ("Sound, transmitting", [
        ("settings_squelch", "Squelch", "How strong a signal has to be before you hear it. 0 is open all the time (constant hiss), 9 only lets strong ones through. 3 or 4 suits most places. If weak stations cut in and out, lower it."),
        ("settings_tailclean", "Remove tail", "On: the radio tries to cut the short burst of noise when a transmission ends. TIDRADIO calls it tail tone suppression. The P2 setting SQ Tail shortens it further."),
        ("mic_gain", "Mic Gain", "How loud you sound to others, 0 to 9. If people say you're quiet, raise it. If you sound distorted, lower it or hold the radio farther away."),
        ("settings_beep", "Key beep", "A beep with every key press."),
        ("settings_voiceprompt", "Voice prompts", "A voice says the keys and menu choices."),
        ("settings_rogerprompt", "Roger Beep", "A tone sent on the air when you let go of PTT. Many repeater users find it annoying, so it's best left Off."),
        ("settings_voxgain", "VOX", "The radio transmits when it hears you talk, with no PTT. Higher numbers need less voice, and also react to wind and background noise. Off for normal use."),
        ("settings_voxdelay", "VOX delay", "How long the radio keeps transmitting after you stop talking, with VOX on."),
        ("settings_tot", "Time limit", "The longest the radio transmits in one go, also called the time-out timer. It stops a stuck PTT from blocking the channel and running down the battery. 180s suits most repeaters."),
        ("misc_pttdelay", "PTT delay", "How long the radio keeps transmitting after you let go of PTT."),
        ("misc_talkaround", "Talk around", "On: the radio transmits on the frequency it listens on, ignoring the offset, so you can talk straight to someone nearby when the repeater is down. Turn it Off to use repeaters again."),
        ("settings_rptrtone", "Repeater tone", "A short tone that opens some repeaters, mostly in Europe (1750 Hz). Set one of the buttons to Tone to send it. This isn't the TX tone in a channel."),
        ("settings_alarm", "Alarm", "What the alarm button does. On Site: only this radio sounds. TX Alarm: it also transmits the alarm to everyone on the channel."),
        ("misc_callcode", "Call code", "Which of the radio's 8 stored call codes to use. TIDRADIO's manual says little more about it."),
    ]),
    ("Screen, buttons", [
        ("button_ssidekey1", "PF1 short", """What a quick press of the PF1 side button does. The choices are the same for the other buttons:

  FM Radio    the FM broadcast radio
  GNSS SW     GPS on or off
  Tone        send the Repeater tone
  Alarm       the alarm
  Weather     the weather channels
  PTT2        transmit on the other side (B)
  OD PTT      PTT for TIDRADIO's phone app
  Cancel Sq   open the squelch, to hear a weak signal (long press only)"""),
        ("button_lsidekey1", "PF1 long", "What holding PF1 does. See PF1 short for the choices."),
        ("button_ssidekey2", "PF2 short", "What a quick press of PF2 does. See PF1 short for the choices."),
        ("button_lsidekey2", "PF2 long", "What holding PF2 does. See PF1 short for the choices."),
        ("button_stopkey1", "Top short", "What a quick press of the top button does. See PF1 short for the choices."),
        ("button_ltopkey1", "Top long", "What holding the top button does. See PF1 short for the choices."),
        ("settings_keyautolock", "Auto key lock", "On: the keypad locks by itself after a while, so it can't be pressed by accident. PTT still works."),
        ("menu_display", "Display", "Single shows one side of the radio. Dual and Classic show both, laid out differently."),
        ("settings_mdfa", "Side A shows", "Whether side A shows a channel's name or its frequency."),
        ("settings_mdfb", "Side B shows", "Whether side B shows a channel's name or its frequency."),
        ("settings_brightness", "Brightness", "Screen brightness, 1 to 5. Lower saves battery."),
        ("settings_ligcon", "Backlight", "How long the screen stays lit after a key press. CONT keeps it on all the time, which uses the most battery."),
        ("settings_txled", "Lit on TX", "On: the screen lights up when you transmit."),
        ("settings_rxled", "Lit on RX", "On: the screen lights up when a signal comes in. Off saves battery and keeps the radio dark at night."),
        ("menu_color", "Menu color", "The color of the menus."),
        ("menu_lang", "Language", "The language of the radio's menus. If they're in one you can't read, set English here and write."),
        ("settings_breathled", "Breathing LED", "The timing of the light that slowly fades in and out. Off turns it off."),
        ("settings_save", "Power save", "The radio sleeps between listens to save battery: 1:4 sleeps the most. It can miss the start of a transmission, and it misses APRS packets, so use Off for APRS."),
        ("settings_ponmsg", "Start screen", "What the radio shows when it's turned on: the battery voltage, your text, or a picture."),
        ("poweron_msg_msg1", "Start line 1", "The first line of text shown when Start screen is Message, up to 16 characters. Spaces in front center it. A name or phone number helps a lost radio get home."),
        ("poweron_msg_msg2", "Start line 2", "The second line of the start text."),
        ("poweron_msg_msg3", "Start line 3", "The third line of the start text."),
    ]),
    ("Sides A and B, scan", [
        ("settings_dualwatch", "Dual watch", "On: the radio listens to both sides, A and B, by switching between them. Off: it only listens to the side in use. Switching can miss the start of a packet, so if APRS packets get lost, try it Off."),
        ("settings_aworkmode", "A works by", "VFO: you type a frequency. Channel: you pick from your channels. VFO+Channel: both."),
        ("settings_adefchan", "A channel", "The channel side A is on."),
        ("settings_astep", "A step", "How far each press of up or down moves the frequency, when side A is set by frequency."),
        ("settings_bworkmode", "B works by", "The same as A works by, for side B."),
        ("settings_bdefchan", "B channel", "The channel side B is on."),
        ("settings_bstep", "B step", "The same as A step, for side B."),
        ("settings_scanmode", "Scan mode", """What a scan does when it finds a signal:

  TO   stop for a moment, then move on even if it's still busy
  CO   stay until the signal ends, then move on
  SE   stop there and end the scan"""),
        ("menu_hangtime", "Scan hang time", "How long the scan waits before it moves on."),
        ("menu_ranger_low", "Search from MHz", "Where a frequency scan starts, in whole MHz."),
        ("menu_ranger_high", "Search to MHz", "Where a frequency scan ends, in whole MHz."),
    ]),
    ("Bluetooth, FM, more", [
        ("bluetooth_on", "Bluetooth", "Turns the radio's Bluetooth on or off. The H9 OPS app needs it On."),
        ("bluetooth_mode", "BT mode", "Receiver: the radio connects to a phone. Emitter: a headset, microphone or Bluetooth PTT button connects to the radio. Use Receiver for the H9 OPS app."),
        ("bluetooth_odptt", "OD PTT", "For TIDRADIO's phone app. OD: PTT talks through the app only. OD+Analog: it also transmits on the radio."),
        ("bluetooth_odmode", "OD mode", "For TIDRADIO's phone app: whether audio stays on this radio (Local) or is passed between the radio and the app (Forward, Full). H9 OPS doesn't use it."),
        ("bluetooth_micgain", "BT mic gain", "How loud a Bluetooth microphone is, 1 to 5."),
        ("bluetooth_spkgain", "BT speaker gain", "How loud Bluetooth audio is, 1 to 5."),
        ("settings_fmworkmode", "FM works by", "VFO: tune the FM broadcast radio by frequency. CH: use the presets below."),
        ("settings_fmdefch", "FM channel", "The preset the FM radio starts on."),
        ("settings_fmrec", "FM interrupt", "On: a call on your channel interrupts the music for a few seconds. Off: you may miss calls while listening to FM."),
        ("fm.", "Presets 1 to 25", "Your FM stations, in MHz: 98.1. Empty a box to remove the preset."),
        ("sms_on", "Messages", "Turns the radio's own text messages on or off."),
        ("sms_mode", "Send by", "RF: TIDRADIO's own format, for other TD-H9s. APRS: as APRS messages."),
        ("sms_rxfilter", "Message filter", "Filters the messages the radio receives. TIDRADIO doesn't say exactly how, so if messages go missing, try it Off."),
        ("morse_on", "Morse", "Turns the Morse code feature on or off."),
        ("morse_keytype", "Key type", "Straight: you time the dots and dashes yourself. Iambic: a paddle, and the radio times them."),
        ("morse_speed", "Speed", "Words per minute. Both radios have to be set the same for the receiving one to decode it."),
        ("morse_tone", "Tone", "The pitch you hear."),
        ("morse_power", "Morse power", "The transmit power for Morse."),
        ("morse_rxthresh", "RX threshold", "How strong the Morse signal has to be to be decoded. If letters come out wrong or missing, try another one."),
    ]),
    ("DTMF codes", [
        ("", "What DTMF is", "Touch-tone beeps, like on a phone. Radios can use them to call each other, to control repeaters, and to identify themselves. Most people never need these settings. Codes can have 0 to 9, A to D, * and #."),
        ("settings_dtmfdecode", "DTMF decode", "On: the radio listens for DTMF calls to it."),
        ("settings_dtmfdecoderesp", "When called", "What the radio does when it's called by its code: nothing, ring, call back, or both."),
        ("settings_dtmfautorst", "Reset after", "How long after a DTMF call the radio goes back to normal."),
        ("settings_dtmfst", "Hear your tones", "On: you hear the tones your own radio sends."),
        ("settings_dtmfspeed", "Tone length", "How long each tone lasts. If a repeater misses digits, use a longer one."),
        ("id.code", "Own ID", "This radio's DTMF ID, up to 3 digits. Others use it to call you."),
        ("group_code", "Group code", "The character that stands for \"everybody\" in a DTMF call."),
        ("pttid.bot.code", "PTT ID start", "The code sent when you press PTT, on channels with PTT ID set to BOT or BOTH."),
        ("pttid.eot.code", "PTT ID end", "The code sent when you let go of PTT, on channels with PTT ID set to EOT or BOTH."),
        ("dtmf.", "Memory 1 to 8", "Codes you use often, such as a repeater's commands, up to 15 characters each."),
        ("remote.stun.code", "Stun code", "Anyone who sends this code can stop this radio from transmitting, until it's undone. Leave it empty unless your group really uses it."),
        ("remote.kill.code", "Kill code", "Anyone who sends this code can shut this radio down. Leave it empty unless your group really uses it."),
        ("settings_stun", "Stunned", "On means the radio was stunned with the Stun code. Set it to Off and write to get it back. It can't be turned on here."),
        ("settings_kill", "Killed", "On means the radio was disabled with the Kill code. Set it to Off and write to get it back. It can't be turned on here."),
    ]),
    ("Transmit range", [
        ("", "What these do", "Where the radio can transmit in Normal mode. HAM and GMRS modes use their own limits and ignore these. Turn the radio off and on again after changing them."),
        ("limits.vhf_low", "VHF from MHz", "The lowest VHF frequency the radio transmits on. TIDRADIO's is 136."),
        ("limits.vhf_high", "VHF to MHz", "The highest VHF frequency the radio transmits on. TIDRADIO's is 174."),
        ("limits.uhf_low", "UHF from MHz", "The lowest UHF frequency the radio transmits on. TIDRADIO's is 400."),
        ("limits.uhf_high", "UHF to MHz", "The highest UHF frequency the radio transmits on. TIDRADIO's is 520."),
        ("settings_tx200", "200 MHz TX", "On: opens 220 to 260 MHz for transmitting."),
        ("settings_tx350", "350 MHz TX", "On: opens 350 to 390 MHz for transmitting."),
        ("settings_tx500", "500 MHz TX", "On: opens the range up to 520 MHz for transmitting."),
    ]),
    ("APRS settings", [
        ("", "What APRS does", "The radio sends short data packets with its callsign and position, and shows the ones it hears. To send anything it needs APRS on, a callsign, a position (GPS or fixed), and something that starts a beacon: a timer or PTT."),
        ("aprs_on", "APRS", "Turns the radio's APRS on or off."),
        ("aprs_gpssite", "Position from", "GPS Coord sends where you are, and GPS has to be on. Fix Coord always sends the fixed latitude and longitude below: for a base station, or if you don't want to share where you really are."),
        ("aprs_call", "Callsign", "Your callsign, 6 characters at most, without the -7 part. That goes in SSID."),
        ("aprs_ssid", "SSID", "The number after your callsign, so several of your stations can be told apart. By custom, 7 is a handheld, 9 a vehicle, and 0 (no number) a home station."),
        ("aprs_ssidsymbol", "Symbol table", "APRS has two sets of map symbols: Primary and Alternate. Choosing a table changes the list under Symbol."),
        ("aprs_icon", "Symbol", "The picture other people see for you on their map."),
        ("aprs_custinfo", "Comment", "A short text sent with every beacon, up to 64 characters. Shorter is better: long packets are more likely to get lost."),
        ("aprs_micestart", "Mic-E", "On: beacons use Mic-E, a shorter packet that carries a status. Off: plain position packets, which the most programs can read. If you're not sure, leave it Off."),
        ("aprs_mictype", "Mic-E status", "The status sent when Mic-E is on, such as Off Duty or En Route. Don't pick Emergency unless it is one: people do respond to it."),
        ("aprs_route1", "Route 1", "The first kind of digipeater asked to repeat your packet. WIDE1 is usual for a handheld or a vehicle. Leave it empty to be heard only directly."),
        ("aprs_route1count", "Route 1 hops", "How many times Route 1 may repeat it. WIDE1 with 1 hop is written WIDE1-1."),
        ("aprs_route2", "Route 2", "The next kind of digipeater, usually WIDE2, for the wide-area ones on hilltops."),
        ("aprs_route2count", "Route 2 hops", "How many times Route 2 may repeat it. 1 is a good start. More hops fill the channel for everyone and rarely help."),
        ("aprs_reportvoltage", "Report voltage", "Adds the battery voltage to your beacons."),
        ("aprs_reportsats", "Report sats", "Adds the number of GPS satellites in view to your beacons."),
        ("aprs_reportmilage", "Report mileage", "Adds the distance the radio has traveled to your beacons."),
        ("aprs_ptt_linkage", "On PTT", "On: the radio beacons when you talk. One published guide found that the timed beacon stops while this is on, so use one or the other."),
        ("aprs_timed_beacon", "Timed beacon", "On: the radio beacons by itself, as often as you set in Every (seconds)."),
        ("aprs_timing", "Every (seconds)", "The time between timed beacons. 600 is every 10 minutes, good when you're staying put. 120 is every 2 minutes, good on the move."),
        ("aprs_rxchan", "APRS RX channel", "Which side of the radio listens for APRS: A, B, or none (OFF). Put your APRS frequency on that side."),
        ("aprs_txchan", "APRS TX channel", "Which side of the radio beacons go out on. CHA-Lock and CHB-Lock keep to that side. TIDRADIO doesn't explain the Auto and CHA+CHB choices, so use a Lock, on the same side as APRS RX channel, unless you've tried the others."),
        ("aprs_pttprio", "PTT Priority", "Who goes first when you talk and a beacon is due. Call: your voice. APRS: the beacon. Use Call on a radio you talk on."),
        ("aprs_rxautopop", "RX popup", "On: a received beacon pops up on the radio's screen."),
    ]),
    ("Digipeater", [
        ("", "What it does", "The radio can repeat other stations' APRS packets, to extend coverage where there's no digipeater. Leave both DIGIs Off on a radio you carry: an extra digipeater in an area that already has one makes things worse for everybody."),
        ("aprs_digifwdch", "Forward on", "Which side of the radio repeats packets: A, B, or both."),
        ("aprs_digi1on", "DIGI1 Enable", "On: repeats packets that ask for the name in DIGI1 Name."),
        ("aprs_digi1name", "DIGI1 Name", "The route name DIGI1 answers to, such as WIDE1."),
        ("aprs_digi2on", "DIGI2 Enable", "On: repeats packets that ask for the name in DIGI2 Name."),
        ("aprs_digi2name", "DIGI2 Name", "The route name DIGI2 answers to, such as WIDE2."),
        ("aprs_digiwaitb4fwd", "Wait first", "How many seconds to wait before repeating a packet, so it doesn't collide with another digipeater."),
        ("aprs_remotepw", "Remote password", "TIDRADIO's password for controlling the relay remotely. Its manual gives 123456 as the default and says little else. Change it if you turn the digipeater on."),
    ]),
    ("GPS", [
        ("gnss_on", "GPS", "Turns the radio's GPS on or off. It needs a view of the sky, and the first fix can take several minutes. It uses battery all the time."),
        ("gnss.fixlon.lat", "Fixed latitude", "The latitude sent when Position from is Fix Coord, in decimal degrees: 37.8714. South is negative."),
        ("gnss.fixlon.lon", "Fixed longitude", "The longitude sent when Position from is Fix Coord, in decimal degrees. West is negative, so all of the lower 48 states are: -109.3425."),
        ("gnss.fixalt", "Fixed altitude", "The altitude sent when Position from is Fix Coord, in the unit chosen in Altitude unit. After changing the unit, write and read the radio before typing a new altitude."),
        ("gnss_gpspos", "Shown as", "How the radio's screen shows positions: degrees, degrees and minutes, or degrees, minutes and seconds."),
        ("gnss_gpstz", "Time zone", "Hours from UTC, for the radio's clock. Mountain time is UTC-7 in winter and UTC-6 in summer: the radio doesn't change it for you."),
        ("gnss_gpsspeed", "Speed unit", "The unit for speed on the radio's screen."),
        ("gnss_gpsdist", "Distance unit", "The unit for distance on the radio's screen. Sea is nautical miles."),
        ("gnss_gpsalt", "Altitude unit", "Meters or feet, on the radio's screen and for Fixed altitude."),
    ]),
    ("Updating firmware", [
        ("", "How to update", """1. Charge the radio.
2. READ RADIO on the PROGRAM tab, to have your channels saved.
3. Radio off, cable in, hold PTT + 3 while turning it on (PTT + 2 on some radios).
4. On the FIRMWARE tab, check that the right .fw file is loaded and says "checks OK".
5. Click UPDATE and don't touch the cable until it says "update: done".

It saves the whole radio first, and doesn't touch your channels or settings."""),
        ("", "It stopped part way, or the radio won't start", "Put it in update mode again and click UPDATE again. Update mode is built into the radio's chip and works even with no working firmware."),
        ("", "WRONG RADIO", "The radio isn't a TD-H9, or not one this firmware is made for. Nothing was written, and UPDATE stays off."),
        ("", "\"Not a TD-H9 .fw file\" or \"damaged\"", "The download is incomplete or isn't the main firmware. Download it again; right-click the link and choose \"Save link as\" if it opens in the browser. A file called APRS-something.bin belongs on the APRS CHIP tab."),
        ("", "Which version is on my radio?", "On the radio: Menu, then Radio Info. H9 OPS firmware ends in P2 and a number, such as V1.0.38.P2.6."),
    ]),
    ("APRS chip", [
        ("", "What it is", "APRS runs on a second chip in the radio, with its own firmware: a file called APRS-something.bin. It's separate from the main firmware, and updating one doesn't change the other."),
        ("", "Updating it", """Use Windows. On Linux this tab checks the file but doesn't send it, because radios updated from Linux stayed on "Querying...".

1. Radio off, cable in, hold PTT + 7 while turning it on.
2. Tick the box that says so, then click UPDATE.
3. Afterwards, look at Menu, Radio Info, APRS Info on the radio."""),
        ("", "APRS Info stays on \"Querying...\"", "The chip has no working firmware. Put the radio in APRS update mode again (PTT + 7) and update it from Windows. The rest of the radio still works."),
    ]),
    ("Offline maps", [
        ("", "Making a map", """1. On the MAPS tab, type coordinates, paste a map link, or PICK ON A MAP.
2. Choose how many miles each way.
3. Tick the maps you want. Street map and Terrain are a good start. USGS topo and Satellite cover the US only.
4. ESTIMATE SIZES, then MAKE MAPS."""),
        ("", "Putting it on the phone", "Copy the files to the phone. In H9 OPS, open the menu, then Map file. The street map goes under \"Choose the map file\", and terrain, topo or satellite under \"Terrain\"."),
        ("", "The map is huge or takes too long", "Use fewer miles or a lower zoom. Each extra zoom level makes the file about four times as big. Topo and satellite carry on where they stopped if you start them again."),
    ]),
]


def find(words):
    """Entries with all the words, as [(section, name, heading, text)]: those with them in the heading first."""
    words = words.lower().split()
    hits = [(s, n, h, t) for s, items in SECTIONS for n, h, t in items
            if all(w in f"{s} {h} {t}".lower() for w in words)]
    return sorted(hits, key=lambda x: not all(w in x[2].lower() for w in words))


def place(name):
    """The section a setting is explained in, or None."""
    return next((s for s, items in SECTIONS for n, _, _ in items if n and n == entry(name)), None)


def entry(name):
    """The name a setting is explained under: the numbered ones share one ("fm.7" is "fm.")."""
    return re.sub(r"^(fm|dtmf)\..*", r"\1.", name)
