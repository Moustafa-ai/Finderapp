#!/usr/bin/env bash
# Builds finder.apk with the Ubuntu/Debian Android tools (no Gradle needed):
#   sudo apt install aapt apksigner zipalign dalvik-exchange android-sdk-platform-23 default-jdk
# Usage: KEYSTORE=path KEYSTORE_PASS=pass ./build.sh
#        The version comes from the VERSION file (x.y.z); raise it for every update.
set -euo pipefail
cd "$(dirname "$0")"

NAME=$(tr -d '[:space:]' < VERSION)
[[ $NAME =~ ^[0-9]+\.[0-9]{1,2}\.[0-9]{1,2}$ ]] || { echo "VERSION must look like 1.0.1" >&2; exit 1; }
IFS=. read -r major minor patch <<< "$NAME"
CODE=$((10#$major * 10000 + 10#$minor * 100 + 10#$patch))
: "${KEYSTORE:?path to the signing key}" "${KEYSTORE_PASS:?signing key password}"
export KEYSTORE_PASS
ANDROID_JAR=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
DX=$(command -v dalvik-exchange || command -v dx)

rm -rf build && mkdir -p build/classes build/gen
# R.java (resource ids) first, then compile the code against it
aapt package -f -m -M app/AndroidManifest.xml -S app/res -I "$ANDROID_JAR" -J build/gen
javac --release 8 -encoding UTF-8 -Xlint:-options -cp "$ANDROID_JAR" \
    -d build/classes app/java/com/moustafa/finder/*.java build/gen/com/moustafa/finder/R.java
"$DX" --dex --output=build/classes.dex build/classes
aapt package -f -M app/AndroidManifest.xml -S app/res -I "$ANDROID_JAR" \
    --min-sdk-version 23 --target-sdk-version 34 \
    --version-code "$CODE" --version-name "$NAME" -F build/unsigned.apk
(cd build && aapt add unsigned.apk classes.dex >/dev/null)
zipalign -f 4 build/unsigned.apk build/aligned.apk
apksigner sign --ks "$KEYSTORE" --ks-pass env:KEYSTORE_PASS --out finder.apk build/aligned.apk
apksigner verify finder.apk
echo "Built finder.apk $NAME ($CODE)"
