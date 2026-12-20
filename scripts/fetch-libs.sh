#!/usr/bin/env bash
# Downloads jlibtorrent jars (Java wrapper + Android native libs) into app/libs
set -euo pipefail
V=1.2.19.0
BASE="https://github.com/frostwire/frostwire-jlibtorrent/releases/download/release%2F${V}"
DIR="$(cd "$(dirname "$0")/.." && pwd)/app/libs"
mkdir -p "$DIR"
for n in jlibtorrent jlibtorrent-android-arm jlibtorrent-android-arm64 jlibtorrent-android-x86 jlibtorrent-android-x86_64; do
  curl -fsSL --retry 3 -o "$DIR/$n-$V.jar" "$BASE/$n-$V.jar"
done
ls -la "$DIR"
