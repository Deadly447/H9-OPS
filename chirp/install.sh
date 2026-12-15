#!/usr/bin/env bash
# CHIRP for the TD-H9 on Linux: installs CHIRP-next if needed, our copy of the
# TD-H9 driver, serial-port access, a udev rule that keeps ModemManager off the
# radio's USB-C port, and a "CHIRP (TD-H9)" app-menu entry that starts CHIRP
# with the driver already loaded.
#
#   bash install.sh                          # CHIRP already installed
#   bash install.sh chirp-YYYYMMDD-py3-none-any.whl   # install/upgrade CHIRP too
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
share=${XDG_DATA_HOME:-$HOME/.local/share}
dest="$share/chirp-h9"
whl=${1:-}

need=()
python3 -c 'import wx' 2>/dev/null || need+=(python3-wxgtk4.0)
command -v pipx >/dev/null || need+=(pipx)
if ((${#need[@]})); then
    echo "installing ${need[*]}"
    sudo apt-get install -y "${need[@]}"
fi

if [[ -n "$whl" ]]; then
    pipx uninstall chirp >/dev/null 2>&1 || true
    pipx install --system-site-packages "$whl"
elif ! pipx list --short 2>/dev/null | grep -q '^chirp '; then
    echo "CHIRP isn't installed. Download chirp-…-py3-none-any.whl from"
    echo "  https://archive.chirpmyradio.com/chirp_next/  (newest next-… folder)"
    echo "then run: bash $0 /path/to/chirp-…-py3-none-any.whl"
    exit 1
fi
chirp_bin=$(command -v chirp || echo "$HOME/.local/bin/chirp")
echo "CHIRP: $(pipx list --short | grep '^chirp ')"

install -d "$dest" "$share/applications"
install -m 644 "$here/tdh8.py" "$dest/tdh8.py"
echo "driver: $dest/tdh8.py ($(grep -m1 -o 'Ver beta [0-9.]* + h9ops\.[0-9]*' "$here/tdh8.py"))"

icon=$(ls "$share"/pipx/venvs/chirp/lib/python3*/site-packages/chirp/share/chirp.png 2>/dev/null | head -1 || true)
cat > "$share/applications/chirp-td-h9.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=CHIRP (TD-H9)
Comment=Program the TD-H9 (USB-C or K1 cable)
Exec=$chirp_bin --module $dest/tdh8.py %F
Icon=${icon:-chirp}
Terminal=false
Categories=Utility;HamRadio;
StartupWMClass=chirp
EOF
command -v update-desktop-database >/dev/null && update-desktop-database "$share/applications" 2>/dev/null || true
echo "app menu: CHIRP (TD-H9)"

sudo install -m 644 "$here/70-td-h9-serial.rules" /etc/udev/rules.d/70-td-h9-serial.rules
sudo udevadm control --reload-rules
echo "udev: ModemManager leaves the TD-H9's USB-C port alone (replug the radio once)"

if id -nG "$USER" | grep -qw dialout; then
    echo "serial: you're in the dialout group"
else
    sudo usermod -aG dialout "$USER"
    echo "serial: added you to dialout. Log out and back in before using CHIRP."
fi
echo
echo "ready. Open CHIRP (TD-H9), then Radio → Download from radio: port /dev/ttyACM0, TIDRADIO, TD-H9."
