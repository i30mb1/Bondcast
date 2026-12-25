import CoreGraphics
import CoreVideo
import ImageIO
import VideoToolbox
import XCTest
@testable import BondcastFaces

/// Модель с заменённым поиском лица работает и на iPhone, а точки стоят на лице.
final class FaceFinderTests: XCTestCase {

    /// Кадр «Sintel», © Blender Foundation, CC BY 3.0. 1280×720, лицо во весь кадр.
    private func frame(format: OSType, width: Int = 1280, height: Int = 720, faces: Int = 1) throws -> CVPixelBuffer {
        let url = try XCTUnwrap(Bundle.module.url(forResource: "face", withExtension: "jpg"))
        let source = try XCTUnwrap(CGImageSourceCreateWithURL(url as CFURL, nil))
        let image = try XCTUnwrap(CGImageSourceCreateImageAtIndex(source, 0, nil))
        var made: CVPixelBuffer?
        let attributes = [kCVPixelBufferIOSurfacePropertiesKey: [:] as CFDictionary] as CFDictionary
        CVPixelBufferCreate(nil, width, height, kCVPixelFormatType_32BGRA, attributes, &made)
        let buffer = try XCTUnwrap(made)
        CVPixelBufferLockBaseAddress(buffer, [])
        let context = try XCTUnwrap(CGContext(
            data: CVPixelBufferGetBaseAddress(buffer), width: width, height: height, bitsPerComponent: 8,
            bytesPerRow: CVPixelBufferGetBytesPerRow(buffer), space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
        ))
        if faces == 1 {
            context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
        } else {
            // лицо — середина картинки, ставим её в ряд
            let face = try XCTUnwrap(image.cropping(to: CGRect(x: 340, y: 0, width: 720, height: 720)))
            let step = CGFloat(width) / CGFloat(faces)
            for i in 0..<faces {
                context.draw(face, in: CGRect(x: step * CGFloat(i), y: (CGFloat(height) - step) / 2, width: step, height: step))
            }
        }
        CVPixelBufferUnlockBaseAddress(buffer, [])
        guard format != kCVPixelFormatType_32BGRA else { return buffer }

        var converted: CVPixelBuffer?
        CVPixelBufferCreate(nil, width, height, format, attributes, &converted)
        let result = try XCTUnwrap(converted)
        var session: VTPixelTransferSession?
        VTPixelTransferSessionCreate(allocator: nil, pixelTransferSessionOut: &session)
        XCTAssertEqual(VTPixelTransferSessionTransferImage(try XCTUnwrap(session), from: buffer, to: result), noErr)
        return result
    }

    /// Общая с Android, прямо из её модуля: симулятору виден диск Мака, и копия не нужна.
    private static let model = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent().appendingPathComponent("../../../../feature/faces/src/androidMain/assets/faces.task")
        .standardizedFileURL.path

    private typealias Point = (x: Float, y: Float, z: Float)

    private func find(_ finder: FaceFinder, room: Int = 4) throws -> [[Point]]? {
        let size = FaceFinder.numbersPerFace
        var points = [Float](repeating: .nan, count: size * room)
        guard let count = try points.withUnsafeMutableBufferPointer({ try finder.find(into: $0) }) else { return nil }
        return (0..<count).map { face in
            stride(from: face * size, to: (face + 1) * size, by: 3).map { (points[$0], points[$0 + 1], points[$0 + 2]) }
        }
    }

    /// Кадр камеры — NV12 1080p, а модель смотрит на уменьшенную копию: точки обязаны вернуться в пиксели кадра.
    func testFindsWholeMeshInCameraFrame() throws {
        let finder = FaceFinder(model: Self.model)
        let camera = try frame(format: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange, width: 1920, height: 1080)
        var faces: [[Point]] = []
        for i in 0..<10 {
            XCTAssertTrue(try finder.snap(camera, timeMs: i * 33))
            faces = try XCTUnwrap(find(finder))
        }
        XCTAssertEqual(faces.count, 1)
        let face = try XCTUnwrap(faces.first)
        XCTAssertEqual(face.count, 478)

        func near(_ point: Int, _ x: Float, _ y: Float, _ name: String) {
            XCTAssertEqual(face[point].x / 1.5, x, accuracy: 40, "\(name) x")
            XCTAssertEqual(face[point].y / 1.5, y, accuracy: 40, "\(name) y")
        }
        near(468, 565, 250, "левый глаз")
        near(473, 840, 250, "правый глаз")
        near(13, 692, 480, "верхняя губа")
        near(14, 692, 490, "нижняя губа")
        XCTAssertLessThan(face[13].y, face[14].y, "верхняя губа выше нижней")

        // глубина растёт от камеры
        XCTAssertLessThan(face[4].z, face[234].z - 50, "нос ближе левого уха")
        XCTAssertLessThan(face[4].z, face[454].z - 50, "нос ближе правого уха")
    }

    /// Эффект рисуют в тот же кадр сразу после снимка: в копию он попасть не должен.
    func testSeesFrameAsItWasWhenSnapped() throws {
        let finder = FaceFinder(model: Self.model)
        let camera = try frame(format: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange)
        XCTAssertTrue(try finder.snap(camera, timeMs: 0))
        CVPixelBufferLockBaseAddress(camera, [])
        for (plane, rows, gray) in [(0, 720, Int32(16)), (1, 360, 128)] {
            memset(CVPixelBufferGetBaseAddressOfPlane(camera, plane), gray, CVPixelBufferGetBytesPerRowOfPlane(camera, plane) * rows)
        }
        CVPixelBufferUnlockBaseAddress(camera, [])
        XCTAssertEqual(try find(finder)?.count, 1)

        XCTAssertTrue(try finder.snap(camera, timeMs: 33))
        XCTAssertEqual(try find(finder)?.count, 0, "а в закрашенном лица уже нет")
    }

    func testNothingToFindWithoutSnap() throws {
        let finder = FaceFinder(model: Self.model)
        XCTAssertNil(try find(finder))
        XCTAssertTrue(try finder.snap(frame(format: kCVPixelFormatType_32BGRA), timeMs: 0))
        XCTAssertNotNil(try find(finder))
        XCTAssertNil(try find(finder), "один снимок — один разбор")
    }

    /// Пока модель разбирает копию, поверх неё не пишем, а кадры камеры не ждут.
    func testSkipsFramesWhileBusy() throws {
        let finder = FaceFinder(model: Self.model)
        let camera = try frame(format: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange)
        XCTAssertTrue(try finder.snap(camera, timeMs: 0))
        XCTAssertTrue(try finder.snap(camera, timeMs: 33), "неразобранную копию заменяет свежая")

        let done = expectation(description: "разбор")
        DispatchQueue(label: "faces").async {
            var faces: [[Point]]?
            // пока снимок обновляют, разбирать нечего
            while faces == nil { faces = try? self.find(finder) }
            XCTAssertEqual(faces?.count, 1)
            done.fulfill()
        }
        var isSkipped = false
        let from = Date()
        while !isSkipped, Date().timeIntervalSince(from) < 5 {
            usleep(2_000)
            isSkipped = try !finder.snap(camera, timeMs: 66)
        }
        XCTAssertTrue(isSkipped)
        wait(for: [done], timeout: 30)
        XCTAssertTrue(try finder.snap(camera, timeMs: 99), "после разбора снимаем снова")
    }

    func testFindsSeveralFacesAndKeepsWithinRoom() throws {
        let finder = FaceFinder(model: Self.model)
        let camera = try frame(format: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange, faces: 3)
        var xs: [Float] = []
        for i in 0..<5 {
            XCTAssertTrue(try finder.snap(camera, timeMs: i * 33))
            xs = try XCTUnwrap(find(finder)).map { $0[4].x }.sorted()
        }
        XCTAssertEqual(xs.count, 3)
        for (i, x) in xs.enumerated() { XCTAssertEqual(x, 1280 / 3 * (Float(i) + 0.5), accuracy: 60) }

        XCTAssertTrue(try finder.snap(camera, timeMs: 200))
        XCTAssertEqual(try find(finder, room: 2)?.count, 2)
    }

    func testReportsMissingModel() throws {
        let finder = FaceFinder(model: "/нет/faces.task")
        XCTAssertTrue(try finder.snap(frame(format: kCVPixelFormatType_32BGRA), timeMs: 0))
        XCTAssertThrowsError(try find(finder))
        XCTAssertTrue(try finder.snap(frame(format: kCVPixelFormatType_32BGRA), timeMs: 33), "после отказа не застряли")
    }

    func testSpeed() throws {
        let finder = FaceFinder(model: Self.model)
        let camera = try frame(format: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange)
        var i = 0
        measure {
            for _ in 0..<20 {
                i += 1
                _ = try? finder.snap(camera, timeMs: i * 33)
                _ = try? find(finder)
            }
        }
    }
}
