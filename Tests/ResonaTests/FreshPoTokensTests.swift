//
//  FreshPoTokensTests.swift
//  ResonaTests
//
//  15.12.2026: the BotGuard minter must not live until the app quits.
//  Only the renewal rule is checked here (no WebView, no network).
//

import XCTest
@testable import Trop

final class FreshPoTokensTests: XCTestCase {
    func testNewEngineNeedsAGenerator() async {
        let tokens = FreshPoTokens()
        let needs = await tokens.needsRenewal()
        XCTAssertTrue(needs)
    }

    func testMaxAgeIsBelowTheTokenLifetime() {
        // Android renews 10 min before expiry (~50 min); the iPad must not keep it longer.
        XCTAssertLessThanOrEqual(FreshPoTokens.maxAge, 40 * 60)
        XCTAssertGreaterThan(FreshPoTokens.maxAge, 5 * 60)
    }

    func testResetForcesANewGenerator() async {
        let tokens = FreshPoTokens()
        await tokens.reset()
        let needs = await tokens.needsRenewal()
        XCTAssertTrue(needs)
    }
}
