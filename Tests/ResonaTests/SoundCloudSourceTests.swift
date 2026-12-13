//
//  SoundCloudSourceTests.swift
//  ResonaTests
//
//  Round 17 point 4: SoundCloud parser + extractor. Fixtures are real api-v2 answers
//  recorded in CI on 13.12.2026, client_id and stream URL replaced by fakes;
//  track-snipped / track-blocked are the real track with policy SNIP / BLOCK set by hand.
//  Same cases as SoundCloudParserTest.kt in Resona-Android.
//

import XCTest
@testable import Trop

final class SoundCloudSourceTests: XCTestCase {
    private func fixture(_ name: String) throws -> Data {
        let url = try XCTUnwrap(Bundle(for: Self.self).url(forResource: name, withExtension: "json"))
        return try Data(contentsOf: url)
    }

    private let homeHTML = #"<html><script>{"runtimeConfig":{"clientId":"AbCdEfGhIjKlMnOpQrStUvWxYz012345"}}</script><script crossorigin src="https://a-v2.sndcdn.com/assets/0-test.js"></script></html>"#
    private let oldHomeHTML = #"<html><script crossorigin src="https://a-v2.sndcdn.com/assets/0-test.js"></script><script crossorigin src="https://a-v2.sndcdn.com/assets/49-test.js"></script></html>"#

    func testClientIDFromPageAndBundle() {
        XCTAssertEqual(SoundCloudParser.clientID(fromHTML: homeHTML), "AbCdEfGhIjKlMnOpQrStUvWxYz012345")
        XCTAssertNil(SoundCloudParser.clientID(fromHTML: oldHomeHTML))
        XCTAssertEqual(SoundCloudParser.scriptURLs(oldHomeHTML).first, "https://a-v2.sndcdn.com/assets/49-test.js")
        XCTAssertEqual(SoundCloudParser.clientID(fromScript: #"var e={client_id:"ZyXwVuTsRqPoNmLkJiHgFeDcBa987654"};"#),
                       "ZyXwVuTsRqPoNmLkJiHgFeDcBa987654")
    }

    func testSearchTracks() throws {
        let page = try SoundCloudParser.parseCollection(try fixture("soundcloud-search-tracks"), offset: 0, limit: 3)
        XCTAssertEqual(page.items.count, 3)
        let first = page.items[0]
        XCTAssertEqual(first.kind, .track)
        XCTAssertEqual(first.key, "80109519")
        XCTAssertTrue(first.title.hasPrefix("DJ Pulse"))
        XCTAssertNotNil(first.subtitle)
        XCTAssertNotNil(first.ownerKey)
        XCTAssertFalse(first.capabilities.canDownload)
        XCTAssertEqual(page.nextOffset, 3)
    }

    func testSearchUsers() throws {
        let forss = try SoundCloudParser.parseCollection(try fixture("soundcloud-search-users"), offset: 0, limit: 2).items[0]
        XCTAssertEqual(forss.kind, .artist)
        XCTAssertEqual(forss.key, "183")
        XCTAssertEqual(forss.title, "Forss")
        XCTAssertEqual(forss.subtitle, "Eric Quidenus-Wahlforss")
        XCTAssertTrue(forss.artworkURL?.absoluteString.contains("t500x500") ?? false)
    }

    func testTrackDetails() throws {
        let t = try SoundCloudParser.parseTrack(try fixture("soundcloud-track"))
        XCTAssertEqual(t.item.key, "293")
        XCTAssertEqual(t.item.title, "Flickermood")
        XCTAssertEqual(t.item.subtitle, "Forss")
        XCTAssertEqual(t.item.ownerKey, "183")
        XCTAssertEqual(t.item.durationSeconds, 213)
        XCTAssertEqual(t.item.tags, ["Electronic", "downtempo"])
        XCTAssertTrue(t.item.artworkURL?.absoluteString.hasSuffix("-t500x500.jpg") ?? false)
        XCTAssertEqual(t.item.webURL?.absoluteString, "https://soundcloud.com/forss/flickermood")
        XCTAssertTrue(t.item.capabilities.canDownload)
        XCTAssertTrue(t.item.capabilities.hasLyrics)
        XCTAssertFalse(t.item.capabilities.previewOnly)
        let ordered = SoundCloudParser.order(t.transcodings)
        XCTAssertEqual(ordered.map(\.preset), ["aac_160k", "aac_96k"])
        XCTAssertTrue(ordered.allSatisfy { $0.proto == .hls })
        XCTAssertNil(SoundCloudParser.failure(for: t))
    }

    func testPreviewAndBlockedTracks() throws {
        let snip = try SoundCloudParser.parseTrack(try fixture("soundcloud-track-snipped"))
        XCTAssertTrue(snip.item.capabilities.previewOnly)
        XCTAssertFalse(snip.item.capabilities.canDownload)
        XCTAssertTrue(snip.transcodings.allSatisfy(\.isPreview))
        let blocked = try SoundCloudParser.parseTrack(try fixture("soundcloud-track-blocked"))
        XCTAssertEqual(SoundCloudParser.failure(for: blocked)?.reason, .geoBlocked)
    }

    func testDownloadableAndLongSets() throws {
        XCTAssertTrue(try SoundCloudParser.parseTrack(try fixture("soundcloud-track-downloadable")).item.capabilities.canDownload)
        let long = String(data: try fixture("soundcloud-track"), encoding: .utf8)!
            .replacingOccurrences(of: #""full_duration":213890"#, with: #""full_duration":3600000"#)
        let item = try SoundCloudParser.parseTrack(Data(long.utf8)).item
        XCTAssertFalse(item.capabilities.hasLyrics)
        XCTAssertTrue(item.capabilities.isMix)
    }

    func testPlaylistWithStubs() throws {
        let body = try fixture("soundcloud-playlist")
        let info = try SoundCloudParser.parseObject(body)
        XCTAssertEqual(info.kind, .album)
        XCTAssertEqual(info.title, "Soulhack")
        let (full, missing) = try SoundCloudParser.playlistTracks(body)
        XCTAssertEqual(full.map(\.key), ["290", "291", "292", "293", "294"])
        XCTAssertEqual(missing, [295, 296, 297, 298, 299, 300])
        XCTAssertEqual(try SoundCloudParser.playlistOrder(body).count, 11)
    }

    private final class FakeHTTP: SourceHTTP, @unchecked Sendable {
        var urls: [String] = []
        let respond: (String) -> SourceHTTPResponse
        init(_ respond: @escaping (String) -> SourceHTTPResponse) { self.respond = respond }
        func get(_ url: URL, headers: [String: String]) async throws -> SourceHTTPResponse {
            urls.append(url.absoluteString)
            return respond(url.absoluteString)
        }
    }

    func testResolveStreamRenewsExpiredClientID() async throws {
        let track = try fixture("soundcloud-track"), stream = try fixture("soundcloud-stream"), home = Data(homeHTML.utf8)
        let store = MemorySourceStore()
        store.put(SoundCloudSource.storeKey, "OLDOLDOLDOLDOLDOLDOLDOLDOLDOLD12")
        let http = FakeHTTP { url in
            if url == "https://soundcloud.com/" { return SourceHTTPResponse(status: 200, body: home, headers: [:]) }
            if url.contains("client_id=OLD") { return SourceHTTPResponse(status: 401, body: Data("{}".utf8), headers: [:]) }
            if url.contains("/tracks/293?") { return SourceHTTPResponse(status: 200, body: track, headers: [:]) }
            if url.contains("/stream/hls?") { return SourceHTTPResponse(status: 200, body: stream, headers: [:]) }
            return SourceHTTPResponse(status: 404, body: Data("{}".utf8), headers: [:])
        }
        let source = SoundCloudSource(http: http, cache: SourceResponseCache(), store: store)
        let resolved = try await source.resolveStream("soundcloud:293")
        XCTAssertEqual(resolved.formats.count, 1)
        XCTAssertEqual(resolved.formats[0].proto, .hls)
        XCTAssertEqual(store.get(SoundCloudSource.storeKey), "AbCdEfGhIjKlMnOpQrStUvWxYz012345")
        XCTAssertEqual(http.urls.filter { $0 == "https://soundcloud.com/" }.count, 1)
        XCTAssertEqual(http.urls.filter { $0.contains("/stream/hls?") && $0.contains("client_id=AbCd") }.count, 1)
    }

    func testBlockedTrackFailsWithGeoReason() async throws {
        let blocked = try fixture("soundcloud-track-blocked")
        let store = MemorySourceStore()
        store.put(SoundCloudSource.storeKey, String(repeating: "x", count: 32))
        let source = SoundCloudSource(http: FakeHTTP { _ in SourceHTTPResponse(status: 200, body: blocked, headers: [:]) },
                                      cache: SourceResponseCache(), store: store)
        do {
            _ = try await source.resolveStream("293")
            XCTFail("expected failure")
        } catch let e as SourceError {
            XCTAssertEqual(e.reason, .geoBlocked)
        }
    }
}

final class SourceMergeTests: XCTestCase {
    private func sc(_ title: String, _ artist: String?, _ seconds: Int?) -> SourceItem {
        SourceItem(source: .soundcloud, kind: .track, key: String(title.hashValue), title: title, subtitle: artist,
                   durationSeconds: seconds, capabilities: .soundcloud)
    }

    func testSameSongAcrossSources() {
        let yt = SourceMerge.Known(title: "Flickermood", artists: ["Forss"], durationSeconds: 214)
        XCTAssertTrue(SourceMerge.isSame(sc("Flickermood", "Forss", 213), yt))
        XCTAssertTrue(SourceMerge.isSame(sc("Flickermood (Official Audio)", "forss", 215), yt))
        XCTAssertTrue(SourceMerge.isSame(sc("Forss - Flickermood", "Some Uploader", 214), yt))
        XCTAssertFalse(SourceMerge.isSame(sc("Flickermood", "Forss", 420), yt))
        XCTAssertFalse(SourceMerge.isSame(sc("Flickermood", "Someone Else", 214), yt))
    }

    func testMergeInterleavesAndPrefersYouTube() {
        let yt = [SourceMerge.Known(title: "Flickermood", artists: ["Forss"], durationSeconds: 214)]
        let soundcloud = [sc("Flickermood", "Forss", 213), sc("Soulhack", "Forss", 300), sc("Soulhack", "Forss", 301)]
        let mixcloud = [SourceItem(source: .mixcloud, kind: .mix, key: "/forss/live/", title: "Forss live set", subtitle: "forss", durationSeconds: 3600)]
        XCTAssertEqual(SourceMerge.mergeOthers(youtube: yt, [soundcloud, mixcloud]).map(\.title), ["Forss live set", "Soulhack"])
    }
}
