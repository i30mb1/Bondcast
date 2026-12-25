import CoreMedia
import CoreVideo
import Foundation

/// Копии кадра для экрана: на нём себя видят зеркально, а в эфир кадр уходит как есть, и впечатать оверлеи в один на двоих нельзя.
/// Зовут из одного потока.
final class ScreenFrames {
    private var pool: CVPixelBufferPool?
    private var made: (width: Int, height: Int, format: OSType) = (0, 0, 0)
    private var description: CMVideoFormatDescription?

    /// @return nil — такой формат не умеем или нет памяти
    func copy(_ sampleBuffer: CMSampleBuffer) -> CMSampleBuffer? {
        guard let from = sampleBuffer.imageBuffer, CVPixelBufferGetPlaneCount(from) == 2, let to = blank(like: from), fill(to, from) else {
            return nil
        }
        // матрица цвета и прочее: без них цвета на экране съехали бы
        CVBufferPropagateAttachments(from, to)
        if description.map({ CMVideoFormatDescriptionMatchesImageBuffer($0, imageBuffer: to) }) != true {
            description = nil
            CMVideoFormatDescriptionCreateForImageBuffer(allocator: nil, imageBuffer: to, formatDescriptionOut: &description)
        }
        guard let description else { return nil }
        var timing = CMSampleTimingInfo(
            duration: sampleBuffer.duration, presentationTimeStamp: sampleBuffer.presentationTimeStamp, decodeTimeStamp: .invalid
        )
        var copy: CMSampleBuffer?
        CMSampleBufferCreateReadyWithImageBuffer(
            allocator: nil, imageBuffer: to, formatDescription: description, sampleTiming: &timing, sampleBufferOut: &copy
        )
        return copy
    }

    private func blank(like buffer: CVPixelBuffer) -> CVPixelBuffer? {
        let look = (CVPixelBufferGetWidth(buffer), CVPixelBufferGetHeight(buffer), CVPixelBufferGetPixelFormatType(buffer))
        if pool == nil || made != look {
            pool = nil
            made = look
            let attributes: [CFString: Any] = [
                kCVPixelBufferWidthKey: look.0, kCVPixelBufferHeightKey: look.1, kCVPixelBufferPixelFormatTypeKey: look.2,
                kCVPixelBufferIOSurfacePropertiesKey: [CFString: Any](),
            ]
            CVPixelBufferPoolCreate(nil, nil, attributes as CFDictionary, &pool)
        }
        guard let pool else { return nil }
        var fresh: CVPixelBuffer?
        CVPixelBufferPoolCreatePixelBuffer(nil, pool, &fresh)
        return fresh
    }

    private func fill(_ to: CVPixelBuffer, _ from: CVPixelBuffer) -> Bool {
        guard CVPixelBufferLockBaseAddress(from, .readOnly) == kCVReturnSuccess else { return false }
        defer { CVPixelBufferUnlockBaseAddress(from, .readOnly) }
        guard CVPixelBufferLockBaseAddress(to, []) == kCVReturnSuccess else { return false }
        defer { CVPixelBufferUnlockBaseAddress(to, []) }
        for plane in 0...1 {
            guard
                let source = CVPixelBufferGetBaseAddressOfPlane(from, plane), let target = CVPixelBufferGetBaseAddressOfPlane(to, plane)
            else { return false }
            let (sourceRow, targetRow) = (CVPixelBufferGetBytesPerRowOfPlane(from, plane), CVPixelBufferGetBytesPerRowOfPlane(to, plane))
            let row = min(sourceRow, targetRow)
            for y in 0..<CVPixelBufferGetHeightOfPlane(from, plane) { memcpy(target + y * targetRow, source + y * sourceRow, row) }
        }
        return true
    }
}
