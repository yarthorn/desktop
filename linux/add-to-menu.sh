#!/bin/sh
# Adds Yarthorn to the applications menu of the current user. Run again after moving the folder.
# To remove: ./add-to-menu.sh --remove
set -e
here=$(cd "$(dirname "$0")" && pwd)
apps="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
file="$apps/yarthorn.desktop"
if [ "$1" = "--remove" ]; then rm -f "$file"; echo "Removed from the menu"; exit 0; fi
mkdir -p "$apps"
cat > "$file" <<EOF
[Desktop Entry]
Type=Application
Name=Yarthorn
Comment=XMPP messenger
Exec="$here/bin/Yarthorn"
Icon=$here/lib/Yarthorn.png
Terminal=false
Categories=Network;InstantMessaging;
StartupWMClass=com-yarthorn-desktop-MainKt
EOF
echo "Yarthorn is in the menu now"
