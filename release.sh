#!/usr/bin/env bash
# Prepares the two files the in-app updater reads: DraftMate.apk and update.json. Usage: ./release.sh <checkout of the draftmate repository>
# Raise versionCode and versionName in AndroidManifest.xml and run ./build.sh first.
set -euo pipefail
cd "$(dirname "$0")"
info=$(aapt dump badging DraftMate.apk | head -1)
code=$(sed -E "s/.*versionCode='([0-9]+)'.*/\1/" <<<"$info"); name=$(sed -E "s/.*versionName='([0-9.]+)'.*/\1/" <<<"$info")
[ DraftMate.apk -ef "$1/DraftMate.apk" ] || cp DraftMate.apk "$1/DraftMate.apk"
printf '{"versionCode":%s,"versionName":"%s","sha256":"%s"}\n' "$code" "$name" "$(sha256sum DraftMate.apk | cut -d' ' -f1)" > "$1/update.json"
cat "$1/update.json"
