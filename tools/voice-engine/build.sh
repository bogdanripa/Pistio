#!/bin/bash
# Builds the voice's small engine into the app (README.md): tools/voice-engine/build.sh android|ios
# android: needs ANDROID_HOME, an NDK (ANDROID_NDK_HOME) and Java 17. ios: a Mac with Xcode. 10 to 20 minutes.
set -euo pipefail
cd "$(dirname "$0")/../.."
REPO=$PWD
VERSION=1.28.0
COMMIT=da9b5e364c465de65c49d91e696cd6485270757f
WORK=${WORK:-${TMPDIR:-/tmp}/voice-engine}
mkdir -p "$WORK"

if [ ! -d "$WORK/src" ]; then
  git clone -q --depth 1 -b "v$VERSION" https://github.com/microsoft/onnxruntime "$WORK/src"
fi
[ "$(git -C "$WORK/src" rev-parse HEAD)" = "$COMMIT" ] || { echo "ONNX Runtime $VERSION isn't the commit we know" >&2; exit 1; }
# Microsoft's minimal build uses these three but leaves them out, and the iPhone app then doesn't link.
INTEROP=$WORK/src/onnxruntime/core/session/interop_api.cc
grep -q "Left out of the minimal build" "$INTEROP" || cat >> "$INTEROP" <<'END'

#if defined(ORT_MINIMAL_BUILD)  // Left out of the minimal build
ORT_API(void, OrtInteropAPI::ReleaseExternalResourceImporter, _Frees_ptr_opt_ OrtExternalResourceImporter*) {}
ORT_API(void, OrtInteropAPI::ReleaseExternalMemoryHandle, _Frees_ptr_opt_ OrtExternalMemoryHandle*) {}
ORT_API(void, OrtInteropAPI::ReleaseExternalSemaphoreHandle, _Frees_ptr_opt_ OrtExternalSemaphoreHandle*) {}
#endif
END
[ -d "$WORK/venv" ] || python3 -m venv "$WORK/venv"
"$WORK/venv/bin/pip" -q install "cmake>=3.28,<4" ninja numpy flatbuffers packaging
export PATH="$WORK/venv/bin:$PATH"

build() { # folder, then the platform's own options
  local out=$1; shift
  python "$WORK/src/tools/ci_build/build.py" --build_dir "$out" --config MinSizeRel --update --build --parallel \
    --skip_tests --skip_submodule_sync --cmake_extra_defines onnxruntime_BUILD_UNIT_TESTS=OFF \
    --minimal_build --disable_ml_ops --disable_generation_ops --disable_types sparsetensor float4 float8 optional \
    --include_ops_by_config "$REPO/tools/voice-engine/ops.config" --enable_reduced_operator_type_support \
    --no_kleidiai "$@"
}

case ${1:-} in
  android)
    build "$WORK/android" --android --android_sdk_path "$ANDROID_HOME" --android_ndk_path "$ANDROID_NDK_HOME" \
      --android_abi arm64-v8a --android_api 26 --cmake_generator Ninja --build_java --build_shared_lib --enable_lto
    mkdir -p androidApp/libs
    cp "$(find "$WORK/android" -name '*release*.aar' | head -1)" androidApp/libs/onnxruntime.aar
    unzip -v androidApp/libs/onnxruntime.aar
    ;;
  ios)
    rm -rf "$WORK/xc" && mkdir -p "$WORK/xc"
    libraries=()
    for sdk in iphoneos iphonesimulator; do
      build "$WORK/$sdk" --ios --use_xcode --build_apple_framework --apple_sysroot "$sdk" --osx_arch arm64 --apple_deploy_target 17.0
      made="$WORK/$sdk/MinSizeRel/MinSizeRel-$sdk/static_framework/onnxruntime.framework"
      # A plain library, not a framework: Xcode copies frameworks into the app, and Apple refused Microsoft's for its iOS version.
      mkdir -p "$WORK/xc/$sdk/include/onnxruntime"
      # Its parts, not the one block Microsoft makes of them: from a block the app can't leave out what it doesn't use.
      find "$WORK/$sdk/MinSizeRel" -name '*.a' -path "*/MinSizeRel-$sdk/*" -print0 |
        xargs -0 libtool -static -no_warning_for_no_symbols -o "$WORK/xc/$sdk/libonnxruntime.a"
      strip -S "$WORK/xc/$sdk/libonnxruntime.a"
      cp "$made/Headers/"*.h "$WORK/xc/$sdk/include/onnxruntime/"
      libraries+=(-library "$WORK/xc/$sdk/libonnxruntime.a" -headers "$WORK/xc/$sdk/include")
    done
    rm -rf Packages/onnxruntime/onnxruntime.xcframework
    xcodebuild -create-xcframework "${libraries[@]}" -output Packages/onnxruntime/onnxruntime.xcframework
    du -sh Packages/onnxruntime/onnxruntime.xcframework/*
    ;;
  *) echo "android or ios?" >&2; exit 2 ;;
esac
