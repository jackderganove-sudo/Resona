//
//  AMLLMatchingTests.swift
//  ResonaTests
//
//  AMLL TTML DB matching (round 15). Only invented titles, artists and
//  placeholder text; same cases as Android's AmllMatchingTest.kt.
//

import XCTest
@testable import Trop

final class AMLLMatchingTests: XCTestCase {
    private let index = [
        #"{"metadata":[["musicName",["Paper Lanterns","Kami no Chouchin"]],["artists",["Mira Vale"]],["album",["Night Market"]],["ncmMusicId",["101"]],["isrc",["XXA000000001"]],["ttmlAuthorGithubLogin",["placeholder-author"]]],"rawLyricFile":"1700000000000-1-aaaa.ttml"}"#,
        #"{"metadata":[["musicName",["Paper Lanterns"]],["artists",["Mira Vale"]],["ncmMusicId",["101"]]],"rawLyricFile":"1600000000000-1-bbbb.ttml"}"#,
        #"{"metadata":[["musicName",["Paper Lanterns (Live)"]],["artists",["Mira Vale"]],["ncmMusicId",["102"]]],"rawLyricFile":"1700000000001-1-cccc.ttml"}"#,
        #"{"metadata":[["musicName",["River Of Glass"]],["artists",["Tomo Reed","Ana Quill"]],["spotifyId",["sp000000000000000000ab"]]],"rawLyricFile":"1700000000002-1-dddd.ttml"}"#,
        "not json",
        #"{"metadata":[["artists",["Nobody"]]],"rawLyricFile":"1700000000003-1-eeee.ttml"}"#,
    ].joined(separator: "\n")

    private var entries: [AMLLEntry] { AMLLMatching.parseIndex(index) }

    // Invented placeholder text, AMLL layout (syllable spans, translation span, body length).
    private let syllableTTML =
        #"<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" xmlns:amll="http://www.example.com/ns/amll" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" itunes:timing="Word"><head><metadata><ttm:agent type="person" xml:id="v1"/><amll:meta key="musicName" value="Paper Lanterns"/></metadata></head>"# +
        #"<body dur="0:30.000"><div begin="1.000" end="9.000">"# +
        #"<p begin="1.000" end="4.000" ttm:agent="v1"><span begin="1.000" end="1.300">lan</span><span begin="1.300" end="1.700">tern</span> <span begin="1.700" end="2.100">li</span><span begin="2.100" end="4.000">ght</span><span ttm:role="x-translation" xml:lang="de">Laternenlicht</span></p>"# +
        #"<p begin="5.000" end="9.000" ttm:agent="v1"><span begin="5.000" end="5.400">fol</span><span begin="5.400" end="6.000">low</span> <span begin="6.000" end="6.500">ri</span><span begin="6.500" end="9.000">ver</span></p>"# +
        #"</div></body></tt>"#

    private let wordTTML =
        #"<tt xmlns="http://www.w3.org/ns/ttml"><body><div>"# +
        #"<p begin="1.000" end="4.000"><span begin="1.000" end="1.700">lantern</span> <span begin="1.700" end="4.000">light</span></p>"# +
        #"<p begin="5.000" end="9.000"><span begin="5.000" end="6.000">follow</span> <span begin="6.000" end="9.000">river</span></p>"# +
        #"</div></body></tt>"#

    func testParsesIndexAndSkipsBrokenLines() {
        XCTAssertEqual(entries.count, 4)
        XCTAssertEqual(entries[0].titles, ["Paper Lanterns", "Kami no Chouchin"])
        XCTAssertEqual(entries[0].ids["isrc"], ["XXA000000001"])
        XCTAssertEqual(entries[0].author, "placeholder-author")
        XCTAssertNil(entries[1].author)
    }

    func testExactTitleAndArtistMatchNewestFileFirst() {
        let result = AMLLMatching.match(entries, AMLLQuery(title: "Paper Lanterns", artist: "Mira Vale"))
        XCTAssertEqual(result.map(\.file), ["1700000000000-1-aaaa.ttml"])
    }

    func testAlternativeTitleAndFeaturingMatch() {
        XCTAssertEqual(AMLLMatching.match(entries, AMLLQuery(title: "Kami no Chouchin", artist: "Mira Vale")).count, 1)
        let feat = AMLLMatching.match(entries, AMLLQuery(title: "Paper Lanterns (feat. Someone Else)", artist: "Mira Vale & Someone Else"))
        XCTAssertEqual(feat.first?.file, "1700000000000-1-aaaa.ttml")
        XCTAssertEqual(AMLLMatching.match(entries, AMLLQuery(title: "River of Glass", artist: "Ana Quill")).count, 1)
    }

    func testVersionWordsMustAgree() {
        let live = AMLLMatching.match(entries, AMLLQuery(title: "Paper Lanterns (Live)", artist: "Mira Vale"))
        XCTAssertEqual(live.map(\.file), ["1700000000001-1-cccc.ttml"])
        XCTAssertTrue(AMLLMatching.match(entries, AMLLQuery(title: "Paper Lanterns (Slowed + Reverb)", artist: "Mira Vale")).isEmpty)
        XCTAssertTrue(AMLLMatching.match(entries, AMLLQuery(title: "Paper Lanterns - Radio Edit", artist: "Mira Vale")).isEmpty)
    }

    func testWrongArtistDoesNotMatchButPlatformIdDoes() {
        XCTAssertTrue(AMLLMatching.match(entries, AMLLQuery(title: "Paper Lanterns", artist: "Other Band")).isEmpty)
        let byIsrc = AMLLMatching.match(entries, AMLLQuery(title: "Unknown Title", artist: "Other Band", isrc: "xxa000000001"))
        XCTAssertEqual(byIsrc.map(\.file), ["1700000000000-1-aaaa.ttml"])
        let bySpotify = AMLLMatching.match(entries, AMLLQuery(title: "", artist: "", spotifyId: "sp000000000000000000ab"))
        XCTAssertEqual(bySpotify.map(\.file), ["1700000000002-1-dddd.ttml"])
    }

    func testParsesTimes() {
        XCTAssertEqual(AMLLMatching.parseTime("4:15.290")!, 255.29, accuracy: 1e-6)
        XCTAssertEqual(AMLLMatching.parseTime("1:02:03.5")!, 3723.5, accuracy: 1e-6)
        XCTAssertEqual(AMLLMatching.parseTime("12.5s")!, 12.5, accuracy: 1e-6)
        XCTAssertNil(AMLLMatching.parseTime("abc"))
    }

    func testDurationCheck() {
        XCTAssertTrue(AMLLMatching.fitsDuration(syllableTTML, duration: 30))
        XCTAssertTrue(AMLLMatching.fitsDuration(syllableTTML, duration: 0))
        // The body ends at 30 s (end of the last line, AMLL style): a longer song fits, a 25 s one not.
        XCTAssertTrue(AMLLMatching.fitsDuration(syllableTTML, duration: 45))
        XCTAssertFalse(AMLLMatching.fitsDuration(syllableTTML, duration: 25))
        let noBody = syllableTTML.replacingOccurrences(of: #" dur="0:30.000""#, with: "")
        XCTAssertFalse(AMLLMatching.fitsDuration(noBody, duration: 5))
        XCTAssertTrue(AMLLMatching.fitsDuration(noBody, duration: 20))
    }

    func testSyllableQualityDetection() {
        let syllable = TTMLLyricsParser.parse(syllableTTML)
        XCTAssertEqual(syllable.count, 2)
        XCTAssertEqual(syllable[0].text.trimmingCharacters(in: .whitespaces), "lantern light")
        XCTAssertFalse(syllable.contains { $0.text.contains("Laternenlicht") })
        XCTAssertEqual(LyricsQuality.of(syllable), .syllableSynced)
        XCTAssertEqual(LyricsQuality.of(TTMLLyricsParser.parse(wordTTML)), .wordSynced)
        XCTAssertLessThan(LyricsQuality.wordSynced, LyricsQuality.syllableSynced)
    }

    func testSyllableBeatsWordInRanking() {
        let query = LyricsQuery(title: "Paper Lanterns", artist: "Mira Vale", album: nil, duration: 30)
        let candidate = LyricsCandidate(lines: [])
        XCTAssertGreaterThan(LyricsManager.score(quality: .syllableSynced, order: 5, candidate: candidate, query: query),
                             LyricsManager.score(quality: .wordSynced, order: 0, candidate: candidate, query: query))
    }

    func testSavedProviderOrderGetsAmllFirst() {
        let merged = LyricsSettings.mergedOrder(["betterlyrics", "lrclib"])
        XCTAssertEqual(Array(merged.prefix(3)), ["amll", "betterlyrics", "lrclib"])
        XCTAssertEqual(LyricsProviderRegistry.defaultOrder.first, "amll")
        XCTAssertEqual(LyricsSettings.mergedOrder(["lrclib", "amll"]).first, "lrclib")
        XCTAssertEqual(Set(LyricsProviderRegistry.defaultOrder), Set(LyricsProviderRegistry.all.map(\.id)))
    }
}
