// swift-tools-version:5.9
import PackageDescription

// Apple's CryptoKit on Apple systems, its open twin elsewhere, so the tests can also run on Linux.
let package = Package(
    name: "SimaCore",
    platforms: [.iOS(.v16), .macOS(.v13)],
    products: [.library(name: "SimaCore", targets: ["SimaCore"])],
    dependencies: [.package(url: "https://github.com/apple/swift-crypto.git", from: "3.0.0")],
    targets: [
        .target(name: "SimaCore", dependencies: [
            .product(name: "Crypto", package: "swift-crypto", condition: .when(platforms: [.linux])),
        ]),
        .testTarget(name: "SimaCoreTests", dependencies: ["SimaCore"]),
    ]
)
