// swift-tools-version: 5.9
import PackageDescription

// Поиск лиц для эффектов. Отдельным пакетом, а не в приложении: пока это проба, и MediaPipe (вес, метрики Google)
// в выпуски не попадает. Модель общая с Android: перед сборкой скопировать feature/faces/src/androidMain/assets/faces.task в Sources/BondcastFaces/Resources.
let package = Package(
    name: "BondcastFaces",
    platforms: [.iOS(.v16)],
    products: [.library(name: "BondcastFaces", targets: ["BondcastFaces"])],
    dependencies: [
        // пакетом MediaPipe поставляется с 1.4.0, для сборки нужен Xcode 26
        .package(url: "https://github.com/google-ai-edge/mediapipe", exact: "1.4.0"),
    ],
    targets: [
        .target(
            name: "BondcastFaces",
            dependencies: [.product(name: "MediaPipeTasksVision", package: "mediapipe")],
            resources: [.copy("Resources/faces.task")]
        ),
        .testTarget(name: "BondcastFacesTests", dependencies: ["BondcastFaces"], resources: [.copy("Resources/face.jpg")]),
    ]
)
