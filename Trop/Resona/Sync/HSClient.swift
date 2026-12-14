//
//  HSClient.swift
//  Resona
//
//  Round 19 point 4: HTTP/1.1 client for the desktop hub over a plain TCP connection
//  (Network.framework). The body is AES-GCM encrypted and authenticated (HSCrypto), so no
//  TLS is needed; a raw connection also avoids App Transport Security for LAN addresses.
//  Twin of SyncHttpClient / SyncSocketHttp in Kotlin.
//

#if canImport(Network)
import Foundation
import Network

enum HSClientError: Error, Equatable {
    case unreachable, badKey, rejected(Int), protocolError
}

struct HSClient: Sendable {
    let host: String
    let port: Int
    let key: Data
    let deviceId: String
    var timeout: TimeInterval = 15

    func hello(_ info: HSDevice) async throws -> HSDevice {
        try await post(HSProtocol.pathHello, info, as: HSDevice.self)
    }

    func sync(_ request: HSRequest) async throws -> HSResponse {
        try await post(HSProtocol.pathSync, request, as: HSResponse.self)
    }

    /// Public hub info (no key needed), for pairing by typed code.
    static func info(host: String, port: Int) async throws -> HSDevice {
        let (status, body) = try await HSSocketHTTP.post(host: host, port: port, path: HSProtocol.pathInfo, body: Data(), timeout: 10)
        guard status == 200 else { throw HSClientError.rejected(status) }
        do { return try HSProtocol.decode(HSDevice.self, from: body) } catch { throw HSClientError.protocolError }
    }

    private func post<Req: Encodable, Res: Decodable>(_ path: String, _ value: Req, as: Res.Type) async throws -> Res {
        let plain = try HSProtocol.encode(value)
        let envelope = try HSCrypto.seal(key: key, device: deviceId, path: path, plaintext: plain)
        let (status, body) = try await HSSocketHTTP.post(host: host, port: port, path: path,
                                                          body: try HSProtocol.encode(envelope), timeout: timeout)
        switch status {
        case 200: break
        case 401, 403: throw HSClientError.badKey
        default: throw HSClientError.rejected(status)
        }
        do {
            let env = try HSProtocol.decode(HSEnvelope.self, from: body)
            return try HSProtocol.decode(Res.self, from: try HSCrypto.open(key: key, path: path, envelope: env))
        } catch {
            throw HSClientError.protocolError
        }
    }
}

/// Minimal HTTP/1.1 POST over NWConnection (Connection: close, Content-Length or read to end).
enum HSSocketHTTP {
    private final class Box: @unchecked Sendable {
        var done = false
        let lock = NSLock()
        func finish() -> Bool {
            lock.lock()
            defer { lock.unlock() }
            if done { return false }
            done = true
            return true
        }
    }

    static func post(host: String, port: Int, path: String, body: Data, timeout: TimeInterval) async throws -> (Int, Data) {
        guard let nwPort = NWEndpoint.Port(rawValue: UInt16(clamping: port)) else { throw HSClientError.unreachable }
        let connection = NWConnection(host: NWEndpoint.Host(host), port: nwPort, using: .tcp)
        let hostHeader = host.contains(":") ? "[\(host)]:\(port)" : "\(host):\(port)"
        var request = Data("POST \(path) HTTP/1.1\r\nHost: \(hostHeader)\r\nContent-Type: application/json\r\nContent-Length: \(body.count)\r\nConnection: close\r\n\r\n".utf8)
        request.append(body)
        let queue = DispatchQueue(label: "resona.sync.http")
        let box = Box()

        let raw: Data = try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Data, Error>) in
            var buffer = Data()
            func fail(_ error: Error) {
                if box.finish() {
                    connection.cancel()
                    cont.resume(throwing: error)
                }
            }
            func receive() {
                connection.receive(minimumIncompleteLength: 1, maximumLength: 1 << 16) { data, _, isComplete, error in
                    if let data { buffer.append(data) }
                    if isComplete || error != nil {
                        if box.finish() {
                            connection.cancel()
                            if buffer.isEmpty { cont.resume(throwing: HSClientError.unreachable) } else { cont.resume(returning: buffer) }
                        }
                        return
                    }
                    receive()
                }
            }
            connection.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    connection.send(content: request, completion: .contentProcessed { error in
                        if error != nil { fail(HSClientError.unreachable) } else { receive() }
                    })
                case .failed, .waiting:
                    fail(HSClientError.unreachable)
                default:
                    break
                }
            }
            connection.start(queue: queue)
            queue.asyncAfter(deadline: .now() + timeout * 4) { fail(HSClientError.unreachable) }
        }
        return try parse(raw)
    }

    static func parse(_ raw: Data) throws -> (Int, Data) {
        guard let headerEnd = raw.range(of: Data("\r\n\r\n".utf8)) else { throw HSClientError.protocolError }
        let head = String(decoding: raw[..<headerEnd.lowerBound], as: UTF8.self)
        var lines = head.components(separatedBy: "\r\n")
        guard !lines.isEmpty else { throw HSClientError.protocolError }
        let statusParts = lines.removeFirst().split(separator: " ")
        guard statusParts.count >= 2, let status = Int(statusParts[1]) else { throw HSClientError.protocolError }
        var length: Int?
        var chunked = false
        for line in lines {
            let name = line.prefix { $0 != ":" }.lowercased()
            let value = line.drop { $0 != ":" }.dropFirst().trimmingCharacters(in: .whitespaces)
            if name == "content-length" { length = Int(value) }
            if name == "transfer-encoding", value.lowercased().contains("chunked") { chunked = true }
        }
        var body = Data(raw[headerEnd.upperBound...])
        if chunked {
            body = try dechunk(body)
        } else if let length, body.count >= length {
            body = body.prefix(length)
        }
        return (status, body)
    }

    private static func dechunk(_ data: Data) throws -> Data {
        var out = Data()
        var rest = data[...]
        let crlf = Data("\r\n".utf8)
        while let lineEnd = rest.range(of: crlf) {
            let sizeText = String(decoding: rest[..<lineEnd.lowerBound], as: UTF8.self).split(separator: ";").first ?? ""
            guard let size = Int(sizeText.trimmingCharacters(in: .whitespaces), radix: 16) else { throw HSClientError.protocolError }
            if size == 0 { break }
            let start = lineEnd.upperBound
            guard rest.distance(from: start, to: rest.endIndex) >= size else { throw HSClientError.protocolError }
            let end = rest.index(start, offsetBy: size)
            out.append(rest[start..<end])
            rest = rest[end...].dropFirst(2)
        }
        return out
    }
}
#endif
