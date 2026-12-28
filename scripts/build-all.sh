#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT_DIR"

export PATH="/Users/atul/.blood/bin:$PATH"
ANDROID_SDK="${ANDROID_SDK:-/Users/atul/Library/Android/sdk}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_SDK/ndk/27.2.12479018}"
NDK_BIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin"
BT="$ANDROID_SDK/build-tools/35.0.0"
PLATFORM="$ANDROID_SDK/platforms/android-35/android.jar"

echo "=== [1/4] Blood workspace lock, check, lint & test ==="
blood pkg lock
blood check
blood lint
blood test

echo "=== [2/4] Building macOS native Metal binary (macos-arm64) ==="
mkdir -p build/macos
blood build subway_macos.main -o build/macos/subway_macos
file build/macos/subway_macos

echo "=== [3/4] Building Browser WebAssembly module (wasm32-unknown) ==="
mkdir -p build/web
BLOOD_WASM_LD="$ROOT_DIR/scripts/wasm-ld" \
BLOOD_CC="$NDK_BIN/clang" \
blood build subway_wasm \
  --target wasm32-unknown \
  --emit cdylib \
  --emit-header build/web/subway_wasm.h \
  -o build/web/subway_wasm.wasm

if [ -f web/index.html ]; then
  cp web/index.html build/web/index.html
fi
if [ -f web/app.js ]; then
  cp web/app.js build/web/app.js
fi
ls -lh build/web/subway_wasm.wasm build/web/subway_wasm.h

echo "=== [4/4] Building Android ARM64 native libs & signed APK ==="
mkdir -p build/android/native build/android/classes build/android/apk_stage/lib/arm64-v8a

ANDROID_NDK_HOME="$ANDROID_NDK_HOME" \
blood build subway_android \
  --target android-arm64 \
  --emit cdylib \
  --emit-header build/android/native/subway_android.h \
  -o build/android/native/libsubway_android.so

"$NDK_BIN/aarch64-linux-android26-clang" -shared -fPIC -O2 \
  -I build/android/native \
  android/jni/jni_bridge.c \
  -L build/android/native -lsubway_android \
  -Wl,-soname,libsubway_jni.so \
  -o build/android/apk_stage/lib/arm64-v8a/libsubway_jni.so

cp build/android/native/libsubway_android.so \
   build/android/apk_stage/lib/arm64-v8a/libsubway_android.so

"$BT/aapt2" link \
  -I "$PLATFORM" \
  --manifest android/AndroidManifest.xml \
  -o build/android/base.apk

rm -rf build/android/classes && mkdir -p build/android/classes
JAVA_SRCS=()
while IFS= read -r src; do
  JAVA_SRCS+=("$src")
done < <(find android/src -name '*.java' | sort)

javac --release 11 \
  -classpath "$PLATFORM" \
  -d build/android/classes \
  "${JAVA_SRCS[@]}"

CLASS_FILES=()
while IFS= read -r cls; do
  CLASS_FILES+=("$cls")
done < <(find build/android/classes -name '*.class' | sort)

"$BT/d8" --min-api 26 --lib "$PLATFORM" \
  --output build/android/apk_stage \
  "${CLASS_FILES[@]}"

rm -f build/android/unaligned.apk build/android/aligned.apk
cp build/android/base.apk build/android/unaligned.apk
(
  cd build/android/apk_stage
  zip -q -0 -r "$ROOT_DIR/build/android/unaligned.apk" lib
  zip -q -r "$ROOT_DIR/build/android/unaligned.apk" classes.dex
)

"$BT/zipalign" -f -p 4 build/android/unaligned.apk build/android/aligned.apk

if [ ! -f build/android/debug.keystore ]; then
  keytool -genkeypair -noprompt \
    -keystore build/android/debug.keystore \
    -storepass android -keypass android \
    -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US"
fi

"$BT/apksigner" sign \
  --ks build/android/debug.keystore \
  --ks-pass pass:android \
  --key-pass pass:android \
  --ks-key-alias androiddebugkey \
  --out build/android/subway-debug.apk \
  build/android/aligned.apk

"$BT/apksigner" verify --verbose build/android/subway-debug.apk

echo "=== ALL 3 TARGETS BUILT & VERIFIED ==="
ls -lh build/macos/subway_macos build/web/subway_wasm.wasm build/android/subway-debug.apk
