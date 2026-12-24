import CoreGraphics
import CoreMedia
import CoreVideo
import ImageIO
import VideoToolbox
import XCTest
@testable import BondcastFaces

/// Модель с заменённым поиском лица работает и на iPhone, а точки стоят на лице.
final class FaceFinderTests: XCTestCase {

    /// Кадр «Sintel», © Blender Foundation, CC BY 3.0. 1280×720, лицо во весь кадр.
    private func frame(format: OSType, width: Int = 1280, height: Int = 720) throws -> CVPixelBuffer {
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
        context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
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

    private func check(_ face: [Float], scale: Float) {
        XCTAssertEqual(face.count, 22)
        func near(_ part: Int, _ x: Float, _ y: Float, _ name: String) {
            XCTAssertEqual(face[part * 2] / scale, x, accuracy: 70, "\(name) x")
            XCTAssertEqual(face[part * 2 + 1] / scale, y, accuracy: 70, "\(name) y")
        }
        near(0, 565, 250, "левый глаз")
        near(1, 840, 250, "правый глаз")
        near(6, 692, 480, "верхняя губа")
    }

    /// Кадр камеры — NV12 1080p, а модель смотрит на уменьшенную копию: точки обязаны вернуться в пиксели кадра.
    func testFindsFaceInCameraFrame() throws {
        let finder = try FaceFinder(maxFaces: 1)
        let camera = try frame(format: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange, width: 1920, height: 1080)
        var faces: [[Float]] = []
        for i in 0..<10 { faces = try finder.find(in: camera, at: CMTime(value: CMTimeValue(i), timescale: 30)) }
        XCTAssertEqual(faces.count, 1)
        check(try XCTUnwrap(faces.first), scale: 1.5)
    }

    func testSpeed() throws {
        let finder = try FaceFinder(maxFaces: 4)
        let camera = try frame(format: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange)
        var i: Int64 = 0
        measure {
            for _ in 0..<20 {
                i += 1
                _ = try? finder.find(in: camera, at: CMTime(value: i, timescale: 30))
            }
        }
    }
}
