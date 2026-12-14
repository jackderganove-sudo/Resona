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
        let key = try SyncCrypto.deriveKey(code: "0123456789AB", hubDeviceId: "desk-1")
        XCTAssertEqual(key.map { String(format: "%02x", $0) }.joined(), Self.keyHex)
    }

    func testEventUidVector() {
        XCTAssertEqual(SyncIds.eventUid(songId: "AAAAAAAAAA1", timestampMs: 1_765_000_000_000, playedMs: 200_000), Self.eventUid)
        XCTAssertNotEqual(SyncIds.eventUid(songId: "A", timestampMs: 1, playedMs: 2), SyncIds.skipUid(songId: "A", timestampMs: 1, playedMs: 2))
    }

    /// Envelope made with Python's cryptography (nonce 00..0b), also opened by the Kotlin test.
    func testOpensFixedEnvelope() throws {
        let key = try SyncCrypto.deriveKey(code: "0123456789AB", hubDeviceId: "desk-1")
        let env = SyncEnvelope(device: "pixel", time: 5, nonce: "AAECAwQFBgcICQoL", data: "OwDxlbq4EaWrVnDO5EvWKoVMQ044")
        XCTAssertEqual(String(decoding: try SyncCrypto.open(key: key, path: "/v1/sync", envelope: env), as: UTF8.self), "hallo")
    }

    func testSealOpenAndTamper() throws {
        let key = try SyncCrypto.deriveKey(code: "0123456789AB", hubDeviceId: "desk-1")
        let env = try SyncCrypto.seal(key: key, device: "ipad", path: "/v1/sync", plaintext: Data("hallo".utf8), time: 5)
        XCTAssertEqual(try SyncCrypto.open(key: key, path: "/v1/sync", envelope: env), Data("hallo".utf8))
        XCTAssertThrowsError(try SyncCrypto.open(key: key, path: "/v1/hello", envelope: env))
        var other = env
        other.time = 6
        XCTAssertThrowsError(try SyncCrypto.open(key: key, path: "/v1/sync", envelope: other))
    }

    func testDecodesKotlinJson() throws {
        let json = #"{"device":{"id":"pixel","name":"Pixel","platform":"android","protocol":1},"since":0,"bundle":{"songs":[],"events":[],"skips":[],"likes":[{"songId":"S1","liked":true,"changedAt":5}],"playlists":[]}}"#
        let request = try SyncProtocol.decode(SyncRequest.self, from: Data(json.utf8))
        XCTAssertEqual(request.device.id, "pixel")
        XCTAssertEqual(request.bundle.likes, [SyncLike(songId: "S1", liked: true, changedAt: 5)])
        // round trip through our encoder (key order may differ, content must not)
        let again = try SyncProtocol.decode(SyncRequest.self, from: try SyncProtocol.encode(request))
        XCTAssertEqual(again, request)
        // nil fields are left out like Kotlin's explicitNulls = false
        let song = String(decoding: try SyncProtocol.encode(SyncSong(id: "A", title: "T", artists: "X")), as: UTF8.self)
        XCTAssertFalse(song.contains("album"))
    }

    func testCodeAndLink() {
        XCTAssertEqual(SyncCode.normalize("oI23-4567 89ab"), "0123456789AB")
        XCTAssertNil(SyncCode.normalize("ABC"))
        XCTAssertNil(SyncCode.normalize("UUUUUUUUUUUU"))
        let link = SyncPairingLink.parse("resona-sync://pair?h=192.168.178.20&p=47321&d=desk-1&n=Esprimo%20K%C3%BCche&c=0123456789AB")
        XCTAssertEqual(link, SyncPairingLink(host: "192.168.178.20", port: 47_321, hubId: "desk-1", hubName: "Esprimo Küche", code: "0123456789AB"))
        XCTAssertNil(SyncPairingLink.parse("resona-sync://pair?h=x&p=99999&d=a&c=0123456789AB"))
        let typed = SyncPairingLink.parseInput(" 192.168.1.20:5000 ", code: "0123-4567-89ab")
        XCTAssertEqual(typed?.port, 5000)
        XCTAssertEqual(typed?.hubId, "")
        XCTAssertEqual(SyncPairingLink.parseInput("192.168.1.20", code: "0123456789AB")?.port, SyncProtocol.defaultPort)
        XCTAssertNil(SyncPairingLink.parseInput("192.168.1.20", code: ""))
    }

    func testMergeRules() {
        let local = ["S": SyncLike(songId: "S", liked: true, changedAt: 10)]
        XCTAssertTrue(SyncMerge.winningLikes(local: local, remote: [SyncLike(songId: "S", liked: false, changedAt: 9)]).isEmpty)
        XCTAssertEqual(SyncMerge.winningLikes(local: local, remote: [SyncLike(songId: "S", liked: false, changedAt: 11)]).count, 1)
        // tie: liked wins
        XCTAssertTrue(SyncMerge.likeWins(remote: SyncLike(songId: "S", liked: true, changedAt: 10), local: SyncLike(songId: "S", liked: false, changedAt: 10)))
        let a = SyncPlaylist(id: "P", name: "A", songIds: ["1"], changedAt: 5)
        let b = SyncPlaylist(id: "P", name: "B", songIds: ["1"], changedAt: 5)
        XCTAssertTrue(SyncMerge.playlistWins(remote: b, local: a))
        XCTAssertFalse(SyncMerge.playlistWins(remote: a, local: b))
        let tracked = SyncMerge.trackLikes(stored: local, currentLiked: [:], now: 20)
        XCTAssertEqual(tracked["S"], SyncLike(songId: "S", liked: false, changedAt: 20))
    }

    func testHttpParse() throws {
        let raw = Data("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nContent-Type: application/json\r\n\r\nhallo".utf8)
        let (status, body) = try SyncSocketHTTP.parse(raw)
        XCTAssertEqual(status, 200)
        XCTAssertEqual(body, Data("hallo".utf8))
        let chunked = Data("HTTP/1.1 403 Forbidden\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nhal\r\n2\r\nlo\r\n0\r\n\r\n".utf8)
        let (s2, b2) = try SyncSocketHTTP.parse(chunked)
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
        let dev = SyncDeviceInfo(id: "ipad-test", name: "iPad", platform: "ipad")
        let played = Date(timeIntervalSince1970: 1_765_000_000.123)
        try a.write { db in
            try song("AAAAAAAAAA1", liked: true).insert(db)
            try Event(id: nil, songId: "AAAAAAAAAA1", timestamp: played, playTime: 200_000, durationMs: 200_000).insert(db)
            try PlaylistEntity(id: "P1", browseId: nil, name: "Abend", thumbnailUrl: nil, isEditable: true,
                               bookmarkedAt: Date(), remoteSongCount: 1).insert(db)
            try PlaylistSongMap(id: nil, playlistId: "P1", songId: "AAAAAAAAAA1", position: 0, setVideoId: nil).insert(db)
        }
        let (bundle, cursor) = try a.write { db -> (SyncBundle, Int64) in
            let store = try IPadSyncStore(db: db, device: dev)
            try store.refreshTracking(now: 1_000)
            return try SyncEngine.outgoing(store, cursor: 0)
        }
        XCTAssertEqual(bundle.events.count, 1)
        XCTAssertEqual(bundle.events[0].timestamp, 1_765_000_000_123)
        XCTAssertEqual(bundle.events[0].uid, SyncIds.eventUid(songId: "AAAAAAAAAA1", timestampMs: 1_765_000_000_123, playedMs: 200_000))
        XCTAssertEqual(bundle.likes.map(\.songId), ["AAAAAAAAAA1"])
        XCTAssertEqual(bundle.playlists.map(\.songIds), [["AAAAAAAAAA1"]])
        XCTAssertEqual(cursor >> 32, 1)

        let counts = try b.write { db in try SyncEngine.apply(try IPadSyncStore(db: db, device: dev), bundle: bundle) }
        XCTAssertEqual(counts, SyncCounts(events: 1, skips: 0, likes: 1, playlists: 1))
        let again = try b.write { db in try SyncEngine.apply(try IPadSyncStore(db: db, device: dev), bundle: bundle) }
        XCTAssertEqual(again.events, 0, "same play is not added twice")
        try b.read { db in
            XCTAssertEqual(try Bool.fetchOne(db, sql: "SELECT liked FROM song WHERE id = 'AAAAAAAAAA1'"), true)
            XCTAssertEqual(try String.fetchAll(db, sql: "SELECT song_id FROM playlist_song_map WHERE playlist_id = 'P1'"), ["AAAAAAAAAA1"])
            let ts = try Date.fetchOne(db, sql: "SELECT timestamp FROM event")
            XCTAssertEqual(ts.map(IPadSyncStore.ms), 1_765_000_000_123)
        }
        // b sends nothing new back for that play (same uid on the hub), and tracking keeps b's like
        let (back, _) = try b.write { db -> (SyncBundle, Int64) in
            let store = try IPadSyncStore(db: db, device: dev)
            try store.refreshTracking(now: 2_000)
            return try SyncEngine.outgoing(store, cursor: 0)
        }
        XCTAssertEqual(back.events.first?.uid, bundle.events[0].uid)
        XCTAssertEqual(back.likes, bundle.likes)
    }
}
