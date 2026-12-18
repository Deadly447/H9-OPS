# H9 APRS Updater (Windows)

Updates the TD-H9's **APRS chip**, the separate small chip that runs the radio's APRS side, with
TIDRADIO's `APRS-x.y.z.bin`. That's not the main firmware: the main firmware (`.fw`) is updated
with [H9 OPS Desktop](../h9flash/). Updating the APRS chip doesn't touch the main firmware, your
channels or your settings.

[H9 OPS Desktop](../h9flash/)'s **APRS CHIP** tab does the same update on Windows; this is the
stand-alone version. It's a PowerShell script with a small window: nothing to install on Windows
10 or 11. It speaks
the same protocol as TIDRADIO's own updater (written from scratch; none of its code).

## Use

1. Download `H9-APRS-Updater.bat` and `H9-APRS-Updater.ps1` into the same folder, plus the
   `APRS-x.y.z.bin` you want (TIDRADIO's).
2. Radio **off**, USB-C data cable plugged into the radio's side port and the PC. Hold
   **PTT + 7** while turning the radio on: it shows the APRS update screen.
3. Double-click `H9-APRS-Updater.bat`. Pick the radio's **COM port** (leave the baud rate at
   38400) and the `.bin` file (**Browse…**). [H9 OPS Desktop](../h9flash/)'s **APRS CHIP** tab
   checks the file and shows its SHA-256 if you want to be sure of it.
4. Click **Update** and wait. Don't unplug until it says **Update complete**.
5. The radio says the update was successful and restarts by itself. Check
   **Menu → Radio Info → APRS Info**: it shows the APRS firmware version.

If the radio ever shows **Querying...** under APRS Info, the APRS chip isn't answering: run the
update again from Windows and it comes back.

**Windows says it won't run scripts?** The `.bat` starts PowerShell with
`-ExecutionPolicy Bypass` for this one script, so double-click the `.bat`, not the `.ps1`.

**Test without a radio:** `powershell -File H9-APRS-Updater.ps1 -SelfTest` sends files of
different sizes to a pretend radio and checks every block.

## Why Windows only

Updates sent from Linux, with identical USB traffic as far as captures show, left the radio at
*APRS Info: Querying...* until it was updated again from Windows. Until that's understood, H9 OPS
Desktop's APRS CHIP tab on Linux only checks the file. See [the H9 OPS Desktop
README](../h9flash/README.md#aprs-chip).
