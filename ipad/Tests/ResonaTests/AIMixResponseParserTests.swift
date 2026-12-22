//
//  AIMixResponseParserTests.swift
//  ResonaTests
//
//  Answer shapes for the AI mixes (round 13), the same 8 cases as
//  Resona-Android's AiMixResponseParserTest. Song and artist names are made up.
//

import XCTest
@testable import Trop

final class AIMixResponseParserTests: XCTestCase {
    private let clean =
        #"{"mixes":[{"title":"Neon Harbor Mix","description":"Night drive","songs":[3,1],"# +
        #""recommendations":[{"title":"Paper Lanterns","artist":"The Velvet Tides"}]},"# +
        #"{"title":"Morning Moss Mix","description":"Soft","songs":[2],"recommendations":[]}]}"#

    func testCleanJson() {
        let mixes = AIMixResponseParser.parse(clean)
        XCTAssertEqual(mixes.count, 2)
        XCTAssertEqual(mixes[0].title, "Neon Harbor Mix")
        XCTAssertEqual(mixes[0].tracks.map(\.candidateNumber), [3, 1, nil])
        XCTAssertEqual(mixes[0].tracks[2], ParsedMixTrack(title: "Paper Lanterns", artist: "The Velvet Tides"))
        XCTAssertEqual(mixes[1].tracks.map(\.candidateNumber), [2])
    }

    func testMarkdownCodeBlockWithText() {
        let answer = "Here are your mixes:\n\n```json\n\(clean)\n```\nEnjoy!"
        XCTAssertEqual(AIMixResponseParser.parse(answer).count, 2)
    }

    func testReasoningBlockBeforeTheAnswer() {
        let answer = "<think>The user likes {loud} music, maybe [three] mixes.</think>\n\(clean)"
        let mixes = AIMixResponseParser.parse(answer)
        XCTAssertEqual(mixes.count, 2)
        XCTAssertEqual(mixes[1].title, "Morning Moss Mix")
    }

    func testCutOffAtTheTokenLimitKeepsTheCompleteMixes() {
        let answer = #"{"mixes":[{"title":"Neon Harbor Mix","songs":[3,1]},{"title":"Morning Moss Mix","songs":[2,4],"recommendations":[{"title":"Glass Orch"#
        let mixes = AIMixResponseParser.parse(answer)
        XCTAssertEqual(mixes.map(\.title), ["Neon Harbor Mix"])
        XCTAssertEqual(mixes.first?.tracks.map(\.candidateNumber), [3, 1])
    }

    func testOldFormatWithIdsAndOtherKeys() {
        let answer = #"{"playlists":[{"name":"Dust Road Mix","desc":"Desert rock","songIds":["aBcDeFgHiJk","Zz9_-Yy8Xx7"],"# +
            #""suggestions":["Copper Sky - Lonely Mesa", {"song":"Iron Bloom","artists":["Rust Choir"]}]}]}"#
        let mixes = AIMixResponseParser.parse(answer)
        XCTAssertEqual(mixes.count, 1)
        let mix = mixes[0]
        XCTAssertEqual(mix.title, "Dust Road Mix")
        XCTAssertEqual(mix.description, "Desert rock")
        XCTAssertEqual(mix.tracks.compactMap(\.videoId), ["aBcDeFgHiJk", "Zz9_-Yy8Xx7"])
        XCTAssertEqual(mix.tracks[2], ParsedMixTrack(title: "Copper Sky", artist: "Lonely Mesa"))
        XCTAssertEqual(mix.tracks[3], ParsedMixTrack(title: "Iron Bloom", artist: "Rust Choir"))
    }

    func testTopLevelArrayOfMixesAndNumbersAsStrings() {
        let answer = ##"[{"title":"Rain Window Mix","tracks":["5","#2",{"n":7}]}]"##
        let mixes = AIMixResponseParser.parse(answer)
        XCTAssertEqual(mixes.count, 1)
        XCTAssertEqual(mixes[0].tracks.map(\.candidateNumber), [5, 2, 7])
    }

    func testPlainTextListAsLastResort() {
        let answer = """
        Sure! Two mixes for you.

        **Neon Harbor Mix**
        1. Paper Lanterns - The Velvet Tides
        2. "Static Bloom" by Ghost Atlas

        Morning Moss Mix:
        - Quiet Fern – Lumen Hollow
        - #4
        """
        let mixes = AIMixResponseParser.parse(answer)
        XCTAssertEqual(mixes.map(\.title), ["Neon Harbor Mix", "Morning Moss Mix"])
        XCTAssertEqual(mixes[0].tracks[0], ParsedMixTrack(title: "Paper Lanterns", artist: "The Velvet Tides"))
        XCTAssertEqual(mixes[0].tracks[1], ParsedMixTrack(title: "Static Bloom", artist: "Ghost Atlas"))
        XCTAssertEqual(mixes[1].tracks[0], ParsedMixTrack(title: "Quiet Fern", artist: "Lumen Hollow"))
        XCTAssertEqual(mixes[1].tracks[1].candidateNumber, 4)
    }

    func testNothingRecognizable() {
        XCTAssertTrue(AIMixResponseParser.parse("I can't help with that.").isEmpty)
        XCTAssertTrue(AIMixResponseParser.parse(#"{"error":"rate limited"}"#).isEmpty)
        XCTAssertTrue(AIMixResponseParser.parse("").isEmpty)
    }
}
