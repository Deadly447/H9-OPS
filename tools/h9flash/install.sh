#!/usr/bin/env bash
# Install H9 OPS Desktop for this user: the h9ops-desktop, h9flash, h9aprs and h9maps commands, an
# "H9 OPS Desktop" app-menu entry, the udev rules, the sg driver at boot, and the BR23 flash loader.
# Run from anywhere: bash tools/h9flash/install.sh
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
share=${XDG_DATA_HOME:-$HOME/.local/share}
app="$share/h9flash/app"

# the window needs Tk (Ubuntu doesn't ship it with Python by default)
if ! python3 -c 'import tkinter' 2>/dev/null; then
    echo "installing python3-tk for the window"
    sudo apt-get install -y python3-tk
fi
# Ubuntu's own file window for OPEN… and BACK UP… (Ubuntu desktop ships it; minimal installs may not)
if ! command -v zenity >/dev/null; then
    echo "installing zenity for the file window"
    sudo apt-get install -y zenity
fi

driver="$here/../../chirp/tdh8.py"; [ -f "$driver" ] || driver="$here/../chirp-h9/tdh8.py"

install -d "$app" ~/.local/bin "$share/applications" "$share/icons/hicolor/scalable/apps"
install -m 755 "$here/h9flash.py" "$here/h9flash_gui.py" "$here/h9maps.py" "$here/h9aprs.py" "$app/"
install -m 644 "$here/h9maps_gui.py" "$here/h9aprs_gui.py" "$here/h9prog_gui.py" "$here/h9prog_worker.py" "$here/h9help.py" "$here/h9help_gui.py" "$driver" "$here/pmtiles_tile.py" "$here/h9flash.png" "$app/"
ln -sf "$app/h9flash.py" ~/.local/bin/h9flash
ln -sf "$app/h9maps.py" ~/.local/bin/h9maps
ln -sf "$app/h9aprs.py" ~/.local/bin/h9aprs
ln -sf "$app/h9flash_gui.py" ~/.local/bin/h9flash-gui
ln -sf "$app/h9flash_gui.py" ~/.local/bin/h9ops-desktop
install -m 644 "$here/h9flash.svg" "$share/icons/hicolor/scalable/apps/h9flash.svg"
sed "s|@BIN@|$HOME/.local/bin/h9flash-gui|" "$here/h9flash.desktop" > "$share/applications/h9flash.desktop"
command -v update-desktop-database >/dev/null && update-desktop-database "$share/applications" 2>/dev/null || true
echo "installed h9ops-desktop (also h9flash, h9aprs, h9maps) in ~/.local/bin, and H9 OPS Desktop in the app menu"
case ":$PATH:" in *":$HOME/.local/bin:"*) ;; *) echo "  (add ~/.local/bin to your PATH, or run ~/.local/bin/h9flash)";; esac

sudo rm -f /etc/udev/rules.d/99-h9flash.rules        # 0.1/0.2 put it too late for uaccess
sudo install -m 644 "$here/70-h9flash.rules" /etc/udev/rules.d/70-h9flash.rules
sudo udevadm control --reload-rules
sudo udevadm trigger --subsystem-match=scsi_generic --action=change
sudo udevadm trigger --subsystem-match=tty --action=change
sudo udevadm trigger --subsystem-match=usb --attr-match=idVendor=4c4a --action=change
echo "installed the udev rules (no sudo needed for h9flash or h9aprs; ModemManager leaves the radio's port alone)"

echo sg | sudo tee /etc/modules-load.d/h9flash-sg.conf >/dev/null
sudo modprobe sg
echo "sg driver loaded (and at every boot)"

~/.local/bin/h9flash get-loader
echo
echo "ready. Open H9 OPS Desktop from the app menu (or run h9ops-desktop)."
