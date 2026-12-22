//
//  FreshPoTokens.swift
//  Resona
//
//  BotGuard PO tokens that do not go stale (15.12.2026).
//
//  SwiftyTube's PoTokenGenerator.shared builds its token minter once and keeps it
//  until the app quits: the integrity token's lifetime (GenerateIT's expiresIn) is
//  ignored, and the minter is only rebuilt when minting throws. An expired minter
//  still mints, but YouTube no longer accepts the tokens. Titles that only play
//  through the web clients with a token (e.g. Rolf Zuckowski / Universal: no
//  direct URL for VR/visionOS, SABR only for iOS/Android) then fail with
//  noStreamUrl until Resona is force-quit. Resona-Android renews its engine
//  10 minutes before it expires.
//
//  Here: a fresh generator (new WebView, new BotGuard challenge) after
//  `maxAge`, and on demand when every client failed.
//

import Foundation
import SwiftyTube

actor FreshPoTokens {
    static let shared = FreshPoTokens()

    /// Well below the shortest integrity-token lifetime seen (~50 min on Android).
    static let maxAge: TimeInterval = 30 * 60

    private var generator: PoTokenGenerator?
    private var createdAt = Date.distantPast
    private(set) var renewals = 0

    private let make: @Sendable () -> PoTokenGenerator

    init(make: @escaping @Sendable () -> PoTokenGenerator = { PoTokenGenerator(bundle: .main) }) {
        self.make = make
    }

    /// True when the next `generate` would build a new generator.
    func needsRenewal(now: Date = Date()) -> Bool {
        generator == nil || now.timeIntervalSince(createdAt) >= Self.maxAge
    }

    func generate(videoId: String, sessionId: String?) async -> PoTokenResult? {
        let current = currentGenerator()
        return try? await current.generate(videoId: videoId, sessionId: sessionId)
    }

    /// Everything failed: the next token comes from a fresh minter.
    func reset() {
        generator = nil
    }

    private func currentGenerator(now: Date = Date()) -> PoTokenGenerator {
        if let generator, !needsRenewal(now: now) { return generator }
        let fresh = make()
        generator = fresh
        createdAt = now
        renewals += 1
        return fresh
    }
}
