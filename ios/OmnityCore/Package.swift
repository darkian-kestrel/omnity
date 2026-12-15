// swift-tools-version:5.9
import PackageDescription

// The iOS app's logic that doesn't touch the screen or the speaker: the
// YouTube Music client, its page parsers, lyrics and the library on disk.
// Foundation only, so it builds and tests on Linux as well as on a Mac.
let package = Package(
    name: "OmnityCore",
    platforms: [.iOS(.v16), .macOS(.v13)],
    products: [
        .library(name: "OmnityCore", targets: ["OmnityCore"]),
    ],
    targets: [
        .target(name: "OmnityCore"),
        .testTarget(
            name: "OmnityCoreTests",
            dependencies: ["OmnityCore"],
            resources: [.copy("Fixtures")]
        ),
    ]
)
