#!/bin/bash
# Gets the ONNX Runtime library for the iPhone app from Microsoft's NuGet package, once per version.
# Not above 1.28: from 1.29 on the library reports its use to Microsoft unless told not to (microsoft/onnxruntime
# issue 34322), and what a skier does stays on the phone. The same goes for Android (gradle/libs.versions.toml).
# To update: change the version and checksum, and copy objectivec/ from the same version (Package.swift).
set -euo pipefail
cd "$(dirname "$0")"
VERSION=1.28.0
SHA256=769d1d3ea8ab6cd69f737c9dd4d4462aa4ad0ccfa106eaf506efc40d7bead5db

if [ "$(cat onnxruntime.xcframework/version 2>/dev/null)" = "$VERSION" ]; then exit 0; fi

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
curl -fsSL --retry 4 -o "$work/package.zip" \
  "https://api.nuget.org/v3-flatcontainer/microsoft.ml.onnxruntime/$VERSION/microsoft.ml.onnxruntime.$VERSION.nupkg"
echo "$SHA256  $work/package.zip" | shasum -a 256 -c - >/dev/null || { echo "ONNX Runtime $VERSION: wrong checksum" >&2; exit 1; }
unzip -q "$work/package.zip" runtimes/ios/native/onnxruntime.xcframework.zip -d "$work"
unzip -q "$work/runtimes/ios/native/onnxruntime.xcframework.zip" -d "$work"
echo "$VERSION" > "$work/onnxruntime.xcframework/version"
rm -rf onnxruntime.xcframework
mv "$work/onnxruntime.xcframework" .
echo "ONNX Runtime $VERSION is in Packages/onnxruntime"
