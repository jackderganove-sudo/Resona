//
//  HomeSyncTests.swift
//  ResonaTests
//
//  Round 19 point 4: home network sync. Same vectors as SyncProtocolTest.kt (Resona-Android
//  :sync): key derivation, event uid, a fixed AES-GCM envelope and the request JSON, so the
//  iPad and the desktop hub understand each other. Plus the GRDB store between two databases.
//

import GRDB
import XCTest
@testable import Trop

final class HomeSyncTests: XCTestCase {
    static let keyHex = "627808a0298e3ac338a5395599ec347174268881b96478610b101bf64404f76c"
    static let eventUid = "d3f6f4a6873bc269af3006621adadf85"

    func testKeyDerivationVector() throws {
        let key = try HSCrypto.deriveKey(code: "0123456789AB", hubDeviceId: "desk-1")
        XCTAssertEqual(key.map { String(format: "%02x", $0) }.joined(), Self.keyHex)
    }

    func testEventUidVector() {
        XCTAssertEqual(HSIds.eventUid(songId: "AAAAAAAAAA1", timestampMs: 1_765_000_000_000, playedMs: 200_000), Self.eventUid)
        XCTAssertNotEqual(HSIds.eventUid(songId: "A", timestampMs: 1, playedMs: 2), HSIds.skipUid(songId: "A", timestampMs: 1, playedMs: 2))
    }

    /// Envelope made with Python's cryptography (nonce 00..0b), also opened by the Kotlin test.
    func testOpensFixedEnvelope() throws {
        let key = try HSCrypto.deriveKey(code: "0123456789AB", hubDeviceId: "desk-1")
        let env = HSEnvelope(device: "pixel", time: 5, nonce: "AAECAwQFBgcICQoL", data: "OwDxlbq4EaWrVnDO5EvWKoVMQ044")
        XCTAssertEqual(String(decoding: try HSCrypto.open(key: key, path: "/v1/sync", envelope: env), as: UTF8.self), "hallo")
    }

    func testSealOpenAndTamper() throws {
        let key = try HSCrypto.deriveKey(code: "0123456789AB", hubDeviceId: "desk-1")
        let env = try HSCrypto.seal(key: key, device: "ipad", path: "/v1/sync", plaintext: Data("hallo".utf8), time: 5)
        XCTAssertEqual(try HSCrypto.open(key: key, path: "/v1/sync", envelope: env), Data("hallo".utf8))
        XCTAssertThrowsError(try HSCrypto.open(key: key, path: "/v1/hello", envelope: env))
        var other = env
        other.time = 6
        XCTAssertThrowsError(try HSCrypto.open(key: key, path: "/v1/sync", envelope: other))
    }

    func testDecodesKotlinJson() throws {
        let json = #"{"device":{"id":"pixel","name":"Pixel","platform":"android","protocol":1},"since":0,"bundle":{"songs":[],"events":[],"skips":[],"likes":[{"songId":"S1","liked":true,"changedAt":5}],"playlists":[]}}"#
        let request = try HSProtocol.decode(HSRequest.self, from: Data(json.utf8))
        XCTAssertEqual(request.device.id, "pixel")
        XCTAssertEqual(request.bundle.likes, [HSLike(songId: "S1", liked: true, changedAt: 5)])
        // round trip through our encoder (key order may differ, content must not)
        let again = try HSProtocol.decode(HSRequest.self, from: try HSProtocol.encode(request))
        XCTAssertEqual(again, request)
        // nil fields are left out like Kotlin's explicitNulls = false
        let song = String(decoding: try HSProtocol.encode(HSSong(id: "A", title: "T", artists: "X")), as: UTF8.self)
        XCTAssertFalse(song.contains("album"))
    }

    func testCodeAndLink() {
        XCTAssertEqual(HSCode.normalize("oI23-4567 89ab"), "0123456789AB")
        XCTAssertNil(HSCode.normalize("ABC"))
        XCTAssertNil(HSCode.normalize("UUUUUUUUUUUU"))
        let link = HSPairingLink.parse("resona-sync://pair?h=192.168.178.20&p=47321&d=desk-1&n=Esprimo%20K%C3%BCche&c=0123456789AB")
        XCTAssertEqual(link, HSPairingLink(host: "192.168.178.20", port: 47_321, hubId: "desk-1", hubName: "Esprimo Küche", code: "0123456789AB"))
        XCTAssertNil(HSPairingLink.parse("resona-sync://pair?h=x&p=99999&d=a&c=0123456789AB"))
        let typed = HSPairingLink.parseInput(" 192.168.1.20:5000 ", code: "0123-4567-89ab")
        XCTAssertEqual(typed?.port, 5000)
        XCTAssertEqual(typed?.hubId, "")
        XCTAssertEqual(HSPairingLink.parseInput("192.168.1.20", code: "0123456789AB")?.port, HSProtocol.defaultPort)
        XCTAssertNil(HSPairingLink.parseInput("192.168.1.20", code: ""))
    }

    /// Same vectors as SyncConflictVectorTest.kt: concurrent edits are merged identically.
    func testConcurrentPlaylistMergeVectors() {
        let l = HSPlaylist(id: "P", name: "Abendrunde", songIds: ["S1", "S2", "S3"], changedAt: 200)
        let r = HSPlaylist(id: "P", name: "Abendrunde", songIds: ["S4", "S1", "S2"], changedAt: 210)
        let res = HSMerge.resolvePlaylists(local: ["P": l], remote: [r], since: 100)
        XCTAssertEqual(res.apply, [HSPlaylist(id: "P", name: "Abendrunde", songIds: ["S4", "S1", "S2", "S3"], changedAt: 211)])
        XCTAssertEqual(res.conflicts, [HSConflict(kind: "playlist", id: "P", name: "Abendrunde", resolution: "merged")])
        // symmetric: the other device ends up with the same playlist
        XCTAssertEqual(HSMerge.resolvePlaylists(local: ["P": r], remote: [l], since: 100).apply, res.apply)
        // not concurrent (local unchanged since the last sync): plain last-writer-wins
        XCTAssertEqual(HSMerge.resolvePlaylists(local: ["P": l], remote: [r], since: 205).apply, [r])
        // delete against edit: the playlist stays with the edit
        let deleted = HSPlaylist(id: "P", name: "Abendrunde", songIds: ["S1"], changedAt: 220, deleted: true)
        let kept = HSMerge.resolvePlaylists(local: ["P": deleted], remote: [r], since: 100)
        XCTAssertEqual(kept.apply, [HSPlaylist(id: "P", name: "Abendrunde", songIds: ["S4", "S1", "S2"], changedAt: 221)])
        XCTAssertEqual(kept.conflicts.map(\.resolution), ["kept"])
        // delete without a concurrent edit is transferred
        XCTAssertEqual(HSMerge.resolvePlaylists(local: ["P": l], remote: [deleted], since: 205).apply, [deleted])
        // like conflict is logged where the own change lost
        let likes = HSMerge.resolveLikes(local: ["S": HSLike(songId: "S", liked: false, changedAt: 150)],
                                         remote: [HSLike(songId: "S", liked: true, changedAt: 160)], since: 100)
        XCTAssertEqual(likes.apply.count, 1)
        XCTAssertEqual(likes.conflicts.map(\.resolution), ["liked"])
        XCTAssertTrue(HSMerge.resolveLikes(local: ["S": HSLike(songId: "S", liked: true, changedAt: 160)],
                                           remote: [HSLike(songId: "S", liked: false, changedAt: 150)], since: 100).conflicts.isEmpty)
    }

    func testHomeNetworkOnly() throws {
        for h in ["10.0.0.2", "172.16.5.1", "192.168.178.20", "169.254.1.1", "127.0.0.1", "fd12::1", "fe80::1%en0", "::1", "::ffff:192.168.1.4", "[fd00::5]"] {
            XCTAssertTrue(HSNet.isLocal(h), h)
        }
        for h in ["100.100.1.1", "1.1.1.1", "8.8.8.8", "2001:4860::8888", "::ffff:8.8.8.8", "example.org", "300.1.1.1"] {
            XCTAssertFalse(HSNet.isLocal(h), h)
        }
        XCTAssertTrue(HSNet.isLocalTarget("esprimo.local"))
        XCTAssertFalse(HSNet.isLocalTarget("example.org"))
        // older devices send counts without "conflicts"
        let counts = try HSProtocol.decode(HSCounts.self, from: Data(#"{"events":1,"skips":0,"likes":2,"playlists":0}"#.utf8))
        XCTAssertEqual(counts, HSCounts(events: 1, likes: 2))
    }

    func testLogKeepsNewestFirst() {
        let defaults = UserDefaults(suiteName: "hs-log-test-\(UUID().uuidString)")!
        let log = HSLog(defaults: defaults, key: "log")
        log.add(peer: "Pixel", kind: "sync", detail: "1|0|0|2|0|0", time: 1)
        log.addConflicts(peer: "Pixel", [HSConflict(kind: "playlist", id: "P", name: "Abendrunde", resolution: "merged")])
        XCTAssertEqual(log.rows.map(\.kind), ["conflict", "sync"])
        XCTAssertEqual(log.rows.first?.detail, "playlist|merged|P|Abendrunde")
        log.clear()
        XCTAssertTrue(log.rows.isEmpty)
    }

    func testMergeRules() {
        let local = ["S": HSLike(songId: "S", liked: true, changedAt: 10)]
        XCTAssertTrue(HSMerge.winningLikes(local: local, remote: [HSLike(songId: "S", liked: false, changedAt: 9)]).isEmpty)
        XCTAssertEqual(HSMerge.winningLikes(local: local, remote: [HSLike(songId: "S", liked: false, changedAt: 11)]).count, 1)
        // tie: liked wins
        XCTAssertTrue(HSMerge.likeWins(remote: HSLike(songId: "S", liked: true, changedAt: 10), local: HSLike(songId: "S", liked: false, changedAt: 10)))
        let a = HSPlaylist(id: "P", name: "A", songIds: ["1"], changedAt: 5)
        let b = HSPlaylist(id: "P", name: "B", songIds: ["1"], changedAt: 5)
        XCTAssertTrue(HSMerge.playlistWins(remote: b, local: a))
        XCTAssertFalse(HSMerge.playlistWins(remote: a, local: b))
        let tracked = HSMerge.trackLikes(stored: local, currentLiked: [:], now: 20)
        XCTAssertEqual(tracked["S"], HSLike(songId: "S", liked: false, changedAt: 20))
    }

    func testHttpParse() throws {
        let raw = Data("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nContent-Type: application/json\r\n\r\nhallo".utf8)
        let (status, body) = try HSSocketHTTP.parse(raw)
        XCTAssertEqual(status, 200)
        XCTAssertEqual(body, Data("hallo".utf8))
        let chunked = Data("HTTP/1.1 403 Forbidden\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nhal\r\n2\r\nlo\r\n0\r\n\r\n".utf8)
        let (s2, b2) = try HSSocketHTTP.parse(chunked)
        XCTAssertEqual(s2, 403)
        XCTAssertEqual(b2, Data("hallo".utf8))
    }

    // MARK: GRDB store between two iPad databases (the hub's role is played by the engine directly)

    private func makeDB() throws -> DatabaseQueue {
        let queue = try DatabaseQueue()
        var migrator = DatabaseMigrator()
        migrator.registerMigration("v1", migrate: DatabaseMigrations.v1)
        migrator.registerMigration("v2", migrate: DatabaseMigrations.v2)
        migrator.registerMigration("v3", migrate: DatabaseMigrations.v3)
        migrator.registerMigration("v4", migrate: DatabaseMigrations.v4)
        migrator.registerMigration("v5", migrate: DatabaseMigrations.v5)
        migrator.registerMigration("v6", migrate: DatabaseMigrations.v6)
        migrator.registerMigration("v7", migrate: DatabaseMigrations.v7)
        migrator.registerMigration("v8", migrate: DatabaseMigrations.v8)
        migrator.registerMigration("v9", migrate: DatabaseMigrations.v9)
        try migrator.migrate(queue)
        return queue
    }

    private func song(_ id: String, liked: Bool = false) -> SongEntity {
        let now = Date()
        return SongEntity(id: id, title: "Lichtung", artistName: "Nebelwald", albumName: nil, duration: 200, thumbnailUrl: nil,
                          liked: liked, totalPlayTime: 0, inLibrary: nil, libraryAddToken: "", libraryRemoveToken: "",
                          isEpisode: false, isUploaded: false, isVideo: false, createDate: now, modifyDate: now)
    }

    func testStoreRoundTrip() throws {
        let a = try makeDB()
        let b = try makeDB()
        let dev = HSDevice(id: "ipad-test", name: "iPad", platform: "ipad")
        let played = Date(timeIntervalSince1970: 1_765_000_000.123)
        try a.write { db in
            try song("AAAAAAAAAA1", liked: true).insert(db)
            try Event(id: nil, songId: "AAAAAAAAAA1", timestamp: played, playTime: 200_000, durationMs: 200_000).insert(db)
            try PlaylistEntity(id: "P1", browseId: nil, name: "Abend", thumbnailUrl: nil, isEditable: true,
                               bookmarkedAt: Date(), remoteSongCount: 1).insert(db)
            try PlaylistSongMap(id: nil, playlistId: "P1", songId: "AAAAAAAAAA1", position: 0, setVideoId: nil).insert(db)
        }
        let (bundle, cursor) = try a.write { db -> (HSBundle, Int64) in
            let store = try HSLibraryStore(db: db, device: dev)
            try store.refreshTracking(now: 1_000)
            return try HSEngine.outgoing(store, cursor: 0)
        }
        XCTAssertEqual(bundle.events.count, 1)
        XCTAssertEqual(bundle.events[0].timestamp, 1_765_000_000_123)
        XCTAssertEqual(bundle.events[0].uid, HSIds.eventUid(songId: "AAAAAAAAAA1", timestampMs: 1_765_000_000_123, playedMs: 200_000))
        XCTAssertEqual(bundle.likes.map(\.songId), ["AAAAAAAAAA1"])
        XCTAssertEqual(bundle.playlists.map(\.songIds), [["AAAAAAAAAA1"]])
        XCTAssertEqual(cursor >> 32, 1)

        let counts = try b.write { db in try HSEngine.apply(try HSLibraryStore(db: db, device: dev), bundle: bundle) }
        XCTAssertEqual(counts, HSCounts(events: 1, skips: 0, likes: 1, playlists: 1))
        let again = try b.write { db in try HSEngine.apply(try HSLibraryStore(db: db, device: dev), bundle: bundle) }
        XCTAssertEqual(again.events, 0, "same play is not added twice")
        try b.read { db in
            XCTAssertEqual(try Bool.fetchOne(db, sql: "SELECT liked FROM song WHERE id = 'AAAAAAAAAA1'"), true)
            XCTAssertEqual(try String.fetchAll(db, sql: "SELECT song_id FROM playlist_song_map WHERE playlist_id = 'P1'"), ["AAAAAAAAAA1"])
            let ts = try Date.fetchOne(db, sql: "SELECT timestamp FROM event")
            XCTAssertEqual(ts.map(HSLibraryStore.ms), 1_765_000_000_123)
        }
        // b sends nothing new back for that play (same uid on the hub), and tracking keeps b's like
        let (back, _) = try b.write { db -> (HSBundle, Int64) in
            let store = try HSLibraryStore(db: db, device: dev)
            try store.refreshTracking(now: 2_000)
            return try HSEngine.outgoing(store, cursor: 0)
        }
        XCTAssertEqual(back.events.first?.uid, bundle.events[0].uid)
        XCTAssertEqual(back.likes, bundle.likes)
    }

    // MARK: two iPads as equal peers over loopback (every device with every other)

    private final class QueueProvider: HSStoreProvider, @unchecked Sendable {
        let queue: DatabaseQueue
        let device: HSDevice
        init(queue: DatabaseQueue, device: HSDevice) {
            self.queue = queue
            self.device = device
        }
        func write<T>(_ body: (HSStore) throws -> T) throws -> T {
            try queue.write { db in try body(try HSLibraryStore(db: db, device: device)) }
        }
    }

    func testTwoNodesPairAndSyncOverLoopback() async throws {
        let dbA = try makeDB()
        let dbB = try makeDB()
        try await dbA.write { db in
            try self.song("AAAAAAAAAA1").insert(db)
            try Event(id: nil, songId: "AAAAAAAAAA1", timestamp: Date(timeIntervalSince1970: 1_765_000_000), playTime: 200_000).insert(db)
        }
        try await dbB.write { db in
            try self.song("AAAAAAAAAA2", liked: true).insert(db)
        }
        let suite = UserDefaults(suiteName: "HomeSyncTests-\(UUID().uuidString)")!
        let devA = HSDevice(id: "ipad-a", name: "A", platform: "ipad")
        let devB = HSDevice(id: "ipad-b", name: "B", platform: "ipad")
        let a = HSNode(device: { devA }, provider: QueueProvider(queue: dbA, device: devA), peers: HSPeerStore(defaults: suite, key: "a"))
        let b = HSNode(device: { devB }, provider: QueueProvider(queue: dbB, device: devB), peers: HSPeerStore(defaults: suite, key: "b"))
        let serverA = HSServer { path, body, host in a.serve(path: path, body: body, remoteHost: host) }
        let port = serverA.start(preferredPort: 0)
        XCTAssertGreaterThan(port, 0)
        defer { serverA.stop() }

        let pairing = try a.startPairing()
        let link = HSPairingLink(host: "127.0.0.1", port: port, hubId: "", hubName: "", code: pairing.code)
        let peer = try await b.pair(link)
        XCTAssertEqual(peer.id, "ipad-a")
        XCTAssertNil(a.pairing, "code is used up")
        XCTAssertEqual(a.peers.peers.map(\.id), ["ipad-b"])

        let outcome = try await b.syncWith(peer)
        XCTAssertEqual(outcome.received.events, 1)
        XCTAssertEqual(outcome.sent.likes, 1)
        try await dbA.read { db in
            XCTAssertEqual(try Bool.fetchOne(db, sql: "SELECT liked FROM song WHERE id = 'AAAAAAAAAA2'"), true)
        }
        try await dbB.read { db in
            XCTAssertEqual(try Int.fetchOne(db, sql: "SELECT COUNT(*) FROM event"), 1)
        }
        // second round: nothing doubles
        let again = try await b.syncWith(b.peers.peer("ipad-a")!)
        XCTAssertEqual(again.received.events, 0)
        XCTAssertEqual(again.sent.events, 0)
    }
}
