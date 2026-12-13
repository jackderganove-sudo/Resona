//
//  AppIconPickerView.swift
//  Resona
//
//  Wählbares App-Icon (Einstellungen › Aussehen › App-Icon), Gegenstück zur
//  Icon-Auswahl auf Android. Die Icons kommen aus
//  scripts/app-icons/generate.js (AppIcon-*.appiconset + Vorschaubilder,
//  Katalog in AppIconCatalog.generated.swift). Xcode bündelt alle Sets über
//  ASSETCATALOG_COMPILER_INCLUDE_ALL_APPICON_ASSETS als alternative Icons.
//

import SwiftUI
import UIKit

struct AppIconOption: Identifiable, Hashable {
    enum Group: CaseIterable {
        case logo, notes, themes, community

        var title: LocalizedStringKey {
            switch self {
            case .logo: "Resona"
            case .notes: "Notes"
            case .themes: "Themes"
            case .community: "Community (ArchiveTune)"
            }
        }
    }

    let id: String
    /// Name des alternativen Icons; nil = Standard-Icon.
    let iconName: String?
    let title: String
    let previewImage: String
    let group: Group
    /// Nur Community-Icons: Urheber laut ArchiveTune Icon Pack.
    var author: String? = nil

    static let standard = AppIconOption(
        id: "default", iconName: nil, title: "Standard",
        previewImage: "AppIconPreview-Default", group: .logo
    )

    static var all: [AppIconOption] { [standard] + alternates }
}

struct AppIconPickerView: View {
    @Environment(\.m3) private var m3
    @State private var current: String? = UIApplication.shared.alternateIconName
    @State private var errorText: String?

    private let columns = [GridItem(.adaptive(minimum: 96, maximum: 130), spacing: 16, alignment: .top)]

    var body: some View {
        M3Form(title: "App icon") {
            ForEach(AppIconOption.Group.allCases, id: \.self) { group in
                let options = AppIconOption.all.filter { $0.group == group }
                M3Section {
                    LazyVGrid(columns: columns, spacing: 18) {
                        ForEach(options) { option in
                            tile(option)
                        }
                    }
                    .padding(.vertical, 8)
                } header: {
                    Text(group.title)
                } footer: {
                    if group == .themes {
                        Text("Themes are inspired by the ArchiveTune icon pack and redrawn in the Resona style.")
                    } else if group == .community {
                        Text("Community icons from the ArchiveTune Icon Pack, made by its users, licensed CC BY-SA 4.0. Unchanged apart from being rendered as app icons.")
                    } else if group == .logo, let errorText {
                        Text(errorText).foregroundStyle(m3.error)
                    }
                }
            }
        }
        .m3ScreenBackground()
        .miniPlayerTracksScroll()
    }

    private func tile(_ option: AppIconOption) -> some View {
        let selected = option.iconName == current
        return Button {
            select(option)
        } label: {
            VStack(spacing: 8) {
                Image(option.previewImage)
                    .resizable()
                    .interpolation(.high)
                    .aspectRatio(1, contentMode: .fit)
                    .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
                    .overlay {
                        RoundedRectangle(cornerRadius: 26, style: .continuous)
                            .strokeBorder(selected ? m3.primary : .clear, lineWidth: 3)
                            .padding(-5)
                    }
                    .overlay(alignment: .bottomTrailing) {
                        if selected {
                            Image(systemName: "checkmark.circle.fill")
                                .font(.system(size: 22, weight: .semibold))
                                .foregroundStyle(m3.onPrimary, m3.primary)
                                .offset(x: 8, y: 8)
                        }
                    }
                    .padding(5)
                Text(LocalizedStringKey(option.title))
                    .font(.m3(.labelMedium))
                    .foregroundStyle(selected ? m3.primary : m3.onSurfaceVariant)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                if let author = option.author {
                    Text(verbatim: author)
                        .font(.m3(.labelSmall))
                        .foregroundStyle(m3.onSurfaceVariant)
                        .lineLimit(1)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func select(_ option: AppIconOption) {
        guard UIApplication.shared.supportsAlternateIcons else {
            errorText = String(localized: "This device can't change the app icon.")
            return
        }
        guard option.iconName != UIApplication.shared.alternateIconName else { return }
        let previous = current
        current = option.iconName
        UIApplication.shared.setAlternateIconName(option.iconName) { error in
            Task { @MainActor in
                if let error {
                    Log.settings.error("Failed to set alternate icon '\(option.iconName ?? "default")': \(error)")
                    current = previous
                    errorText = String(localized: "The app icon could not be changed.")
                } else {
                    errorText = nil
                    // Resona: the Vice icon brings the Vice theme along.
                    ThemeStore.shared.appIconChanged(to: option.iconName)
                }
            }
        }
    }
}
