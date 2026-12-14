//
//  HSNode.swift
//  Resona
//
//  Round 19: home network sync, every device with every other (Emil's choice). Twin of
//  SyncNode.kt / SyncSocketServer.kt: the iPad answers /v1/info, /v1/hello and /v1/sync while
//  the app is active (NWListener) and syncs with its paired devices as a client.
//

#if canImport(Network)
import Foundation
import Network

/// A paired device; cursors per direction like SyncPeer in Kotlin.
struct HSPeer: Codable, Equatable, Identifiable, Sendable {
    var id: String
    var name: String
    var platform: String
    var keyHex: String
    var host: String?
    var port: Int?
    var pairedAt: Int64 = 0
    var lastSync: Int64?
    var theirCursor: Int64 = 0
    var myCursor: Int64 = 0

    var key: Data {
        var out = Data()
        var idx = keyHex.startIndex
        while idx < keyHex.endIndex, let next = keyHex.index(idx, offsetBy: 2, limitedBy: keyHex.endIndex) {
            out.append(UInt8(keyHex[idx..<next], radix: 16) ?? 0)
            idx = next
        }
        return out
    }

    static func hex(_ data: Data) -> String { data.map { String(format: "%02x", $0) }.joined() }
}

/// Paired devices, kept as JSON in UserDefaults.
final class HSPeerStore: @unchecked Sendable {
    private let lock = NSLock()
    private let defaults: UserDefaults
    private let key: String
    private var cache: [HSPeer]

    init(defaults: UserDefaults = .standard, key: String = "resona.homeSync.peers") {
        self.defaults = defaults
        self.key = key
        cache = defaults.data(forKey: key).flatMap { try? JSONDecoder().decode([HSPeer].self, from: $0) } ?? []
    }

    var peers: [HSPeer] {
        lock.lock()
        defer { lock.unlock() }
        return cache
    }

    func peer(_ id: String) -> HSPeer? { peers.first { $0.id == id } }

    func save(_ peer: HSPeer) {
        lock.lock()
        if let i = cache.firstIndex(where: { $0.id == peer.id }) { cache[i] = peer } else { cache.append(peer) }
        persist()
        lock.unlock()
    }

    func remove(_ id: String) {
        lock.lock()
        cache.removeAll { $0.id == id }
        persist()
        lock.unlock()
    }

    private func persist() {
        if let data = try? JSONEncoder().encode(cache) { defaults.set(data, forKey: key) }
    }
}

/// Runs a block with a store inside one write transaction (GRDB on the iPad, memory in tests).
protocol HSStoreProvider: Sendable {
    func write<T>(_ body: (HSStore) throws -> T) throws -> T
}

final class HSNode: @unchecked Sendable {
    struct Pairing: Equatable { var code: String; var expiresAt: Date }

    struct Outcome { var peer: HSPeer; var sent: HSCounts; var received: HSCounts }

    let peers: HSPeerStore
    private let provider: HSStoreProvider
    private let deviceInfo: @Sendable () -> HSDevice
    private let lock = NSLock()
    private let storeLock = NSLock()
    private var seen: [String: Int64] = [:]
    private var pendingKey: Data?
    private(set) var pairing: Pairing?
    var onChange: (@Sendable (String) -> Void)?

    init(device: @escaping @Sendable () -> HSDevice, provider: HSStoreProvider, peers: HSPeerStore) {
        deviceInfo = device
        self.provider = provider
        self.peers = peers
    }

    var device: HSDevice { deviceInfo() }

    static func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    // MARK: pairing

    func startPairing() throws -> Pairing {
        let code = String((0..<HSCode.length).map { _ in HSCode.alphabet.randomElement()! })
        let key = try HSCrypto.deriveKey(code: code, hubDeviceId: device.id)
        let p = Pairing(code: code, expiresAt: Date().addingTimeInterval(600))
        lock.lock()
        pendingKey = key
        pairing = p
        lock.unlock()
        return p
    }

    func cancelPairing() {
        lock.lock()
        pendingKey = nil
        pairing = nil
        lock.unlock()
    }

    func unpair(_ id: String) {
        peers.remove(id)
        onChange?("unpair")
    }

    private func keyFor(_ deviceId: String) -> Data? {
        if let p = peers.peer(deviceId) { return p.key }
        lock.lock()
        defer { lock.unlock() }
        guard let p = pairing, Date() < p.expiresAt else { return nil }
        return pendingKey
    }

    // MARK: server side

    /// Answers one request; returns HTTP status and body.
    func serve(path: String, body: Data, remoteHost: String?) -> (Int, Data) {
        // Home network only: requests from public addresses are refused before anything else.
        if let remoteHost, !HSNet.isLocal(remoteHost) { return (403, Data("not local".utf8)) }
        if path == HSProtocol.pathInfo { return (200, (try? HSProtocol.encode(device)) ?? Data()) }
        guard path == HSProtocol.pathHello || path == HSProtocol.pathSync else { return (404, Data()) }
        guard let env = try? HSProtocol.decode(HSEnvelope.self, from: body) else { return (400, Data("bad envelope".utf8)) }
        guard env.v == HSProtocol.version else { return (400, Data("protocol".utf8)) }
        let now = Self.nowMs()
        guard abs(now - env.time) <= 10 * 60 * 1000 else { return (403, Data("clock skew".utf8)) }
        guard let key = keyFor(env.device) else { return (401, Data("unknown device".utf8)) }
        guard let plain = try? HSCrypto.open(key: key, path: path, envelope: env) else { return (401, Data("bad key".utf8)) }
        lock.lock()
        seen = seen.filter { now - $0.value <= 20 * 60 * 1000 }
        let replay = seen[env.device + "/" + env.nonce] != nil
        seen[env.device + "/" + env.nonce] = now
        lock.unlock()
        if replay { return (403, Data("replay".utf8)) }
        do {
            let me = device
            if path == HSProtocol.pathHello {
                let info = try HSProtocol.decode(HSDevice.self, from: plain)
                guard info.id == env.device else { return (400, Data()) }
                let old = peers.peer(info.id)
                let sameKey = old?.keyHex == HSPeer.hex(key)
                peers.save(HSPeer(id: info.id, name: info.name, platform: info.platform, keyHex: HSPeer.hex(key),
                                  host: remoteHost ?? old?.host, port: info.port ?? old?.port,
                                  pairedAt: old?.pairedAt ?? now, lastSync: old?.lastSync,
                                  theirCursor: sameKey ? old?.theirCursor ?? 0 : 0, myCursor: sameKey ? old?.myCursor ?? 0 : 0))
                lock.lock()
                if pendingKey == key { pendingKey = nil; pairing = nil }
                lock.unlock()
                onChange?("paired")
                return (200, try seal(key: key, path: path, value: me))
            }
            let request = try HSProtocol.decode(HSRequest.self, from: plain)
            guard request.device.id == env.device, var peer = peers.peer(env.device) else { return (401, Data("not paired".utf8)) }
            storeLock.lock()
            defer { storeLock.unlock() }
            let since = peer.lastSync ?? 0
            let response = try provider.write { store in try HSEngine.handle(store, request: request, device: me, now: now, since: since) }
            peer.name = request.device.name
            peer.host = remoteHost ?? peer.host
            peer.port = request.device.port ?? peer.port
            peer.lastSync = Self.nowMs()
            peers.save(peer)
            onChange?("synced")
            return (200, try seal(key: key, path: path, value: response))
        } catch {
            return (500, Data("error".utf8))
        }
    }

    private func seal<T: Encodable>(key: Data, path: String, value: T) throws -> Data {
        try HSProtocol.encode(try HSCrypto.seal(key: key, device: device.id, path: path, plaintext: try HSProtocol.encode(value)))
    }

    // MARK: client side

    func pair(_ link: HSPairingLink) async throws -> HSPeer {
        guard HSNet.isLocalTarget(link.host) else { throw HSClientError.rejected(403) }
        var hubId = link.hubId
        if hubId.isEmpty { hubId = try await HSClient.info(host: link.host, port: link.port).id }
        let code = link.code
        let id = hubId
        let key = try await Task.detached { try HSCrypto.deriveKey(code: code, hubDeviceId: id) }.value
        let me = device
        let info = try await HSClient(host: link.host, port: link.port, key: key, deviceId: me.id).hello(me)
        let peer = HSPeer(id: info.id, name: info.name, platform: info.platform, keyHex: HSPeer.hex(key),
                          host: link.host, port: link.port, pairedAt: Self.nowMs())
        peers.save(peer)
        onChange?("paired")
        return peer
    }

    func syncWith(_ peer: HSPeer) async throws -> Outcome {
        guard let host = peer.host else { throw HSClientError.unreachable }
        guard HSNet.isLocalTarget(host) else { throw HSClientError.rejected(403) }
        let me = device
        let now = Self.nowMs()
        let (bundle, newLocal) = try locked {
            try provider.write { store -> (HSBundle, Int64) in
                try store.refreshTracking(now: now)
                return try HSEngine.outgoing(store, cursor: peer.myCursor)
            }
        }
        let client = HSClient(host: host, port: peer.port ?? HSProtocol.defaultPort, key: peer.key, deviceId: me.id)
        let response = try await client.sync(HSRequest(device: me, since: peer.theirCursor, bundle: bundle))
        let since = peer.lastSync ?? 0
        let received = try locked {
            try provider.write { store in try HSEngine.apply(store, bundle: response.bundle, since: since, peer: response.device.name) }
        }
        var updated = peers.peer(peer.id) ?? peer
        updated.name = response.device.name
        updated.platform = response.device.platform
        // end of the round: what the peer stamped during it is not "newer"
        updated.lastSync = max(now, Self.nowMs())
        updated.theirCursor = response.cursor
        updated.myCursor = newLocal
        peers.save(updated)
        onChange?("synced")
        return Outcome(peer: updated, sent: response.applied, received: received)
    }

    private func locked<T>(_ body: () throws -> T) rethrows -> T {
        storeLock.lock()
        defer { storeLock.unlock() }
        return try body()
    }
}

/// Minimal HTTP/1.1 server for the sync endpoints on NWListener (POST, Content-Length).
final class HSServer: @unchecked Sendable {
    private var listener: NWListener?
    private let queue = DispatchQueue(label: "resona.sync.server", attributes: .concurrent)
    private let handler: @Sendable (String, Data, String?) -> (Int, Data)
    private(set) var port: Int = 0

    init(handler: @escaping @Sendable (String, Data, String?) -> (Int, Data)) {
        self.handler = handler
    }

    /// Starts on the preferred port, falling back to any free port. Returns the port or 0.
    func start(preferredPort: Int = HSProtocol.defaultPort) -> Int {
        if listener != nil { return port }
        for candidate in [preferredPort, 0] {
            let p: NWEndpoint.Port = candidate == 0 ? .any : (NWEndpoint.Port(rawValue: UInt16(clamping: candidate)) ?? .any)
            guard let l = try? NWListener(using: .tcp, on: p) else { continue }
            let ready = DispatchSemaphore(value: 0)
            var ok = false
            l.stateUpdateHandler = { state in
                switch state {
                case .ready: ok = true; ready.signal()
                case .failed, .cancelled: ready.signal()
                default: break
                }
            }
            l.newConnectionHandler = { [weak self] c in self?.accept(c) }
            l.start(queue: queue)
            _ = ready.wait(timeout: .now() + 3)
            if ok, let actual = l.port?.rawValue {
                listener = l
                port = Int(actual)
                return port
            }
            l.cancel()
        }
        return 0
    }

    func stop() {
        listener?.cancel()
        listener = nil
        port = 0
    }

    private func accept(_ connection: NWConnection) {
        var remote: String?
        if case .hostPort(let host, _) = connection.endpoint {
            switch host {
            case .ipv4(let a): remote = "\(a)"
            case .ipv6(let a): remote = "\(a)"
            case .name(let n, _): remote = n
            @unknown default: remote = nil
            }
            remote = remote?.components(separatedBy: "%").first
        }
        connection.start(queue: queue)
        receive(connection, buffer: Data(), remote: remote)
        queue.asyncAfter(deadline: .now() + 60) { connection.cancel() }
    }

    private func receive(_ connection: NWConnection, buffer: Data, remote: String?) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 1 << 16) { [weak self] data, _, isComplete, error in
            guard let self else { return }
            var buf = buffer
            if let data { buf.append(data) }
            if let request = Self.request(from: buf) {
                let (status, body): (Int, Data) = request.method == "POST" ? self.handler(request.path, request.body, remote) : (405, Data())
                var out = Data("HTTP/1.1 \(status) \(status == 200 ? "OK" : "Error")\r\nContent-Type: application/json\r\nContent-Length: \(body.count)\r\nConnection: close\r\n\r\n".utf8)
                out.append(body)
                connection.send(content: out, completion: .contentProcessed { _ in connection.cancel() })
                return
            }
            if isComplete || error != nil || buf.count > 64 * 1024 * 1024 {
                connection.cancel()
                return
            }
            self.receive(connection, buffer: buf, remote: remote)
        }
    }

    /// A complete request (headers + Content-Length body) or nil when more bytes are needed.
    static func request(from data: Data) -> (method: String, path: String, body: Data)? {
        guard let end = data.range(of: Data("\r\n\r\n".utf8)) else { return nil }
        let head = String(decoding: data[..<end.lowerBound], as: UTF8.self).components(separatedBy: "\r\n")
        let first = head.first?.split(separator: " ") ?? []
        guard first.count >= 2 else { return ("", "", Data()) }
        var length = 0
        for line in head.dropFirst() where line.lowercased().hasPrefix("content-length:") {
            length = Int(line.dropFirst("content-length:".count).trimmingCharacters(in: .whitespaces)) ?? 0
        }
        let body = data[end.upperBound...]
        guard body.count >= length else { return nil }
        let path = String(first[1]).components(separatedBy: "?").first ?? ""
        return (String(first[0]), path, Data(body.prefix(length)))
    }
}
#endif
