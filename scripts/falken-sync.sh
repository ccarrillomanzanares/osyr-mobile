#!/bin/sh
# Copies the Falken host and the applications the phone ships from OSYR's synced copy (the same commit the
# laptop's image carries; its VERSION file says which). Run it when OSYR syncs a new Falken.
set -eu
here=$(cd "$(dirname "$0")/.." && pwd)
src=${OSYR:-$HOME/osyr}/board/osyr/rootfs-overlay/usr/lib/falken
dest="$here/app/src/main/falken"
APPS="notes agenda"
rm -rf "$dest" && mkdir -p "$dest/apps"
cp "$src/VERSION" "$src/LICENSE" "$dest/"
cp -r "$src/falken" "$dest/falken"
for a in $APPS; do cp -r "$src/apps/$a" "$dest/apps/$a"; cp "$src/apps/$a.json" "$dest/apps/"; done
find "$dest" -name __pycache__ -type d -prune -exec rm -rf {} +
echo "Falken $(head -1 "$dest/VERSION") with: $APPS"
