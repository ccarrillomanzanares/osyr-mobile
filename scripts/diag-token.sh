#!/bin/sh
# Copies the problem-report receiver's upload token from OSYR's checkout (outside git there too) to local/diag.token,
# which Gradle reads at build time into the app. OSYR=<checkout> chooses the tree (default ~/osyr). Never commit it.
set -eu
here=$(cd "$(dirname "$0")/.." && pwd)
osyr=${OSYR:-$HOME/osyr}
[ -s "$osyr/local/diag.token" ] || { echo "diag-token: no $osyr/local/diag.token" >&2; exit 1; }
mkdir -p "$here/local"
umask 077
tr -d '\r\n ' < "$osyr/local/diag.token" > "$here/local/diag.token"
echo "diag-token: local/diag.token written ($(wc -c < "$here/local/diag.token") characters); rebuild the app"
