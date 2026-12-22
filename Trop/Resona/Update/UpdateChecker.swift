//
//  UpdateChecker.swift
//  Resona
//
//  Checks the app source (apps.json, iPad builds only) for a newer Resona
//  build — on launch at most once a day (switchable) and on demand in
//  Settings → About — and offers the update in a small banner. "Install in Feather" uses Feather's
//  feather://install/<ipa> scheme; without Feather the IPA is downloaded
//  here and handed over through the share sheet (FeatherInstaller.swift).
//

import Foundation
import Observation
import SwiftUI

struct AvailableUpdate: Equatable {
    let version: String
    let notes: String
    let ipaURL: URL
    let pageURL: URL
}

@MainActor
@Observable
final class UpdateChecker {
    static let shared = UpdateChecker()

    nonisolated static let repository = "jackderganove-sudo/Resona"
    nonisolated static let sourceURL = "https://raw.githubusercontent.com/\(repository)/app-source/apps.json"

    private(set) var available: AvailableUpdate?
    private(set) var isChecking = false
    /// Result of the last manual check (Settings → About).
    private(set) var statusText: String?
    /// The banner was dismissed with "Later" for this version.
    private(set) var bannerDismissed = false

    var autoCheck: Bool {
        didSet { UserDefaults.standard.set(autoCheck, forKey: Keys.autoCheck) }
    }

    private enum Keys {
        static let autoCheck = "resona.update.autoCheck"
        static let lastCheck = "resona.update.lastCheck"
        static let skipped = "resona.update.skippedVersion"
    }

    private init() {
        autoCheck = UserDefaults.standard.object(forKey: Keys.autoCheck) as? Bool ?? true
    }

    static var installedVersion: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0"
    }

    /// Launch: at most once per 24 h, only with the switch on.
    func checkIfDue() {
        // UI tests: no update banner over the screens being tested.
        guard autoCheck, !TestMode.isUITest else { return }
        let last = UserDefaults.standard.double(forKey: Keys.lastCheck)
        guard Date().timeIntervalSince1970 - last > 24 * 3600 else { return }
        Task { await check(manual: false) }
    }

    func check(manual: Bool) async {
        guard !isChecking else { return }
        isChecking = true
        defer { isChecking = false }
        UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: Keys.lastCheck)

        guard let release = await Self.latestRelease() else {
            if manual { statusText = String(localized: "Could not check for updates.") }
            return
        }
        if Self.isNewer(release.version, than: Self.installedVersion) {
            available = release
            let skipped = UserDefaults.standard.string(forKey: Keys.skipped)
            bannerDismissed = !manual && skipped == release.version
            if manual { statusText = String(format: String(localized: "Version %@ is available."), release.version) }
        } else {
            available = nil
            if manual { statusText = String(localized: "Resona is up to date.") }
        }
    }

    /// "Later": hide the banner for this version.
    func dismissBanner() {
        bannerDismissed = true
        if let version = available?.version {
            UserDefaults.standard.set(version, forKey: Keys.skipped)
        }
    }

    func showBannerAgain() { bannerDismissed = false }

    // MARK: App source

    /// The iPad versions of the app source, newest first, in the shape of
    /// GitHub's release list (tag_name, body, html_url, assets). Not the
    /// repository's releases: Android and iPad share one repository, and
    /// "latest" there is an Android version.
    nonisolated static func sourceReleases() async -> [[String: Any]]? {
        guard let url = URL(string: sourceURL) else { return nil }
        var request = URLRequest(url: url)
        request.timeoutInterval = 10
        request.cachePolicy = .reloadIgnoringLocalCacheData
        guard let (data, response) = try? await URLSession.shared.data(for: request),
              (response as? HTTPURLResponse)?.statusCode == 200 else { return nil }
        return releases(fromSource: data)
    }

    nonisolated static func releases(fromSource data: Data) -> [[String: Any]]? {
        guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let app = (json["apps"] as? [[String: Any]])?.first,
              let versions = app["versions"] as? [[String: Any]] else { return nil }
        return versions.compactMap { entry in
            guard let version = entry["version"] as? String,
                  let download = entry["downloadURL"] as? String else { return nil }
            // …/releases/download/<tag>/Resona.ipa → …/releases/tag/<tag>
            let page = download
                .replacingOccurrences(of: "/releases/download/", with: "/releases/tag/")
                .components(separatedBy: "/").dropLast().joined(separator: "/")
            return [
                "tag_name": "v\(version)",
                "body": entry["localizedDescription"] as? String ?? "",
                "html_url": page,
                "assets": [["name": "Resona.ipa", "browser_download_url": download]],
            ]
        }
    }

    nonisolated static func newest(of releases: [[String: Any]]) -> AvailableUpdate? {
        let updates: [AvailableUpdate] = releases.compactMap { json in
            guard let tag = json["tag_name"] as? String,
                  let page = (json["html_url"] as? String).flatMap(URL.init(string:)) else { return nil }
            let assets = (json["assets"] as? [[String: Any]]) ?? []
            let ipa = assets.first { ($0["name"] as? String)?.hasSuffix(".ipa") == true }
            return AvailableUpdate(
                version: tag.hasPrefix("v") ? String(tag.dropFirst()) : tag,
                notes: (json["body"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                ipaURL: (ipa?["browser_download_url"] as? String).flatMap(URL.init(string:)) ?? page,
                pageURL: page
            )
        }
        return updates.max { isNewer($1.version, than: $0.version) }
    }

    private static func latestRelease() async -> AvailableUpdate? {
        guard let releases = await sourceReleases() else { return nil }
        return newest(of: releases)
    }

    /// Numeric comparison of dotted versions ("0.10.2" > "0.9.7").
    nonisolated static func isNewer(_ candidate: String, than installed: String) -> Bool {
        let a = candidate.split(separator: ".").map { Int($0) ?? 0 }
        let b = installed.split(separator: ".").map { Int($0) ?? 0 }
        for i in 0..<max(a.count, b.count) {
            let x = i < a.count ? a[i] : 0, y = i < b.count ? b[i] : 0
            if x != y { return x > y }
        }
        return false
    }
}

// MARK: - Banner

/// Discreet card at the top: new version, changelog, "Install in Feather" / "Later".
struct UpdateBanner: View {
    @Environment(\.m3) private var m3
    let update: AvailableUpdate
    @State private var expanded = false
    private let installer = FeatherInstaller.shared

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                M3IconCircle(size: 40) { Image(systemName: "arrow.down.app") }
                VStack(alignment: .leading, spacing: 2) {
                    Text("Update available")
                        .font(.m3(.titleMedium, weight: .medium))
                        .foregroundStyle(m3.onSurface)
                    Text(verbatim: "Resona \(update.version)")
                        .font(.m3(.bodyMedium))
                        .foregroundStyle(m3.onSurfaceVariant)
                }
                Spacer(minLength: 0)
                if !update.notes.isEmpty {
                    Button {
                        withAnimation(M3Motion.defaultSpatial) { expanded.toggle() }
                    } label: {
                        Image(systemName: "chevron.down")
                            .rotationEffect(.degrees(expanded ? 180 : 0))
                            .foregroundStyle(m3.onSurfaceVariant)
                            .frame(width: 36, height: 36)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("Changelog"))
                }
            }
            if expanded {
                ScrollView {
                    let sections = WhatsNewParser.sections(from: update.notes)
                    VStack(alignment: .leading, spacing: 10) {
                        if sections.isEmpty {
                            Text(update.notes)
                                .font(.m3(.bodySmall))
                                .foregroundStyle(m3.onSurfaceVariant)
                        }
                        ForEach(sections) { section in
                            VStack(alignment: .leading, spacing: 4) {
                                Label(section.category.title, systemImage: section.category.icon)
                                    .font(.m3(.labelLarge))
                                    .foregroundStyle(m3.primary)
                                ForEach(Array(section.entries.enumerated()), id: \.offset) { _, entry in
                                    (Text(entry.area.map { "\($0): " } ?? "").bold() + Text(entry.text))
                                        .font(.m3(.bodySmall))
                                        .foregroundStyle(m3.onSurfaceVariant)
                                        .fixedSize(horizontal: false, vertical: true)
                                }
                            }
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(maxHeight: 220)
            }
            if case .downloading(let fraction) = installer.phase {
                VStack(alignment: .leading, spacing: 6) {
                    ProgressView(value: fraction)
                        .tint(m3.primary)
                    HStack {
                        Text(String(format: String(localized: "Downloading update … %d %%"), Int(fraction * 100)))
                            .font(.m3(.bodySmall))
                            .foregroundStyle(m3.onSurfaceVariant)
                        Spacer()
                        Button("Cancel") { installer.cancel() }
                            .buttonStyle(.m3Text)
                    }
                }
                .accessibilityIdentifier("update.progress")
            } else {
                if case .failed(let message) = installer.phase {
                    Text(message)
                        .font(.m3(.bodySmall))
                        .foregroundStyle(m3.error)
                }
                HStack(spacing: 10) {
                    Button("Later") { withAnimation(M3Motion.defaultSpatial) { UpdateChecker.shared.dismissBanner() } }
                        .buttonStyle(.m3Text)
                    Spacer()
                    Button {
                        installer.downloadAndShare(update)
                    } label: {
                        Image(systemName: "square.and.arrow.up")
                    }
                    .buttonStyle(.m3Tonal)
                    .accessibilityLabel(Text("Download IPA and share"))
                    Button("Install in Feather") { installer.install(update) }
                        .buttonStyle(.m3Filled)
                        .accessibilityIdentifier("update.installFeather")
                }
            }
        }
        .padding(16)
        .background(ResonaGlassBackground(shape: RoundedRectangle(cornerRadius: M3Shape.extraLarge, style: .continuous)))
        .shadow(color: .black.opacity(0.3), radius: 18, y: 8)
        .frame(maxWidth: 520)
        .padding(.horizontal, 16)
        .transition(.move(edge: .top).combined(with: .opacity))
    }
}
