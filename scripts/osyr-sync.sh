#!/bin/sh
# Copies the part of OSYR's Python library the phone runs (the agent's core, the device sync and what they
# import) into app/src/main/osyr-lib, with the commit it came from. OSYR=<checkout> chooses the tree (default
# ~/osyr; the sync package is on OSYR's branch `sync` until it is merged: OSYR=~/osyr-sync).
set -eu
here=$(cd "$(dirname "$0")/.." && pwd)
osyr=${OSYR:-$HOME/osyr}
src="$osyr/board/osyr/rootfs-overlay/usr/lib/osyr/osyr"
dest="$here/app/src/main/osyr-lib/osyr"
MODULES="__init__.py ai.py appsdiag.py claude.py falkencli.py memory.py result.py shell.py shellguard.py zones.py"
PACKAGES="agent sync"
[ -d "$src" ] || { echo "no OSYR library in $osyr (set OSYR=<checkout>)" >&2; exit 1; }
for p in $PACKAGES; do [ -d "$src/$p" ] || { echo "$osyr has no osyr/$p (the sync package: OSYR=~/osyr-sync)" >&2; exit 1; }; done
rm -rf "$here/app/src/main/osyr-lib" && mkdir -p "$dest"
for m in $MODULES; do cp "$src/$m" "$dest/"; done
for p in $PACKAGES; do mkdir -p "$dest/$p" && cp "$src/$p"/*.py "$dest/$p/"; done
cp "$osyr/LICENSE" "$here/app/src/main/osyr-lib/LICENSE"
dirty=""
[ -z "$(git -C "$osyr" status --porcelain -- "$src")" ] || dirty=" + uncommitted changes"
printf 'osyr %s (%s%s)\nhttps://github.com/ccarrillomanzanares/osyr\n' \
    "$(git -C "$osyr" rev-parse HEAD)" "$(git -C "$osyr" log -1 --format=%cs)" "$dirty" > "$here/app/src/main/osyr-lib/VERSION"
# Everything the core and the sync import must be here: import them with nothing else on the path.
HOME=$(mktemp -d) python3 -I -c "import sys; sys.path[:0] = ['$here/app/src/main/osyr-lib']; from osyr import agent; \
from osyr.sync import cli, client, crypto, engine, keys, sources, state; \
bad = [m for m in sys.modules if m.startswith('osyr') and not (sys.modules[m].__file__ or '').startswith('$dest')]; \
sys.exit('outside the copy: %s' % bad if bad else 0)"
echo "osyr $(head -1 "$here/app/src/main/osyr-lib/VERSION" | cut -d' ' -f2 | cut -c1-12)$dirty -> app/src/main/osyr-lib"
