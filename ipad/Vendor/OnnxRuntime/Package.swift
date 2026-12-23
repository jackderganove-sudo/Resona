// swift-tools-version:5.9
//
// ONNX Runtime for the AI lyrics sync (CTC alignment).
//
// microsoft/onnxruntime-swift-package-manager (and microsoft/onnxruntime) are
// gone from GitHub (404 since round 13), so the runtime now comes from
// Microsoft's signed NuGet package Microsoft.ML.OnnxRuntime (same version as
// Android, 1.31.1). scripts/fetch_onnxruntime.sh downloads it from nuget.org,
// checks the SHA-512 against the pinned value and unpacks the iOS
// xcframework next to this file (not committed).
//
// COrtShim wraps the C API (one CPU session, one float input, one float
// output); OnnxRuntimeBindings is the small Swift layer the app imports.

import PackageDescription

let package = Package(
    name: "OnnxRuntime",
    platforms: [.iOS(.v16)],
    products: [
        .library(name: "OnnxRuntimeBindings", targets: ["OnnxRuntimeBindings"])
    ],
    targets: [
        .binaryTarget(name: "onnxruntime", path: "onnxruntime.xcframework"),
        .target(
            name: "COrtShim",
            dependencies: ["onnxruntime"],
            linkerSettings: [
                .linkedLibrary("c++"),
                .linkedFramework("Foundation"),
                .linkedFramework("CoreML"),
                .linkedFramework("CoreFoundation"),
                .linkedFramework("UIKit")
            ]
        ),
        .target(name: "OnnxRuntimeBindings", dependencies: ["COrtShim"])
    ]
)
