//
//  HomeSyncView.swift
//  Resona
//
//  Round 19 point 4: Settings › Content › Home network sync. Pairs with Resona Desktop (QR code
//  scanned with the camera opens resona-sync://…, or address + code typed here) and syncs plays,
//  skips, likes and own playlists. Syncs on app start (at most every 15 minutes) and by button.
//  Twin of HomeSync.kt / HomeSyncScreen.kt. Logs only counts, never titles.
//

import Combine
import GRDB
import SwiftUI
import UIKit

@MainActor
final class HomeSyncStore: ObservableObject {
    static let shared = HomeSyncStore()

    enum Problem: Equatable { case unreachable, badKey, rejected, protocolError, other }

    struct Hub: Equatable {
        var id: String
        var name: String
        var host: String
        var port: Int
    }

    @Published private(set) var hub: Hub?
    @Published private(set) var busy = false
    @Published private(set) var lastSyncAt: Date?
    @Published private(set) var lastSent: SyncCounts?
    @Published private(set) var lastReceived: SyncCounts?
    @Published private(set) var problem: Problem?
    /// Pairing link from a scanned QR code (onOpenURL); the view fills it in.
    @Published var pendingLink: String?
    @Published var showSheet = false

    private let defaults = UserDefaults.standard
    private let prefix = "resona.homeSync."

    private init() {
        if let id = defaults.string(forKey: prefix + "hubId") {
            hub = Hub(id: id, name: defaults.string(forKey: prefix + "hubName") ?? "",
                      host: defaults.string(forKey: prefix + "host") ?? "", port: defaults.integer(forKey: prefix + "port"))
        }
        let last = defaults.double(forKey: prefix + "lastSync")
        lastSyncAt = last > 0 ? Date(timeIntervalSince1970: last) : nil
    }

    var device: SyncDeviceInfo {
        let id: String
        if let stored = defaults.string(forKey: prefix + "deviceId") {
            id = stored
        } else {
            id = "ipad-" + UUID().uuidString.prefix(13).lowercased()
            defaults.set(id, forKey: prefix + "deviceId")
        }
        return SyncDeviceInfo(id: id, name: UIDevice.current.name, platform: "ipad")
    }

    private static func problem(_ error: Error) -> Problem {
        switch error as? SyncClientError {
        case .unreachable: return .unreachable
        case .badKey: return .badKey
        case .rejected: return .rejected
        case .protocolError: return .protocolError
        case nil: return .other
        }
    }

    // Keychain would be nicer; the key only opens the home network hub and lives in the app sandbox.
    private var key: Data? {
        defaults.string(forKey: prefix + "key").flatMap { Data(base64Encoded: $0) }
    }

    func handle(url: URL) {
        guard url.scheme == "resona-sync" else { return }
        pendingLink = url.absoluteString
        showSheet = true
    }

    func pair(_ link: SyncPairingLink) async {
        guard !busy else { return }
        busy = true
        problem = nil
        let me = device
        do {
            var hubId = link.hubId
            if hubId.isEmpty { hubId = try await SyncClient.info(host: link.host, port: link.port).id }
            let code = link.code
            let id = hubId
            let key = try await Task.detached { try SyncCrypto.deriveKey(code: code, hubDeviceId: id) }.value
            let info = try await SyncClient(host: link.host, port: link.port, key: key, deviceId: me.id).hello(me)
            defaults.set(info.id, forKey: prefix + "hubId")
            defaults.set(info.name, forKey: prefix + "hubName")
            defaults.set(link.host, forKey: prefix + "host")
            defaults.set(link.port, forKey: prefix + "port")
            defaults.set(key.base64EncodedString(), forKey: prefix + "key")
            defaults.set(0, forKey: prefix + "hubCursor")
            defaults.set(0, forKey: prefix + "localCursor")
            hub = Hub(id: info.id, name: info.name, host: link.host, port: link.port)
            Log.sync.info("home sync paired")
            busy = false
            await syncNow()
        } catch {
            Log.sync.error("home sync pairing failed: \(String(describing: Self.problem(error)))")
            problem = Self.problem(error)
            busy = false
        }
    }

    func syncIfDue() {
        guard hub != nil, !busy else { return }
        if let last = lastSyncAt, Date().timeIntervalSince(last) < 15 * 60 { return }
        Task { await syncNow() }
    }

    func syncNow() async {
        guard let hub, let key, !busy else { return }
        busy = true
        problem = nil
        let me = device
        let hubCursor = Int64(defaults.integer(forKey: prefix + "hubCursor"))
        let localCursor = Int64(defaults.integer(forKey: prefix + "localCursor"))
        let pool = DatabaseService.shared.dbPool
        let applied = IPadSyncStore.Applied()
        do {
            let now = Int64(Date().timeIntervalSince1970 * 1000)
            let (bundle, newLocal) = try await pool.write { db -> (SyncBundle, Int64) in
                let store = try IPadSyncStore(db: db, device: me)
                try store.refreshTracking(now: now)
                return try SyncEngine.outgoing(store, cursor: localCursor)
            }
            let client = SyncClient(host: hub.host, port: hub.port, key: key, deviceId: me.id)
            let response = try await client.sync(SyncRequest(device: me, since: hubCursor, bundle: bundle))
            let received = try await pool.write { db -> SyncCounts in
                try SyncEngine.apply(try IPadSyncStore(db: db, device: me, applied: applied), bundle: response.bundle)
            }
            defaults.set(Int(response.cursor), forKey: prefix + "hubCursor")
            defaults.set(Int(newLocal), forKey: prefix + "localCursor")
            let date = Date()
            defaults.set(date.timeIntervalSince1970, forKey: prefix + "lastSync")
            defaults.set(response.device.name, forKey: prefix + "hubName")
            self.hub?.name = response.device.name
            lastSyncAt = date
            lastSent = response.applied
            lastReceived = received
            Log.sync.info("home sync: sent \(response.applied.events)/\(response.applied.skips), received \(received.events)/\(received.skips)")
            await forwardLikes(applied.likes)
        } catch {
            Log.sync.error("home sync failed: \(String(describing: Self.problem(error)))")
            problem = Self.problem(error)
        }
        busy = false
    }

    /// Likes from other devices also go to YouTube, so the liked-songs mirror keeps them.
    private func forwardLikes(_ likes: [SyncLike]) async {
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

    func unpair() {
        for k in ["hubId", "hubName", "host", "port", "key", "hubCursor", "localCursor", "lastSync"] {
            defaults.removeObject(forKey: prefix + k)
        }
        hub = nil
        lastSyncAt = nil
        lastSent = nil
        lastReceived = nil
        problem = nil
    }
}

struct HomeSyncView: View {
    @ObservedObject private var store = HomeSyncStore.shared
    @State private var link = ""
    @State private var code = ""
    @State private var inputError = false
    @State private var confirmUnpair = false

    var body: some View {
        List {
            Section {
                Text(String(localized: "Resona Desktop is the hub: plays, likes and your own playlists are synced through it with all paired devices. Everything stays in your home network and is encrypted."))
                    .font(.subheadline)
            }
            if let hub = store.hub {
                Section {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(String(localized: "Paired with \(hub.name.isEmpty ? hub.host : hub.name)")).font(.headline)
                        Text(String(localized: "Address: \(hub.host):\(String(hub.port))")).font(.caption).foregroundStyle(.secondary)
                        if let last = store.lastSyncAt {
                            Text(String(localized: "Last sync: \(last.formatted(date: .abbreviated, time: .shortened))"))
                                .font(.caption).foregroundStyle(.secondary)
                        } else {
                            Text(String(localized: "Not synced yet")).font(.caption).foregroundStyle(.secondary)
                        }
                        if let sent = store.lastSent, let received = store.lastReceived {
                            Text(String(localized: "Sent \(sent.events) plays, received \(received.events) plays, \(received.likes) likes, \(received.playlists) playlists"))
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    problemRow
                    Button(store.busy ? String(localized: "Syncing…") : String(localized: "Sync now")) {
                        Task { await store.syncNow() }
                    }
                    .disabled(store.busy)
                    .accessibilityIdentifier("homeSync.now")
                    Button(String(localized: "Unpair"), role: .destructive) { confirmUnpair = true }
                        .disabled(store.busy)
                }
            } else {
                Section {
                    Text(String(localized: "On the computer open Resona › Settings › Devices on your home network › Pair a device. Scan the QR code with the camera (opens Resona) or enter the address and the code here."))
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
                    problemRow
                    Button(String(localized: "Pair")) {
                        guard let parsed = SyncPairingLink.parseInput(link, code: code) else {
                            inputError = true
                            return
                        }
                        inputError = false
                        Task { await store.pair(parsed) }
                    }
                    .disabled(store.busy)
                    if store.busy { ProgressView() }
                }
            }
        }
        .navigationTitle(String(localized: "Home network sync"))
        .onAppear(perform: takePending)
        .onChange(of: store.pendingLink) { _, _ in takePending() }
        .confirmationDialog(String(localized: "This device will no longer sync. Nothing is deleted."), isPresented: $confirmUnpair,
                            titleVisibility: .visible) {
            Button(String(localized: "Unpair"), role: .destructive) { store.unpair() }
            Button(String(localized: "Cancel"), role: .cancel) {}
        }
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

    static func text(_ problem: HomeSyncStore.Problem) -> String {
        switch problem {
        case .unreachable: return String(localized: "The computer is not reachable. Is Resona running there and are both devices in the same network?")
        case .badKey: return String(localized: "The code is wrong or expired. Start pairing again on the computer.")
        case .rejected: return String(localized: "The computer rejected the request.")
        case .protocolError: return String(localized: "The answer could not be read. Update Resona on both devices.")
        case .other: return String(localized: "Sync failed.")
        }
    }
}

/// Opens the sync screen for a scanned pairing link and syncs when the app becomes active.
struct HomeSyncLinkHandler: ViewModifier {
    @ObservedObject private var store = HomeSyncStore.shared
    @Environment(\.scenePhase) private var scenePhase

    func body(content: Content) -> some View {
        content
            .onOpenURL { store.handle(url: $0) }
            .onChange(of: scenePhase) { _, phase in
                if phase == .active { store.syncIfDue() }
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
