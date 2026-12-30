// swift-tools-version:5.9
// Only for testing Sources/Core without a Mac: `swift test`. The app itself is built from project.yml.
import PackageDescription

let package = Package(
    name: "TokaCore",
    targets: [
        .target(name: "TokaCore", path: "Sources/Core"),
        .testTarget(name: "TokaCoreTests", dependencies: ["TokaCore"], path: "Tests", exclude: ["serikacord-e2ee.json"])
    ]
)
