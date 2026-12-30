// swift-tools-version: 5.9
// The swift-tools-version declares the minimum version of Swift required to build this package.

import PackageDescription

let package = Package(
    name: "MixReadApp",
    defaultLocalization: "zh-Hans",
    platforms: [
        .iOS(.v16),
        .macOS(.v13),
    ],
    products: [
        .library(
            name: "MixReadCore",
            targets: ["MixReadCore"]
        ),
    ],
    targets: [
        .target(
            name: "MixReadCore",
            path: "Sources/MixReadCore"
        ),
        .testTarget(
            name: "MixReadCoreTests",
            dependencies: ["MixReadCore"],
            path: "Tests/MixReadCoreTests"
        ),
    ]
)
