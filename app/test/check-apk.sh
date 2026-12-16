#!/bin/bash
# Check the actual signed APK, including the native libraries selected for each ABI.
set -eu
apk=$1
permissions=$("$2" dump permissions "$apk")
grep -q android.permission.RECORD_AUDIO <<<"$permissions"
if grep -q android.permission.INTERNET <<<"$permissions"; then
    echo "Offline APK must not request network access" >&2
    exit 1
fi
unzip -tq "$apk" assets/{commands.json,encoder.int8.onnx,decoder.onnx,joiner.int8.onnx,tokens.txt} \
    lib/{arm64-v8a,armeabi-v7a,x86,x86_64}/{libsherpa-onnx-jni,libonnxruntime}.so
