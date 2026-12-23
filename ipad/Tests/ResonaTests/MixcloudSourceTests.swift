//
//  MixcloudSourceTests.swift
//  ResonaTests
//
//  Round 17: Mixcloud parser + extractor. Fixtures are real answers recorded in CI
//  on 13.12.2026, shortened; stream URLs replaced by fakes (no audio in the repo).
//  Same cases as MixcloudParserTest.kt in Resona-Android.
//

import XCTest
@testable import Trop

final class MixcloudSourceTests: XCTestCase {
    private func fixture(_ name: String) throws -> Data {
        let url = try XCTUnwrap(Bundle(for: Self.self).url(forResource: name, withExtension: "json"))
        return try Data(contentsOf: url)
    }

    func testSearchCloudcasts() throws {
        let page = try MixcloudParser.parseList(try fixture("mixcloud-search"), offset: 0)
        XCTAssertEqual(page.items.count, 2)
        let first = page.items[0]
        XCTAssertEqual(first.kind, .mix)
        XCTAssertEqual(first.key, "/DJJazzyJeff/dj-jazzy-jeff-boiler-room/")
        XCTAssertEqual(first.title, "DJ Jazzy Jeff - Boiler Room")
        XCTAssertEqual(first.subtitle, "DJ Jazzy Jeff")
        XCTAssertEqual(first.ownerKey, "/DJJazzyJeff/")
        XCTAssertTrue(first.artworkURL?.absoluteString.contains("1024x1024") ?? false)
        XCTAssertTrue(first.tags.contains("Boiler Room"))
        XCTAssertFalse(first.capabilities.canDownload)
        XCTAssertFalse(first.capabilities.hasLyrics)
        XCTAssertEqual(page.nextOffset, 2)
    }

    func testTagListAndUserMixes() throws {
        XCTAssertTrue(try MixcloudParser.parseList(try fixture("mixcloud-tag"), offset: 0).items.allSatisfy { $0.kind == .mix })
        let mixes = try MixcloudParser.parseList(try fixture("mixcloud-cloudcasts"), offset: 0)
        XCTAssertFalse(mixes.items.isEmpty)
        XCTAssertTrue(mixes.items.allSatisfy { $0.ownerKey == "/spartacus/" })
    }

    func testUserProfile() throws {
        let u = try MixcloudParser.parseObject(try fixture("mixcloud-user"))
        XCTAssertEqual(u.kind, .artist)
        XCTAssertEqual(u.title, "Spartacus")
        XCTAssertEqual(u.subtitle, "London, United Kingdom")
    }

    func testCloudcastREST() throws {
        let c = try MixcloudParser.parseObject(try fixture("mixcloud-cloudcast"))
        XCTAssertEqual(c.kind, .mix)
        XCTAssertEqual(c.title, "Party Time")
        XCTAssertEqual(c.durationSeconds, 3361)
    }

    func testGraphQLCloudcastWithSectionsAndStreams() throws {
        let c = try MixcloudParser.parseGraphQLCloudcast(try fixture("mixcloud-graphql-cloudcast"), key: "/spartacus/party-time/")
        XCTAssertEqual(c.item.title, "Party Time")
        XCTAssertEqual(c.item.subtitle, "Spartacus")
        XCTAssertEqual(c.item.durationSeconds, 3361)
        XCTAssertEqual(c.item.sections.count, 9)
        XCTAssertEqual(c.item.sections[0], MixSection(startSeconds: 0, artist: "Jazztronik", title: "Samurai (12\" Mix)"))
        XCTAssertEqual(c.item.sections[1].startSeconds, 416)
        XCTAssertEqual(c.formats.map(\.proto), [.hls, .http, .dash])
        XCTAssertEqual(c.formats[0].url.absoluteString, "https://aod.mixcloud.com/secure/hls/test/example.m4a/index.m3u8")
        XCTAssertEqual(c.formats[1].url.absoluteString, "https://dl.mixcloud.com/secure/c/m4a/64/test/example.m4a?sig=TEST")
        XCTAssertNil(MixcloudParser.failure(for: c))
    }

    func testRestrictedAndNotFound() throws {
        let c = try MixcloudParser.parseGraphQLCloudcast(try fixture("mixcloud-graphql-restricted"), key: "/a/x/")
        XCTAssertEqual(MixcloudParser.failure(for: c)?.reason, .repeatPlayLimit)
        XCTAssertThrowsError(try MixcloudParser.parseGraphQLCloudcast(try fixture("mixcloud-graphql-notfound"), key: "/a/x/")) {
            XCTAssertEqual(($0 as? SourceError)?.reason, .notFound)
        }
    }

    func testCurrentSection() throws {
        let s = try MixcloudParser.parseGraphQLCloudcast(try fixture("mixcloud-graphql-cloudcast"), key: "/s/p/").item.sections
        XCTAssertEqual(s.index(at: 10), 0)
        XCTAssertEqual(s.index(at: 416), 1)
        XCTAssertEqual(s.index(at: 715.9), 1)
        XCTAssertEqual(s.index(at: 9999), 8)
        XCTAssertNil([MixSection]().index(at: 5))
    }

    func testKeys() throws {
        let k = try MixcloudParser.splitKey("/dj/nonstop%20nh%E1%BA%A1c/")
        XCTAssertEqual(k.user, "dj")
        XCTAssertEqual(k.slug, "nonstop nhạc")
        XCTAssertEqual(MixcloudSource.normalizeKey("https://www.mixcloud.com/dj/mix/?utm=1"), "/dj/mix/")
        XCTAssertEqual(MixcloudSource.normalizeKey("dj/mix"), "/dj/mix/")
    }

    private final class FakeHTTP: SourceHTTP, @unchecked Sendable {
        var calls = 0
        let respond: (Int, URL) -> SourceHTTPResponse
        init(_ respond: @escaping (Int, URL) -> SourceHTTPResponse) { self.respond = respond }
        func get(_ url: URL, headers: [String: String]) async throws -> SourceHTTPResponse {
            calls += 1
            return respond(calls, url)
        }
    }

    private final class TestClock: @unchecked Sendable { var now = Date(timeIntervalSince1970: 0) }

    func testRateLimitBacksOffAndCaches() async throws {
        let search = try fixture("mixcloud-search")
        let http = FakeHTTP { n, _ in
            n == 1 ? SourceHTTPResponse(status: 200, body: search, headers: [:])
                : SourceHTTPResponse(status: 403, body: Data(#"{"error":{"type":"RateLimitException","retry_after":30}}"#.utf8), headers: ["Retry-After": "30"])
        }
        let clock = TestClock()
        let src = MixcloudSource(http: http, cache: SourceResponseCache { clock.now })
        _ = try await src.search("boiler room", kind: .mix)
        _ = try await src.search("boiler room", kind: .mix) // cached
        XCTAssertEqual(http.calls, 1)
        do { _ = try await src.search("other", kind: .mix); XCTFail() } catch let e as SourceError {
            XCTAssertEqual(e.reason, .rateLimited); XCTAssertEqual(e.retryAfterSeconds, 30)
        }
        do { _ = try await src.search("third", kind: .mix); XCTFail() } catch let e as SourceError {
            XCTAssertEqual(e.reason, .rateLimited)
        }
        XCTAssertEqual(http.calls, 2, "no request during back-off")
        clock.now = clock.now.addingTimeInterval(31)
        _ = try? await src.search("fourth", kind: .mix)
        XCTAssertEqual(http.calls, 3)
    }

    func testResolveStreamDoesNotReuseDetailsCache() async throws {
        let gql = try fixture("mixcloud-graphql-cloudcast")
        let http = FakeHTTP { _, url in
            XCTAssertTrue(url.absoluteString.hasPrefix(MixcloudSource.graphQL))
            return SourceHTTPResponse(status: 200, body: gql, headers: [:])
        }
        let src = MixcloudSource(http: http)
        _ = try await src.details("/spartacus/party-time/")
        let s = try await src.resolveStream("https://www.mixcloud.com/spartacus/party-time/")
        XCTAssertEqual(http.calls, 2)
        XCTAssertEqual(s.chunkSizeBytes, 5 * 1024 * 1024)
        XCTAssertTrue(s.headers["User-Agent"]?.contains("Mozilla") ?? false)
    }
}
