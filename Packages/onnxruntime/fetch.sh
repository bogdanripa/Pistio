#!/bin/bash
# Gets the ONNX Runtime library for the iPhone app from Microsoft's NuGet package, once per version.
# To update: change the version and checksum, and copy objectivec/ from the same version (Package.swift).
set -euo pipefail
cd "$(dirname "$0")"
VERSION=1.32.0
SHA256=a9150bc2992cbbb6722070da9910e1ffa989a8bfc67bdd5bb8e745ca755641db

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
