#!/usr/bin/env bash
# Builds the signed APK -> ./PulsePlayer.apk. 8 GB Mac: never while an emulator or another build runs.
set -euo pipefail
cd "$(dirname "$0")"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
[ -f pulseplayer-signing.p12 ] || { echo "Signing key missing: restore it from the backup folder, never make a new one."; exit 1; }
# Looks at program names, not command lines: pgrep -f would also match a script that mentions the emulator
if ps -axo comm= | grep -q qemu-system; then echo "An emulator is running. Close it first."; exit 1; fi
APK=build/outputs/apk/release; rm -rf "$APK"
# --no-daemon frees the memory afterwards; never use --stop, it also kills other projects' running builds
OUT=PulsePlayer.apk; EXTRA=()
if [ "${1:-}" = car ]; then OUT=PulsePlayerCar.apk; EXTRA=(-PcarTest); fi
./gradlew assembleRelease --no-daemon --console=plain -q ${EXTRA[@]+"${EXTRA[@]}"}
cp "$APK"/*-release.apk "$OUT"
BT="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
"$BT/apksigner" verify "$OUT"
echo "Built $OUT ($(du -h "$OUT" | cut -f1))"
