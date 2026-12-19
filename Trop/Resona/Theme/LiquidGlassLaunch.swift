//
//  LiquidGlassLaunch.swift
//  Resona
//
//  Settings > Appearance > Glass style = Liquid Glass. The app ships with
//  UIDesignRequiresCompatibility = YES (matte, pre-26 look). UIKit reads that
//  key once, when the first window is created, so the switch can only take
//  effect at launch: before any window exists, Bundle.main's infoDictionary
//  is made to answer NO for the key, and iOS 26 renders system chrome (bars,
//  sheets, menus) and SwiftUI's glassEffect as Liquid Glass for this run.
//  Changing the setting takes effect on the next app start.
//

import Foundation
import ObjectiveC

enum ResonaLiquidGlassLaunch {
    /// True when this process runs with Liquid Glass (decided once at launch).
    nonisolated(unsafe) private(set) static var active = false

    static func apply() {
        guard #available(iOS 26.0, *) else { return }
        guard UserDefaults.standard.string(forKey: "resona.glassStyle") == ResonaGlassStyle.liquid.rawValue else { return }
        guard let original = class_getInstanceMethod(Bundle.self, #selector(getter: Bundle.infoDictionary)),
              let replacement = class_getInstanceMethod(Bundle.self, #selector(getter: Bundle.resonaInfoDictionary))
        else { return }
        method_exchangeImplementations(original, replacement)
        active = true
    }
}

extension Bundle {
    /// Swapped with `infoDictionary` by ResonaLiquidGlassLaunch: calling it
    /// here reaches the original implementation.
    @objc fileprivate var resonaInfoDictionary: [String: Any]? {
        let info = self.resonaInfoDictionary
        guard self === Bundle.main, var patched = info else { return info }
        patched["UIDesignRequiresCompatibility"] = false
        return patched
    }
}
