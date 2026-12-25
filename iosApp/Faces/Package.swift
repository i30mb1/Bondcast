// swift-tools-version: 5.9
import PackageDescription

// Поиск лиц для эффектов. Отдельным пакетом, чтобы о MediaPipe знал один файл: заменить её — не тронуть приложение.
// Модель общая с Android и в пакет не входит: в приложение её кладёт фаза Resources, а поиску передают путь.
let package = Package(
    name: "BondcastFaces",
    platforms: [.iOS(.v16)],
    products: [.library(name: "BondcastFaces", targets: ["BondcastFaces"])],
    dependencies: [
        // пакетом MediaPipe поставляется с 1.4.0, для сборки нужен Xcode 26
        .package(url: "https://github.com/google-ai-edge/mediapipe", exact: "1.5.0"),
    ],
    targets: [
        .target(name: "BondcastFaces", dependencies: [.product(name: "MediaPipeTasksVision", package: "mediapipe")]),
        .testTarget(name: "BondcastFacesTests", dependencies: ["BondcastFaces"], resources: [.copy("Resources/face.jpg")]),
    ]
)
