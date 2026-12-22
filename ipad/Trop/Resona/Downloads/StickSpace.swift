//
//  StickSpace.swift
//  Resona
//
//  Which songs go on a stick compressed when not all of them fit as lossless files: the
//  least played ones first, only as many as needed. Twin of StickSpace in Resona-Android.
//

import Foundation

enum StickSpace {
    struct Song {
        let id: String
        /// One per playlist that has the song.
        var copies = 1
        let losslessBytes: Int64
        let compressedBytes: Int64
        let plays: Int
    }

    private static let block: Int64 = 64 * 1024
    private static let reserveDivisor: Int64 = 100

    /// Files fill whole blocks of the stick.
    static func onStick(_ bytes: Int64) -> Int64 { (bytes + block - 1) / block * block }

    /// `songs` in playlist order, `otherBytes` = songs without a choice, `capacity` = free space
    /// plus Resona's own files that may be replaced. Of equally often played songs the later ones go first.
    static func compressed(_ songs: [Song], otherBytes: Int64, capacity: Int64) -> Set<String> {
        let room = capacity - capacity / reserveDivisor
        var needed = songs.reduce(otherBytes) { $0 + onStick($1.losslessBytes) * Int64($1.copies) }
        let order = songs.enumerated().sorted { ($0.element.plays, -$0.offset) < ($1.element.plays, -$1.offset) }
        var out = Set<String>()
        for (_, song) in order {
            if needed <= room { break }
            let saved = (onStick(song.losslessBytes) - onStick(song.compressedBytes)) * Int64(song.copies)
            guard saved > 0 else { continue }
            needed -= saved
            out.insert(song.id)
        }
        return out
    }
}
