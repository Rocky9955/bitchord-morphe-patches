#!/bin/bash
# Extracts the Android 9 runtime from Google's emulator image to .art/ (600 MB download, 1.5 GB on
# disk), so that scripts/art-verify.sh can run Android's verifier. Needs root and debugfs (e2fsprogs).
set -euo pipefail
cd "$(dirname "$0")/.."
root="$PWD/.art/root"
mkdir -p "$root/system"
cd .art
curl --fail --location --output image.zip https://dl.google.com/android/repository/sys-img/android/x86_64-28_r04.zip
unzip -q -o image.zip x86_64/system.img
dd if=x86_64/system.img of=system.ext4 bs=1M skip=1 conv=sparse status=none
(cd "$root/system" && for d in bin lib lib64 framework etc usr; do debugfs -R "rdump /system/$d ." ../../system.ext4 2>/dev/null; done)
rm -rf image.zip x86_64 system.ext4
mkdir -p "$root"/{proc,dev/socket,data/local/tmp,data/dalvik-cache/x86,data/dalvik-cache/x86_64}
chmod -R a+rx "$root/system/bin"
for node in "null 3" "zero 5" "random 8" "urandom 9"; do set -- $node; [ -e "$root/dev/$1" ] || mknod -m 666 "$root/dev/$1" c 1 "$2"; done
echo "Done. Run the tests with -PartVerifier=$(cd .. && pwd)/scripts/art-verify.sh"
