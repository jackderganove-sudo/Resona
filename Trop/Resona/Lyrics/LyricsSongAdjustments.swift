//
//  LyricsSongAdjustments.swift
//  Resona
//
//  Per-song manual corrections from the lyrics menu: tempo (scales all
//  line/word timestamps, nil = automatic) and offset. Stored by video id.
//  Round 13 (ArchiveTune 16.1): the offset is per song or one global value
//  for every song ("Same offset for all songs").
//

import Foundation
import Observation

@MainActor
@Observable
final class LyricsSongAdjustments {
    static let shared = LyricsSongAdjustments()

    private(set) var tempos: [String: Double]
    private(set) var offsets: [String: Double]

    /// One offset for every song instead of one per song.
    var useGlobalOffset: Bool {
        didSet { UserDefaults.standard.set(useGlobalOffset, forKey: Keys.useGlobalOffset) }
    }
    private(set) var globalOffset: Double

    private enum Keys {
        static let tempos = "resona.lyrics.tempoBySong"
        static let offsets = "resona.lyrics.offsetBySong"
        static let useGlobalOffset = "resona.lyrics.offsetGlobal"
        static let globalOffset = "resona.lyrics.offsetGlobalValue"
    }

    private init() {
        let d = UserDefaults.standard
        tempos = d.dictionary(forKey: Keys.tempos) as? [String: Double] ?? [:]
        offsets = d.dictionary(forKey: Keys.offsets) as? [String: Double] ?? [:]
        useGlobalOffset = d.bool(forKey: Keys.useGlobalOffset)
        globalOffset = d.double(forKey: Keys.globalOffset)
    }

    func tempo(for videoId: String?) -> Double? {
        videoId.flatMap { tempos[$0] }
    }

    func setTempo(_ value: Double?, for videoId: String?) {
        guard let videoId else { return }
        tempos[videoId] = value.map { min(1.5, max(0.6, $0)) }
        UserDefaults.standard.set(tempos, forKey: Keys.tempos)
    }

    func offset(for videoId: String?) -> Double {
        if useGlobalOffset { return globalOffset }
        return videoId.flatMap { offsets[$0] } ?? 0
    }

    func setOffset(_ value: Double, for videoId: String?) {
        if useGlobalOffset {
            globalOffset = value
            UserDefaults.standard.set(value, forKey: Keys.globalOffset)
            return
        }
        guard let videoId else { return }
        offsets[videoId] = value == 0 ? nil : value
        UserDefaults.standard.set(offsets, forKey: Keys.offsets)
    }
}
