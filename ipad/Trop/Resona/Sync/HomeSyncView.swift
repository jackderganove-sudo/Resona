//
//  HomeSyncView.swift
//  Resona
//
//  Round 19: Settings › Content › Home network sync, every device with every other (Emil's
//  choice). The iPad answers syncs while Resona is active (HSServer), shows its own code/QR
//  ("Pair this device") or pairs with a code shown elsewhere (camera scan of the QR opens
//  resona-sync://…, or address + code typed here). Syncs when the app becomes active (at most
//  every 15 minutes) and by button. Twin of HomeSync.kt / HomeSyncScreen.kt. Logs only counts.
//

import Combine
import CoreImage.CIFilterBuiltins
import GRDB
import SwiftUI
import UIKit

/// GRDB-backed store provider; collects likes that arrived, to forward them to YouTube.
final class HSGRDBProvider: HSStoreProvider, @unchecked Sendable {
    let pool: DatabasePool
    let device: HSDevice
    private let lock = NSLock()
    private var likes: [HSLike] = []

    init(pool: DatabasePool, device: HSDevice) {
        self.pool = pool
        self.device = device
    }

    func write<T>(_ body: (HSStore) throws -> T) throws -> T {
        let applied = HSLibraryStore.Applied()
        let result = try pool.write { db in try body(try HSLibraryStore(db: db, device: device, applied: applied)) }
        lock.lock()
        likes += applied.likes
        lock.unlock()
        return result
    }

    func takeLikes() -> [HSLike] {
        lock.lock()
        defer { lock.unlock() }
        let out = likes
        likes = []
        return out
    }
}

@MainActor
final class HomeSyncStore: ObservableObject {
    static let shared = HomeSyncStore()

    enum Problem: Equatable { case unreachable, badKey, rejected, protocolError, input, other }

    struct ShownPairing: Equatable {
        var code: String
        var link: String
        var address: String
        var expiresAt: Date
    }

    private final class PortBox: @unchecked Sendable { var port = 0 }

    @Published private(set) var peers: [HSPeer] = []
    @Published private(set) var busy = false
    @Published private(set) var listening = false
    @Published private(set) var pairing: ShownPairing?
    @Published private(set) var lastSyncAt: Date?
    @Published private(set) var lastSent: HSCounts?
    @Published private(set) var lastReceived: HSCounts?
    @Published private(set) var problem: Problem?
    @Published private(set) var unreachable: Set<String> = []
    /// Switch: off = no listener (no open port), no automatic sync.
    @Published private(set) var enabled = false
    @Published private(set) var log: [HSLogRow] = []
    /// Pairing link from a scanned QR code (onOpenURL); the view fills it in.
    @Published var pendingLink: String?
    @Published var showSheet = false

    private let defaults = UserDefaults.standard
    private let prefix = "resona.homeSync."
    private let provider: HSGRDBProvider
    private let portBox: PortBox
    let node: HSNode
    private var server: HSServer?

    private init() {
        let defaults = UserDefaults.standard
        let id: String
        if let stored = defaults.string(forKey: "resona.homeSync.deviceId") {
            id = stored
        } else {
            id = "ipad-" + UUID().uuidString.prefix(13).lowercased()
            defaults.set(id, forKey: "resona.homeSync.deviceId")
        }
        let base = HSDevice(id: id, name: UIDevice.current.name, platform: "ipad")
        let provider = HSGRDBProvider(pool: DatabaseService.shared.dbPool, device: base)
        self.provider = provider
        let box = PortBox()
        portBox = box
        node = HSNode(device: { var d = base; d.port = box.port > 0 ? box.port : nil; return d },
                      provider: provider, peers: HSPeerStore())
        let last = defaults.double(forKey: prefix + "lastSync")
        lastSyncAt = last > 0 ? Date(timeIntervalSince1970: last) : nil
        peers = node.peers.peers
        enabled = defaults.object(forKey: prefix + "enabled") as? Bool ?? !node.peers.peers.isEmpty
        log = HSLog.shared.rows
        node.onChange = { [weak self] what in
            Task { @MainActor in
                guard let self else { return }
                self.peers = self.node.peers.peers
                self.log = HSLog.shared.rows
                if self.node.pairing == nil { self.pairing = nil }
                if what == "synced" { await self.forwardLikes() }
            }
        }
    }

    private static func problem(_ error: Error) -> Problem {
        switch error as? HSClientError {
        case .unreachable: return .unreachable
        case .badKey: return .badKey
        case .rejected: return .rejected
        case .protocolError: return .protocolError
        case nil: return .other
        }
    }

    // MARK: lifecycle

    func handle(url: URL) {
        guard url.scheme == "resona-sync" else { return }
        pendingLink = url.absoluteString
        showSheet = true
    }

    private var active = false

    /// Newest successful round in either direction.
    var lastSyncAny: Date? {
        let peerMax = peers.compactMap(\.lastSync).max().map { Date(timeIntervalSince1970: TimeInterval($0) / 1000) }
        return [peerMax, lastSyncAt].compactMap { $0 }.max()
    }

    func setEnabled(_ on: Bool) {
        defaults.set(on, forKey: prefix + "enabled")
        enabled = on
        if on {
            if active { onActive() }
        } else {
            stopServer()
        }
    }

    func clearLog() {
        HSLog.shared.clear()
        log = []
    }

    /// App became active: answer syncs (when the switch is on), then sync if due.
    func onActive() {
        active = true
        guard enabled else { return }
        if server != nil {
            syncIfDue()
            return
        }
        let node = node
        let box = portBox
        Task.detached(priority: .utility) {
            let srv = HSServer { path, body, host in node.serve(path: path, body: body, remoteHost: host) }
            let port = srv.start()
            box.port = port
            await MainActor.run {
                HomeSyncStore.shared.serverStarted(srv, port: port)
            }
        }
    }

    private func serverStarted(_ srv: HSServer, port: Int) {
        server?.stop()
        server = srv
        listening = port > 0
        syncIfDue()
    }

    func onBackground() {
        active = false
        stopServer()
    }

    private func stopServer() {
        server?.stop()
        server = nil
        portBox.port = 0
        listening = false
        cancelPairing()
    }

    static func lanAddress() -> String? {
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return nil }
        defer { freeifaddrs(ifaddr) }
        var candidates: [(String, String)] = []
        for ptr in sequence(first: first, next: { $0.pointee.ifa_next }) {
            let flags = Int32(ptr.pointee.ifa_flags)
            guard let addr = ptr.pointee.ifa_addr, addr.pointee.sa_family == UInt8(AF_INET),
                  flags & IFF_UP != 0, flags & IFF_LOOPBACK == 0 else { continue }
            var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            getnameinfo(addr, socklen_t(addr.pointee.sa_len), &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST)
            candidates.append((String(cString: ptr.pointee.ifa_name), String(cString: host)))
        }
        return (candidates.first { $0.0.hasPrefix("en") } ?? candidates.first)?.1
    }

    // MARK: pairing

    func startPairing() {
        guard listening, let host = Self.lanAddress(), let p = try? node.startPairing() else {
            problem = .unreachable
            return
        }
        let me = node.device
        var comps = URLComponents()
        comps.scheme = "resona-sync"
        comps.host = "pair"
        comps.queryItems = [URLQueryItem(name: "h", value: host), URLQueryItem(name: "p", value: String(portBox.port)),
                            URLQueryItem(name: "d", value: me.id), URLQueryItem(name: "n", value: me.name),
                            URLQueryItem(name: "c", value: p.code)]
        pairing = ShownPairing(code: p.code, link: comps.string ?? "", address: "\(host):\(portBox.port)", expiresAt: p.expiresAt)
    }

    func cancelPairing() {
        node.cancelPairing()
        pairing = nil
    }

    func pair(_ link: HSPairingLink) async {
        guard !busy else { return }
        if !enabled { setEnabled(true) }
        busy = true
        problem = nil
        do {
            _ = try await node.pair(link)
            Log.sync.info("home sync paired")
            busy = false
            await syncNow()
        } catch {
            Log.sync.error("home sync pairing failed: \(String(describing: Self.problem(error)))")
            problem = Self.problem(error)
            busy = false
        }
    }

    func unpair(_ id: String) {
        node.unpair(id)
        peers = node.peers.peers
    }

    // MARK: syncing

    func syncIfDue() {
        guard !peers.isEmpty, !busy else { return }
        if let last = lastSyncAt, Date().timeIntervalSince(last) < 15 * 60 { return }
        Task { await syncNow() }
    }

    func syncNow() async {
        let targets = node.peers.peers.filter { $0.host != nil }
        guard !targets.isEmpty, !busy else { return }
        busy = true
        problem = nil
        var sent = HSCounts()
        var received = HSCounts()
        var failed = Set<String>()
        var firstProblem: Problem?
        for peer in targets {
            do {
                let o = try await node.syncWith(peer)
                HSLog.shared.add(peer: o.peer.name, kind: "sync",
                                 detail: "\(o.sent.events + o.sent.skips)|\(o.sent.likes)|\(o.sent.playlists)|\(o.received.events + o.received.skips)|\(o.received.likes)|\(o.received.playlists)")
                sent.events += o.sent.events
                sent.skips += o.sent.skips
                received.events += o.received.events
                received.skips += o.received.skips
                received.likes += o.received.likes
                received.playlists += o.received.playlists
            } catch {
                failed.insert(peer.id)
                firstProblem = firstProblem ?? Self.problem(error)
                let kind: String
                switch error as? HSClientError {
                case .unreachable: kind = "UNREACHABLE"
                case .badKey: kind = "BAD_KEY"
                case .rejected: kind = "REJECTED"
                case .protocolError: kind = "PROTOCOL"
                case nil: kind = "OTHER"
                }
                HSLog.shared.add(peer: peer.name, kind: "error", detail: kind)
            }
        }
        let ok = failed.count < targets.count
        if ok {
            let date = Date()
            defaults.set(date.timeIntervalSince1970, forKey: prefix + "lastSync")
            lastSyncAt = date
        }
        lastSent = sent
        lastReceived = received
        unreachable = failed
        problem = ok ? nil : firstProblem
        peers = node.peers.peers
        log = HSLog.shared.rows
        busy = false
        Log.sync.info("home sync with \(targets.count - failed.count)/\(targets.count): sent \(sent.events)/\(sent.skips), received \(received.events)/\(received.skips)")
        await forwardLikes()
    }

    /// Likes from other devices also go to YouTube, so the liked-songs mirror keeps them.
    private func forwardLikes() async {
        let likes = provider.takeLikes()
        guard !likes.isEmpty else { return }
        for like in likes {
            if like.liked {
                try? await SyncBridge.mutations.likeSong(videoId: like.songId)
            } else {
                try? await SyncBridge.mutations.unlikeSong(videoId: like.songId)
            }
        }
        await LikeStore.shared.refresh()
    }
}

struct HomeSyncView: View {
    @ObservedObject private var store = HomeSyncStore.shared
    @State private var link = ""
    @State private var code = ""
    @State private var inputError = false

    var body: some View {
        List {
            Section {
                Text(String(localized: "Every device syncs with every other: plays, likes and your own playlists between this iPad, your phone and Resona Desktop. Everything stays in your home network and is encrypted. The iPad answers while Resona is open."))
                    .font(.subheadline)
            }
            Section {
                Toggle(isOn: Binding(get: { store.enabled }, set: { store.setEnabled($0) })) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(String(localized: "Home network sync"))
                        if let last = store.lastSyncAny {
                            Text(String(localized: "Last synced: \(last.formatted(date: .abbreviated, time: .shortened))"))
                                .font(.caption).foregroundStyle(.secondary)
                        } else {
                            Text(String(localized: "Not synced yet")).font(.caption).foregroundStyle(.secondary)
                        }
                        if !store.enabled {
                            Text(String(localized: "Off: no open port, no automatic sync.")).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
                .accessibilityIdentifier("homeSync.enabled")
            }
            Section(String(localized: "Paired devices")) {
                if store.peers.isEmpty {
                    Text(String(localized: "No device paired yet.")).font(.footnote).foregroundStyle(.secondary)
                }
                ForEach(store.peers) { peer in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(peer.name).font(.subheadline)
                            Text(subtitle(peer)).font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer()
                        Button(String(localized: "Remove"), role: .destructive) { store.unpair(peer.id) }
                            .buttonStyle(.borderless)
                            .disabled(store.busy)
                    }
                }
                if !store.peers.isEmpty {
                    Button(store.busy ? String(localized: "Syncing…") : String(localized: "Sync now")) {
                        Task { await store.syncNow() }
                    }
                    .disabled(store.busy)
                    .accessibilityIdentifier("homeSync.now")
                    if let sent = store.lastSent, let received = store.lastReceived {
                        Text(String(localized: "Sent \(sent.events) plays, received \(received.events) plays, \(received.likes) likes, \(received.playlists) playlists"))
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }
                problemRow
            }
            Section(String(localized: "Pair this device")) {
                if let pairing = store.pairing {
                    TimelineView(.periodic(from: .now, by: 1)) { context in
                        let left = max(0, Int(pairing.expiresAt.timeIntervalSince(context.date)))
                        VStack(alignment: .leading, spacing: 8) {
                            if let image = Self.qr(pairing.link) {
                                Image(uiImage: image).interpolation(.none).resizable().frame(width: 220, height: 220)
                            }
                            Text(String(localized: "On the other device scan the QR code with the camera or enter address and code under Home network sync › Pair with a device."))
                                .font(.footnote).foregroundStyle(.secondary)
                            Text(Self.chunked(pairing.code)).font(.system(size: 26, weight: .semibold, design: .monospaced)).textSelection(.enabled)
                            Text(String(localized: "Address: \(pairing.address)")).font(.caption).foregroundStyle(.secondary)
                            Text(String(localized: "Valid for \(left / 60):\(String(format: "%02d", left % 60)) min")).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    Button(String(localized: "Cancel")) { store.cancelPairing() }
                } else {
                    Button(String(localized: "Show code")) { store.startPairing() }
                        .accessibilityIdentifier("homeSync.showCode")
                    if !store.listening {
                        Text(String(localized: "Pairing needs Wi-Fi in your home network.")).font(.footnote).foregroundStyle(.secondary)
                    }
                }
            }
            Section(String(localized: "Pair with a device")) {
                Text(String(localized: "On the other device choose “Pair this device” (Resona Desktop: Settings › Devices on your home network › Pair a device). Scan the QR code with the camera (opens Resona) or enter the address and the code here."))
                    .font(.footnote).foregroundStyle(.secondary)
                TextField(String(localized: "Link or address (e.g. 192.168.1.20:47321)"), text: $link)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL)
                    .accessibilityIdentifier("homeSync.link")
                if !link.trimmingCharacters(in: .whitespaces).hasPrefix("resona-sync:") {
                    TextField(String(localized: "Pairing code"), text: $code)
                        .textInputAutocapitalization(.characters)
                        .autocorrectionDisabled()
                        .accessibilityIdentifier("homeSync.code")
                }
                if inputError {
                    Text(String(localized: "Enter the link, or the address and the 12-character code.")).foregroundStyle(.red).font(.footnote)
                }
                Button(String(localized: "Pair")) {
                    guard let parsed = HSPairingLink.parseInput(link, code: code) else {
                        inputError = true
                        return
                    }
                    inputError = false
                    Task {
                        await store.pair(parsed)
                        if store.problem == nil {
                            link = ""
                            code = ""
                        }
                    }
                }
                .disabled(store.busy)
                if store.busy { ProgressView() }
            }
            Section {
                if store.log.isEmpty {
                    Text(String(localized: "No entries yet.")).font(.footnote).foregroundStyle(.secondary)
                }
                ForEach(store.log.prefix(50)) { row in
                    VStack(alignment: .leading, spacing: 1) {
                        Text(Date(timeIntervalSince1970: TimeInterval(row.time) / 1000).formatted(date: .abbreviated, time: .shortened) + " · " + row.peer)
                            .font(.caption2).foregroundStyle(.secondary)
                        Text(Self.logText(row)).font(.caption)
                            .foregroundStyle(row.kind == "conflict" ? Color.orange : row.kind == "error" ? Color.red : Color.primary)
                    }
                }
                if !store.log.isEmpty {
                    Button(String(localized: "Clear log"), role: .destructive) { store.clearLog() }
                }
            } header: {
                Text(String(localized: "Log"))
            }
        }
        .navigationTitle(String(localized: "Home network sync"))
        .onAppear(perform: takePending)
        .onChange(of: store.pendingLink) { _, _ in takePending() }
    }

    static func logText(_ row: HSLogRow) -> String {
        let parts = row.detail.components(separatedBy: "|")
        switch row.kind {
        case "sync":
            let sent = parts.prefix(3).compactMap { Int($0) }.reduce(0, +)
            let received = parts.dropFirst(3).compactMap { Int($0) }.reduce(0, +)
            return String(localized: "Synced: \(sent) sent, \(received) received")
        case "error":
            switch row.detail {
            case "UNREACHABLE": return String(localized: "Not reachable")
            case "BAD_KEY", "REJECTED": return String(localized: "Rejected (pair the device again)")
            default: return String(localized: "Failed")
            }
        case "conflict":
            let kind = parts.first ?? ""
            let resolution = parts.count > 1 ? parts[1] : ""
            let name = kind == "like" ? songTitle(parts.count > 2 ? parts[2] : "") : parts.dropFirst(3).joined(separator: "|")
            if kind == "playlist" && resolution == "kept" {
                return String(localized: "Conflict “\(name)”: deleted on one device, changed on the other – playlist kept")
            }
            if kind == "playlist" { return String(localized: "Conflict “\(name)”: changed on both devices – merged, all songs kept") }
            if resolution == "liked" { return String(localized: "Conflict for “\(name)”: liked and unliked at once – newer change (like) wins") }
            return String(localized: "Conflict for “\(name)”: liked and unliked at once – newer change (unlike) wins")
        default:
            return row.detail
        }
    }

    private static func songTitle(_ id: String) -> String {
        (try? DatabaseService.shared.dbPool.read { db in
            try String.fetchOne(db, sql: "SELECT title FROM song WHERE id = ?", arguments: [id])
        }) ?? id
    }

    private func subtitle(_ peer: HSPeer) -> String {
        var parts: [String] = []
        if let last = peer.lastSync {
            let date = Date(timeIntervalSince1970: TimeInterval(last) / 1000)
            parts.append(String(localized: "Last sync: \(date.formatted(date: .abbreviated, time: .shortened))"))
        } else {
            parts.append(String(localized: "Not synced yet"))
        }
        if store.unreachable.contains(peer.id) { parts.append(String(localized: "not reachable")) }
        return parts.joined(separator: " · ")
    }

    private func takePending() {
        if let pending = store.pendingLink {
            link = pending
            store.pendingLink = nil
        }
    }

    @ViewBuilder private var problemRow: some View {
        if let problem = store.problem {
            Text(Self.text(problem)).foregroundStyle(.red).font(.footnote)
        }
    }

    static func chunked(_ code: String) -> String {
        stride(from: 0, to: code.count, by: 4).map { i -> String in
            let start = code.index(code.startIndex, offsetBy: i)
            return String(code[start..<(code.index(start, offsetBy: 4, limitedBy: code.endIndex) ?? code.endIndex)])
        }.joined(separator: "-")
    }

    static func qr(_ text: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage?.transformed(by: CGAffineTransform(scaleX: 8, y: 8)),
              let cg = CIContext().createCGImage(output, from: output.extent) else { return nil }
        return UIImage(cgImage: cg)
    }

    static func text(_ problem: HomeSyncStore.Problem) -> String {
        switch problem {
        case .unreachable: return String(localized: "The device is not reachable. Is Resona open there and are both devices in the same network?")
        case .badKey: return String(localized: "The code is wrong or expired. Show a new code on the other device.")
        case .rejected: return String(localized: "The device rejected the request.")
        case .protocolError: return String(localized: "The answer could not be read. Update Resona on both devices.")
        case .input: return String(localized: "Enter the link, or the address and the 12-character code.")
        case .other: return String(localized: "Sync failed.")
        }
    }
}

/// Opens the sync screen for a scanned pairing link; starts/stops answering with the app.
struct HomeSyncLinkHandler: ViewModifier {
    @ObservedObject private var store = HomeSyncStore.shared
    @Environment(\.scenePhase) private var scenePhase

    func body(content: Content) -> some View {
        content
            .onOpenURL { store.handle(url: $0) }
            .onAppear { store.onActive() }
            .onChange(of: scenePhase) { _, phase in
                switch phase {
                case .active: store.onActive()
                case .background: store.onBackground()
                default: break
                }
            }
            .sheet(isPresented: $store.showSheet) {
                NavigationStack {
                    HomeSyncView()
                        .toolbar {
                            ToolbarItem(placement: .confirmationAction) {
                                Button(String(localized: "Done")) { store.showSheet = false }
                            }
                        }
                }
            }
    }
}
