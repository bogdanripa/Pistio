// swift-tools-version: 5.9
// ONNX Runtime, which runs Pistio's own voice (Pistio/Voice/OwnVoice.swift).
//
// Microsoft took its Swift package repository offline in November 2026, so its Objective-C
// wrapper lives here: `objectivec/` of microsoft/onnxruntime at v1.24.2, unchanged, without the
// training files. The library itself still comes from Microsoft and is held to this checksum.
// To update: take both from the same version.
import PackageDescription

let package = Package(
    name: "onnxruntime",
    platforms: [.iOS(.v15)],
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
        .binaryTarget(
            name: "onnxruntime",
            url: "https://download.onnxruntime.ai/pod-archive-onnxruntime-c-1.24.2.zip",
            checksum: "f7100a992d2a8135168c8afd831e6a58b465349101982aa58b3e11d36e600b54"
        ),
    ],
    cxxLanguageStandard: .cxx17
)
