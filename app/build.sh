#!/bin/sh
# Builds LFMouse without Gradle.
#   ./build.sh            debug build
#   ./build.sh install    debug build, installed on the connected phone
#   ./build.sh release    release build, signed with your own key (LFMOUSE_KEYSTORE, LFMOUSE_KEYPASS_FILE)
# Needs a JDK 17+ and the Android SDK with platforms;android-35 and build-tools;35.0.0.
set -e
cd "$(dirname "$0")"
[ -z "$JAVA_HOME" ] && [ -d /opt/homebrew/opt/openjdk@21 ] && JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
[ -n "$JAVA_HOME" ] && { export JAVA_HOME; PATH="$JAVA_HOME/bin:$PATH"; }
SDK="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
BT="$SDK/build-tools/35.0.0"; JAR="$SDK/platforms/android-35/android.jar"
[ -f "$JAR" ] || { echo "Android SDK not found, set ANDROID_HOME" >&2; exit 1; }
MODE="${1:-debug}"; DEBUG=--debug-mode; [ "$MODE" = release ] && DEBUG=
rm -rf build; mkdir -p build/classes build/dex
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link $DEBUG -o build/raw.apk -I "$JAR" --manifest AndroidManifest.xml --java build/gen build/res.zip
javac -nowarn -encoding UTF-8 --release 17 -cp "$JAR" -d build/classes $(find src build/gen -name '*.java')
"$BT/d8" --release --min-api 31 --lib "$JAR" --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q ../raw.apk classes.dex)
"$BT/zipalign" -f 4 build/raw.apk build/aligned.apk
if [ -n "$LFMOUSE_KEYSTORE" ]; then
  KEY="$LFMOUSE_KEYSTORE"; PASS="file:${LFMOUSE_KEYPASS_FILE:?set LFMOUSE_KEYPASS_FILE}"
elif [ "$MODE" = release ]; then
  echo "Release builds need LFMOUSE_KEYSTORE and LFMOUSE_KEYPASS_FILE" >&2; exit 1
else
  KEY="$HOME/.android/debug.keystore"; PASS=pass:android
  [ -f "$KEY" ] || { mkdir -p "$HOME/.android"; keytool -genkeypair -keystore "$KEY" -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug"; }
fi
"$BT/apksigner" sign --ks "$KEY" --ks-pass "$PASS" --out build/LFMouse.apk build/aligned.apk
echo "built $(pwd)/build/LFMouse.apk ($MODE)"
if [ "$MODE" = install ]; then adb install -r build/LFMouse.apk; fi
