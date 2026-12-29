#!/bin/bash
# WiFiGuard standalone APK build (no Gradle, no size limit, all components inside APK)
set -euo pipefail
APP="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK:-$HOME/workspace/android-build/sdk}"
export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/android-build/jdk}"
export PATH="$JAVA_HOME/bin:$SDK/build-tools/34.0.0:$PATH"
AJ="$SDK/platforms/android-34/android.jar"
OUT="$APP/build/WiFiGuard-standalone.apk"
O="$APP/build/work-standalone"; rm -rf "$O"; mkdir -p "$O/gen" "$O/classes" "$O/dex" "$APP/build"
cp "$APP/../frontend/index.html" "$APP/app/src/main/assets/index.html"
aapt2 compile --dir "$APP/app/src/main/res" -o "$O/res.zip"
aapt2 link -o "$O/u.apk" -I "$AJ" --manifest "$APP/app/src/main/AndroidManifest.xml" \
  --java "$O/gen" --min-sdk-version 24 --target-sdk-version 34 \
  --version-code 6 --version-name 1.1.3 --auto-add-overlay -A "$APP/app/src/main/assets" -R "$O/res.zip"
find "$APP/app/src/main/java" "$O/gen" -name '*.java' > "$O/sources.txt"
javac -cp "$AJ" -d "$O/classes" @"$O/sources.txt"
(cd "$O/classes" && jar cf "$O/classes.jar" .)
d8 --lib "$AJ" --min-api 24 --output "$O/dex" "$O/classes.jar"
(cd "$O/dex" && zip -q "$O/u.apk" classes.dex)
KS="$APP/build/debug.keystore"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias debug \
    -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Android Debug,O=Android,C=US' >/dev/null 2>&1
fi
zipalign -f 4 "$O/u.apk" "$O/a.apk"
apksigner sign --ks "$KS" --ks-pass pass:android --ks-key-alias debug --key-pass pass:android --out "$OUT" "$O/a.apk"
apksigner verify --verbose "$OUT" | grep -E 'Verifies|Verified using v2|Verified using v3'
ls -lh "$OUT"; sha256sum "$OUT"
unzip -l "$OUT"
