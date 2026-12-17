// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "PistioCore",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [
        .library(name: "PistioCore", targets: ["PistioCore"]),
    ],
    targets: [
        .target(name: "PistioCore"),
        .testTarget(
            name: "PistioCoreTests",
            dependencies: ["PistioCore"],
            resources: [.copy("Fixtures")]
        ),
    ]
)
