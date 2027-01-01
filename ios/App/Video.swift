import UIKit
import VideoToolbox
import CoreImage

final class Video {
    private var format: CMFormatDescription?
    private var session: VTDecompressionSession?
    private var serial: UInt64?
    private let context = CIContext()
    private let queue = DispatchQueue(label:"ur.video")
    private var busy = false
    deinit { if let session { VTDecompressionSessionInvalidate(session) } }
    static func units(_ bytes: [UInt8]) -> [[UInt8]] {
        var result = [[UInt8]](), start = 0, zeros = 0
        for (i,b) in bytes.enumerated() {
            if b == 1 && zeros >= 2 {
                if start > 0 && i-zeros > start { result.append(Array(bytes[start..<i-zeros])) }
                start = i+1
            }
            zeros = b == 0 ? zeros+1 : 0
        }
        if start > 0 && start < bytes.count { result.append(Array(bytes[start...])) }
        return result
    }
    func decode(_ d: Data, done: @escaping (UIImage)->Void) {
        guard !busy else { return }
        busy = true
        queue.async {
            defer { DispatchQueue.main.async { self.busy = false } }
            let bytes = Data(d.dropFirst(32))
            if d[24] == 0 {
                if let image = UIImage(data:bytes), image.size.width <= 4096, image.size.height <= 4096 {
                    DispatchQueue.main.async { done(image) }
                }
                return
            }
            let hevc = d[24] == 2
            let types = hevc ? [32,33,34] : [7,8]
            var params = [Int:NSData]()
            var picture = Data()
            for u in Self.units(Array(bytes)) {
                let t = Int(hevc ? (u[0] >> 1) & 63 : u[0] & 31)
                if types.contains(t) { params[t] = Data(u) as NSData }
                else { picture.put(UInt32(u.count)); picture.append(contentsOf:u) }
            }
            if self.serial != d.number(28,4) || self.session == nil {
                let list = types.compactMap { params[$0] }
                guard list.count == types.count else { return }
                let ptrs = list.map { $0.bytes.assumingMemoryBound(to:UInt8.self) }
                let sizes = list.map { $0.length }
                var desc: CMFormatDescription?
                let status = withExtendedLifetime(list) {
                    hevc ? CMVideoFormatDescriptionCreateFromHEVCParameterSets(allocator:nil,parameterSetCount:3,parameterSetPointers:ptrs,parameterSetSizes:sizes,nalUnitHeaderLength:4,extensions:nil,formatDescriptionOut:&desc) :
                    CMVideoFormatDescriptionCreateFromH264ParameterSets(allocator:nil,parameterSetCount:2,parameterSetPointers:ptrs,parameterSetSizes:sizes,nalUnitHeaderLength:4,formatDescriptionOut:&desc)
                }
                guard status == noErr, let desc else { return }
                let size = CMVideoFormatDescriptionGetDimensions(desc)
                guard size.width <= 4096, size.height <= 4096 else { return }
                if let old = self.session { VTDecompressionSessionInvalidate(old) }
                self.session = nil
                self.format = desc
                self.serial = d.number(28,4)
                guard VTDecompressionSessionCreate(allocator:nil,formatDescription:desc,decoderSpecification:nil,imageBufferAttributes:nil,outputCallback:nil,decompressionSessionOut:&self.session) == noErr else { return }
            }
            guard let session = self.session, let desc = self.format, !picture.isEmpty else { return }
            var block: CMBlockBuffer?
            guard CMBlockBufferCreateWithMemoryBlock(allocator:nil,memoryBlock:nil,blockLength:picture.count,blockAllocator:kCFAllocatorDefault,customBlockSource:nil,offsetToData:0,dataLength:picture.count,flags:0,blockBufferOut:&block) == noErr, let block else { return }
            let result = picture.withUnsafeBytes { p in
                CMBlockBufferReplaceDataBytes(with:p.baseAddress!,blockBuffer:block,offsetIntoDestination:0,dataLength:picture.count)
            }
            var sample: CMSampleBuffer?
            var length = picture.count
            guard result == noErr, CMSampleBufferCreateReady(allocator:nil,dataBuffer:block,formatDescription:desc,sampleCount:1,sampleTimingEntryCount:0,sampleTimingArray:nil,sampleSizeEntryCount:1,sampleSizeArray:&length,sampleBufferOut:&sample) == noErr, let sample else { return }
            let ci = self.context
            _ = VTDecompressionSessionDecodeFrame(session,sampleBuffer:sample,flags:[],infoFlagsOut:nil) { status,_,buffer,_,_ in
                guard status == noErr, let buffer else { return }
                let image = CIImage(cvPixelBuffer:buffer)
                if let cg = ci.createCGImage(image,from:image.extent) { DispatchQueue.main.async { done(UIImage(cgImage:cg)) } }
            }
        }
    }
}
