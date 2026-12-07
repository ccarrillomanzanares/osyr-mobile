#!/bin/sh
# Copies the part of OSYR's Python library the phone runs (the agent's core and what it imports) into
# app/src/main/osyr-lib, with the commit it came from. OSYR=<checkout> chooses the tree (default ~/osyr).
set -eu
here=$(cd "$(dirname "$0")/.." && pwd)
osyr=${OSYR:-$HOME/osyr}
src="$osyr/board/osyr/rootfs-overlay/usr/lib/osyr/osyr"
dest="$here/app/src/main/osyr-lib/osyr"
MODULES="__init__.py ai.py appsdiag.py claude.py falkencli.py memory.py result.py shell.py shellguard.py zones.py"
rm -rf "$here/app/src/main/osyr-lib" && mkdir -p "$dest/agent"
for m in $MODULES; do cp "$src/$m" "$dest/"; done
cp "$src"/agent/*.py "$dest/agent/"
cp "$osyr/LICENSE" "$here/app/src/main/osyr-lib/LICENSE"
printf 'osyr %s (%s)\nhttps://github.com/ccarrillomanzanares/osyr\n' \
    "$(git -C "$osyr" rev-parse HEAD)" "$(git -C "$osyr" log -1 --format=%cs)" > "$here/app/src/main/osyr-lib/VERSION"
# Everything the core imports must be here: import it with nothing else on the path.
HOME=$(mktemp -d) python3 -I -c "import sys; sys.path[:0] = ['$here/app/src/main/osyr-lib']; from osyr import agent; \
bad = [m for m in sys.modules if m.startswith('osyr') and not (sys.modules[m].__file__ or '').startswith('$dest')]; \
sys.exit('outside the copy: %s' % bad if bad else 0)"
echo "osyr $(head -1 "$here/app/src/main/osyr-lib/VERSION" | cut -d' ' -f2 | cut -c1-12) -> app/src/main/osyr-lib"
