#!/bin/bash
# art-verify.sh FILE [LABEL]: verifies the DEX files of an APK with Android's dex2oat, prints its log.
set -euo pipefail
scripts="$(cd "$(dirname "$0")" && pwd)"
export ART="$scripts/../.art/root" LOGD="$scripts/logd.py"
[ -x "$ART/system/bin/dex2oat" ] || { echo "Run scripts/setup-art.sh first"; exit 1; }
work=$(mktemp -d "$ART/data/local/tmp/verify.XXXXXX")
export IN="${work#"$ART"}" SOCKET="$work/socket" LOG="$work/log"
trap 'rm -rf "$work"' EXIT
cp "$1" "$work/a.apk"; mkdir "$SOCKET"
CHROOT=$(command -v chroot); export CHROOT
status=0
# Programs in the image log to logd. A private mount gives each run its own.
unshare -m bash -c '
    mount -t proc proc "$ART/proc"; mount --bind "$SOCKET" "$ART/dev/socket"
    python3 "$LOGD" "$ART/dev/socket/logdw" "$LOG" & logd=$!
    until [ -S "$ART/dev/socket/logdw" ]; do sleep 0.1; done
    env -i ANDROID_ROOT=/system ANDROID_DATA=/data PATH=/system/bin "$CHROOT" "$ART" /system/bin/dex2oat \
        --instruction-set=x86 --boot-image=/system/framework/boot.art --compiler-filter=verify \
        --dex-file="$IN/a.apk" --oat-file="$IN/a.odex" --android-root=/system -j3 \
        --runtime-arg -Xmx640m --runtime-arg -Xnorelocate
    status=$?; sleep 0.2; kill $logd; exit $status
' || status=$?
grep -v ashmem "$LOG" || true
exit $status
