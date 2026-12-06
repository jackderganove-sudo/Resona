//
//  OrtCtcSession.swift
//  OnnxRuntimeBindings
//
//  Swift face of COrtShim: one CPU session, [1, n] float in,
//  [1, frames, vocabulary] float out.
//

import COrtShim

public struct OrtError: Error, CustomStringConvertible {
    public let description: String
}

public final class OrtCtcSession {
    private let handle: OpaquePointer

    public static var runtimeVersion: String { String(cString: ort_shim_version()) }

    public init(modelPath: String, threads: Int) throws {
        var message = [CChar](repeating: 0, count: 512)
        let count = message.count
        let created = message.withUnsafeMutableBufferPointer { buffer in
            ort_shim_create(modelPath, Int32(threads), buffer.baseAddress, count)
        }
        guard let created else { throw OrtError(description: Self.text(message)) }
        handle = created
    }

    deinit { ort_shim_destroy(handle) }

    /// Logits for one window: `frames` rows of `vocabulary` values.
    public func run(_ input: [Float]) throws -> (values: [Float], frames: Int, vocabulary: Int) {
        var message = [CChar](repeating: 0, count: 512)
        let count = message.count
        var output: UnsafeMutablePointer<Float>?
        var frames: Int64 = 0
        var vocabulary: Int64 = 0
        let rc = input.withUnsafeBufferPointer { samples in
            message.withUnsafeMutableBufferPointer { buffer in
                ort_shim_run(handle, samples.baseAddress, Int64(samples.count), &output, &frames, &vocabulary, buffer.baseAddress, count)
            }
        }
        guard rc == 0, let output else { throw OrtError(description: Self.text(message)) }
        defer { ort_shim_free(output) }
        let values = Array(UnsafeBufferPointer(start: output, count: Int(frames) * Int(vocabulary)))
        return (values, Int(frames), Int(vocabulary))
    }

    private static func text(_ message: [CChar]) -> String {
        message.withUnsafeBufferPointer { String(cString: $0.baseAddress!) }
    }
}
