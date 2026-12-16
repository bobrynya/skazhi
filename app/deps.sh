#!/bin/bash
# Called by build.sh in app/. Verify cached files too, before executing or extracting them.
set -euo pipefail
mkdir -p .deps
fetch() {
    local file=".deps/$1" hash=$2 url=$3
    if [ ! -f "$file" ]; then
        curl --fail --location --retry 3 --silent --show-error -o "$file.part" "$url"
        echo "$hash  $file.part" | shasum -a 256 -c -
        mv "$file.part" "$file"
    else
        echo "$hash  $file" | shasum -a 256 -c -
    fi
}

github=https://github.com/k2-fsa/sherpa-onnx/releases/download
maven=https://repo.maven.apache.org/maven2
ort=https://raw.githubusercontent.com/microsoft/onnxruntime/v1.28.2
model=sherpa-onnx-small-zipformer-ru-2024-09-18

fetch sherpa.aar 633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96 \
    "$github/v1.13.8/sherpa-onnx-1.13.8.aar"
fetch kotlin.jar 6558a3d233da56a20934b32159f9db5f86ed5816ef098f78a2c223dc6abb79dd \
    "$maven/org/jetbrains/kotlin/kotlin-stdlib/2.2.21/kotlin-stdlib-2.2.21.jar"
fetch model.tar.bz2 f766cea7df7e7204a5eac9edfba2d05e7546523a88e803f4a110b1865358d51a \
    "$github/asr-models/$model.tar.bz2"
# Build tools 34's d8 fails on nested classes. Neither R8 nor the host test jar ships in the APK.
fetch r8.jar fbe6f7d59d46d6296919f6cc4793536439921d357c9a6bbf45ea4acc3c8736a7 \
    https://dl.google.com/dl/android/maven2/com/android/tools/r8/8.11.18/r8-8.11.18.jar
fetch json.jar dfb7bae2f404cfe0b72b4d23944698cb716b7665171812a0a4d0f5926c0fac79 \
    "$maven/com/vaadin/external/google/android-json/0.0.20131108.vaadin1/android-json-0.0.20131108.vaadin1.jar"
fetch Apache-2.0.txt cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30 \
    https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v1.13.8/LICENSE
fetch ORT-LICENSE.txt 2f07c72751aed99790b8a4869cf2311df85a860b22ded05fa22803587a48922c "$ort/LICENSE"
fetch ORT-NOTICES.txt 0e07b95f3a8d6230037707c5c4a2b554d12c4cb67369669ac255635528ffcee2 "$ort/ThirdPartyNotices.txt"

mkdir -p build/assets
tar -xjf .deps/model.tar.bz2 -C build/assets --strip-components=1 \
    "$model"/{encoder.int8.onnx,decoder.onnx,joiner.int8.onnx,tokens.txt}
unzip -q .deps/sherpa.aar classes.jar 'jni/*/libonnxruntime.so' 'jni/*/libsherpa-onnx-jni.so' -d build
mv build/jni build/lib
cp .deps/{Apache-2.0,ORT-LICENSE,ORT-NOTICES}.txt NOTICE.txt commands.json build/assets/
