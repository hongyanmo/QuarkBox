// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "QuarkBox",
    defaultLocalization: "zh-Hans",
    platforms: [
        .macOS(.v13)
    ],
    products: [
        .executable(name: "QuarkBox", targets: ["QuarkBox"])
    ],
    targets: [
        .target(
            name: "CLibMpvBridge",
            path: "Sources/CLibMpvBridge",
            publicHeadersPath: "include",
            cSettings: [
                .define("GL_SILENCE_DEPRECATION", to: "1")
            ],
            linkerSettings: [
                .linkedFramework("OpenGL"),
                .linkedFramework("CoreFoundation")
            ]
        ),
        .executableTarget(
            name: "QuarkBox",
            dependencies: ["CLibMpvBridge"],
            path: "Sources/QuarkBox",
            swiftSettings: [
                .define("GL_SILENCE_DEPRECATION")
            ],
            linkerSettings: [
                .linkedFramework("AppKit"),
                .linkedFramework("SwiftUI"),
                .linkedFramework("QuartzCore"),
                .linkedFramework("OpenGL"),
                .linkedFramework("CoreImage"),
                .linkedFramework("UniformTypeIdentifiers")
            ]
        )
    ]
)
