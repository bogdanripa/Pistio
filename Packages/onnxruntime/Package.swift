// swift-tools-version: 5.9
// ONNX Runtime, which runs Pistio's own voice (Pistio/Voice/OwnVoice.swift).
//
// Microsoft took its Swift package offline in November 2026, so its Objective-C wrapper lives
// here: `objectivec/` of microsoft/onnxruntime at v1.28.0, unchanged, without the training files.
// The library itself is too big for git: fetch.sh gets it from Microsoft's NuGet package, and
// XcodeGen runs that each time it makes the project (preGenCommand in project.yml).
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
            cxxSettings: [.define("SPM_BUILD")],
            linkerSettings: [.linkedLibrary("sqlite3"), .linkedLibrary("z")]
        ),
        .binaryTarget(name: "onnxruntime", path: "onnxruntime.xcframework"),
    ],
    cxxLanguageStandard: .cxx17
)
