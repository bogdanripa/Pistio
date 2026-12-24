// swift-tools-version: 5.9
// ONNX Runtime, which runs Pistio's own voice (Pistio/Voice/OwnVoice.swift).
//
// Microsoft took its Swift package offline in November 2026, so its Objective-C wrapper lives here: `objectivec/`
// of microsoft/onnxruntime at v1.28.0, unchanged, without the training files. The library is our own small build of
// the same version (tools/voice-engine/README.md).
import PackageDescription

let package = Package(
    name: "onnxruntime",
    platforms: [.iOS(.v16)],
    products: [
        .library(name: "onnxruntime", type: .static, targets: ["OnnxRuntimeBindings"]),
    ],
    targets: [
        .target(
            name: "OnnxRuntimeBindings",
            dependencies: ["onnxruntime"],
            path: "objectivec",
            cxxSettings: [.define("SPM_BUILD")]
        ),
        .binaryTarget(name: "onnxruntime", path: "onnxruntime.xcframework"),
    ],
    cxxLanguageStandard: .cxx17
)
