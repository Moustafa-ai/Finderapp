#!/usr/bin/env bash
# Builds finder.apk with the Ubuntu/Debian Android tools (no Gradle needed):
#   sudo apt install aapt apksigner zipalign dalvik-exchange android-sdk-platform-23 default-jdk
# Usage: KEYSTORE=path KEYSTORE_PASS=pass ./build.sh 1.0 1
#        (version name, version code; raise BOTH for every update)
set -euo pipefail
cd "$(dirname "$0")"

NAME=${1:?version name, e.g. 1.1}
CODE=${2:?version code, e.g. 2}
: "${KEYSTORE:?path to the signing key}" "${KEYSTORE_PASS:?signing key password}"
export KEYSTORE_PASS
ANDROID_JAR=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
DX=$(command -v dalvik-exchange || command -v dx)

rm -rf build && mkdir -p build/classes
javac --release 8 -encoding UTF-8 -Xlint:-options -cp "$ANDROID_JAR" \
    -d build/classes app/java/com/moustafa/finder/*.java
"$DX" --dex --output=build/classes.dex build/classes
aapt package -f -M app/AndroidManifest.xml -S app/res -I "$ANDROID_JAR" \
    --min-sdk-version 23 --target-sdk-version 34 \
    --version-code "$CODE" --version-name "$NAME" -F build/unsigned.apk
(cd build && aapt add unsigned.apk classes.dex >/dev/null)
zipalign -f 4 build/unsigned.apk build/aligned.apk
apksigner sign --ks "$KEYSTORE" --ks-pass env:KEYSTORE_PASS --out finder.apk build/aligned.apk
apksigner verify finder.apk
echo "Built finder.apk $NAME ($CODE)"
