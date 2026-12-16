#!/bin/bash
# Build skazhi.apk without Gradle (aapt2 -> javac -> d8 -> zipalign -> apksigner).
# Needs Android cmdline-tools (build-tools 34, platform 34) + a JDK.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_SDK:-${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}}"
BT="$SDK/build-tools/34.0.0"; JAR="$SDK/platforms/android-34/android.jar"
rm -rf build && mkdir -p build/classes build/dex build/test
bash deps.sh
javac --release 11 -Xlint:all -Werror -cp .deps/json.jar -d build/test src/ru/home/skazhi/Commands.java test/CommandsTest.java
java -ea -cp build/test:.deps/json.jar ru.home.skazhi.CommandsTest
"$BT/aapt2" compile --dir res -o build/res.zip >/dev/null
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -o build/base.apk build/res.zip \
    --min-sdk-version 28 --target-sdk-version 34
javac --release 11 -Xlint:all -Xdoclint:all/protected -Werror -cp "$JAR:build/classes.jar:.deps/kotlin.jar" -d build/classes $(find src -name '*.java')
java -cp .deps/r8.jar com.android.tools.r8.D8 --min-api 28 --lib "$JAR" --output build/dex \
    build/classes.jar .deps/kotlin.jar build/classes/ru/home/skazhi/*.class
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes*.dex)
(cd build && zip -q unsigned.apk lib/*/*.so && zip -q -0 unsigned.apk assets/*)
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
# Release builds (CI) pass KEYSTORE/KS_PASS/KS_ALIAS; locally the debug key is used.
KS="${KEYSTORE:-$HOME/.android/debug.keystore}"
if [ -z "${KEYSTORE:-}" ] && [ ! -f "$KS" ]; then
    mkdir -p "$HOME/.android"
    keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
        -alias androiddebugkey -dname "CN=Android Debug" -keyalg RSA -validity 10000
fi
KS_PASS="${KS_PASS:-android}" "$BT/apksigner" sign --ks "$KS" --ks-pass env:KS_PASS \
    --ks-key-alias "${KS_ALIAS:-androiddebugkey}" --out skazhi.apk build/aligned.apk
"$BT/apksigner" verify skazhi.apk
bash test/check-apk.sh skazhi.apk "$BT/aapt"
echo "built $(pwd)/skazhi.apk"
