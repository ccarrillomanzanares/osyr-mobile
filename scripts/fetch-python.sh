#!/bin/sh
# Downloads the official CPython build for Android (python.org) into third_party/python, checked by sha256.
# Also tzdata from PyPI into third_party/vendor. Kept out of git: about 30 MB packed, 86 MB unpacked.
set -eu
VERSION=3.14.10
SHA256=423c80b957330cf0ebb92b9b20f2294c292144a441bdb0ceb8c69d14928e569b
here=$(cd "$(dirname "$0")/.." && pwd)
dest="$here/third_party/python"
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT

# tzdata (Apache-2.0): Android's own time zone data is one file in a format Python's zoneinfo cannot read.
TZDATA=2026.6
TZDATA_SHA256=0a10eec6e13ef16b627fabed9a5f2ba61a62b1c67f327305f4e7e412a70b4aec
if [ ! -d "$here/third_party/vendor/tzdata" ]; then
    curl -fsSL -o "$tmp/tzdata.whl" "https://files.pythonhosted.org/packages/0a/66/9a06c2227fedfd4919f0eaaa8b94377d9730882a7e4f95823c9a331ab5e1/tzdata-$TZDATA-py2.py3-none-any.whl"
    echo "$TZDATA_SHA256  $tmp/tzdata.whl" | sha256sum -c -
    mkdir -p "$here/third_party/vendor" && unzip -q "$tmp/tzdata.whl" -d "$here/third_party/vendor"
    echo "tzdata $TZDATA in $here/third_party/vendor"
fi

[ -f "$dest/prefix/lib/libpython3.14.so" ] && { echo "Python $VERSION already in $dest"; exit 0; }
curl -fsSL -o "$tmp/py.tar.gz" "https://www.python.org/ftp/python/$VERSION/python-$VERSION-aarch64-linux-android.tar.gz"
echo "$SHA256  $tmp/py.tar.gz" | sha256sum -c -
mkdir -p "$dest" && tar xzf "$tmp/py.tar.gz" -C "$dest"
echo "Python $VERSION in $dest"
