//
//  CtcEmissions.swift
//  Resona
//
//  Per-frame log probabilities from the CTC model with ONNX Runtime (CPU,
//  4 threads, like Android): 30 s windows, zero mean / unit variance input.
//  The runtime is the local package Vendor/OnnxRuntime (Microsoft's NuGet
//  build, see scripts/fetch_onnxruntime.sh).
//

import Foundation
import OnnxRuntimeBindings

enum CtcEmissions {
    static let window = 30 * 16_000

    static func compute(modelPath: String, audio: [Float], threads: Int, onWindow: (Int, Int) -> Void = { _, _ in }) throws -> [[Float]] {
        let session = try OrtCtcSession(modelPath: modelPath, threads: threads)
        let windows = (audio.count + window - 1) / window
        var frames: [[Float]] = []
        frames.reserveCapacity(audio.count / 320 + 1)
        var offset = 0
        var index = 0
        while offset < audio.count {
            try Task.checkCancellation()
            let piece = normalized(audio, from: offset, to: min(audio.count, offset + window))
            let logits = try session.run(piece)
            let count = logits.frames, vocabulary = logits.vocabulary
            logits.values.withUnsafeBufferPointer { values in
                for t in 0..<count {
                    frames.append(logSoftmax(Array(values[(t * vocabulary)..<((t + 1) * vocabulary)])))
                }
            }
            offset += window
            index += 1
            onWindow(index, windows)
        }
        return frames
    }

    /// Zero mean, unit variance, as the model's feature extractor does.
    static func normalized(_ audio: [Float], from: Int, to: Int) -> [Float] {
        let count = max(1, to - from)
        var mean = 0.0
        for i in from..<to { mean += Double(audio[i]) }
        mean /= Double(count)
        var variance = 0.0
        for i in from..<to { let d = Double(audio[i]) - mean; variance += d * d }
        let scale = sqrt(variance / Double(count) + 1e-7)
        return (from..<to).map { Float((Double(audio[$0]) - mean) / scale) }
    }

    static func logSoftmax(_ row: [Float]) -> [Float] {
        let top = row.max() ?? 0
        let sum = row.reduce(0.0) { $0 + exp(Double($1 - top)) }
        let log = Float(Foundation.log(sum))
        return row.map { $0 - top - log }
    }
}
