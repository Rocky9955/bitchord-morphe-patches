#!/bin/bash
# Downloads the BitChord releases the tests patch to test-apks/ (about 750 MB).
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p test-apks
while read -r hash name; do
    file="test-apks/$name"
    if ! echo "$hash  $file" | sha256sum --check --status 2>/dev/null; then
        version=${name#BitChord-}; version=${version%.apk}; version=${version%%_*}
        echo "Downloading $name"
        curl --fail --location --silent --show-error --output "$file" \
            "https://github.com/TeamBitChord/BitChord/releases/download/$version/$name"
        echo "$hash  $file" | sha256sum --check --quiet
    fi
done <<'APKS'
a50cf7d7497e56c02d1c743f14a40f14a6aadcf096d2a5b5f20c9e9ebf83b291 BitChord-v1.12.apk
2246a82a6e68a8622c770949dee51197b732855a4dc55bcfcef7e0bcc22d8949 BitChord-v1.12_arm64-v8a.apk
858cf7e3d8bd504fd7468d9eab93a84f0800f4c66c270956c660901a61684f75 BitChord-v1.11.1.apk
04b8d95ed2ae46b6b3e55da2871b2dd8f397903a60e2d9772a74bebd5cb3b3a7 BitChord-v1.11.1_arm64-v8a.apk
09f49b544d5730a5151734ae3c033a4a6b7970cca59d754312aba807841c23ad BitChord-v1.11.apk
7ec6b324e19ca4fe4e3ae57ed5ceaf1ef7bd38aa607a04ab95918d3aa68338a4 BitChord-v1.10.1.apk
121448acd971f4e3aaae7bda14e2dc873f0749d5bbf7e31b2ac674fda0d3cd77 BitChord-v1.9.1.apk
931b9ad5641ab7a820554ca7c679bf7b834457df09fb9998d85bc180bfe27b5b BitChord-v1.8.1.apk
APKS
