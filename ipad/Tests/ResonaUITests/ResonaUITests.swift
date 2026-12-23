//
//  ResonaUITests.swift
//  ResonaUITests
//
//  A full tour through the app in portrait and landscape on the iPad
//  simulator, a screenshot (XCTAttachment, kept) after every step. No
//  YouTube login, no credentials: everything used here works signed out.
//  The app runs with -ResonaUITest (mpv ao=null) in German.
//
//  Steps never hard-fail on a missing element — a missing button is
//  recorded (XCTExpect-style soft failure) and the tour continues, so one
//  broken screen doesn't hide all the others.
//

import XCTest

final class ResonaUITests: XCTestCase {
    private var app: XCUIApplication!
    private var prefix = ""
    private var step = 0

    override func setUp() {
        continueAfterFailure = true
        app = XCUIApplication()
        app.launchArguments += ["-ResonaUITest", "-AppleLanguages", "(de)", "-AppleLocale", "de_DE"]
    }

    func test1Portrait() {
        XCUIDevice.shared.orientation = .portrait
        prefix = "portrait"
        tour()
    }

    func test2Landscape() {
        XCUIDevice.shared.orientation = .landscapeLeft
        prefix = "landscape"
        tour()
    }

    /// Round 11: a 60-song queue must scroll, reorder and swipe-to-remove.
    func test3LongQueue() {
        XCUIDevice.shared.orientation = .portrait
        prefix = "queue"
        app.launchArguments.append("-ResonaUITestLongQueue")
        app.launch()
        guard tap("miniplayer", timeout: 25) else { return }
        sleep(2)
        guard tap("player.pill.list.bullet") else { return }
        let list = element("queue.list")
        guard list.waitForExistence(timeout: 8) else { return softFail("queue list missing") }
        sleep(1)
        snap("queue-top")

        // Scroll to the end: the last row must become reachable.
        let last = element("queue.row.59")
        var swipes = 0
        while !(last.exists && last.isHittable) && swipes < 20 {
            list.swipeUp(velocity: .fast)
            swipes += 1
        }
        XCTAssertTrue(last.exists && last.isHittable, "[queue] last row reachable by scrolling (\(swipes) swipes)")
        snap("queue-scrolled")

        // Scroll back up.
        let first = element("queue.row.0")
        swipes = 0
        while !(first.exists && first.isHittable) && swipes < 20 {
            list.swipeDown(velocity: .fast)
            swipes += 1
        }
        XCTAssertTrue(first.exists && first.isHittable, "[queue] first row reachable again")

        // Swipe to remove: the trailing action appears.
        let row = element("queue.row.3")
        if row.waitForExistence(timeout: 3) {
            row.swipeLeft()
            let remove = app.buttons.matching(NSPredicate(format: "label IN %@", ["Entfernen", "Remove"])).firstMatch
            XCTAssertTrue(remove.waitForExistence(timeout: 3), "[queue] swipe shows remove")
            snap("queue-swipe-remove")
            if remove.exists { remove.tap() }
            sleep(1)
        }

        // Reorder with the handle (row 5 → row 8): mid-drag the lifted copy
        // is opaque and inside the panel, afterwards the order changed.
        let source = element("queue.row.5")
        let target = element("queue.row.8")
        if source.waitForExistence(timeout: 3), target.exists {
            let movedTitle = Self.placeholderTitle(in: source.label)
            let belowTitle = Self.placeholderTitle(in: target.label)
            // The handle sits at the trailing end of the row (hidden from
            // VoiceOver, which gets "Move up/down" actions instead).
            let start = source.coordinate(withNormalizedOffset: CGVector(dx: 1, dy: 0.5)).withOffset(CGVector(dx: -38, dy: 0))
            let end = target.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.5))
            start.press(forDuration: 0.1, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 0.6)
            sleep(1)
            snap("queue-reordered")
            if !movedTitle.isEmpty, !belowTitle.isEmpty {
                // Row 8 now holds the moved song; the old row 8 moved up to 7.
                XCTAssertEqual(Self.placeholderTitle(in: element("queue.row.8").label), movedTitle, "[queue] handle drag moved the row down")
                XCTAssertEqual(Self.placeholderTitle(in: element("queue.row.7").label), belowTitle, "[queue] the rows in between moved up")
            }
        }
    }

    /// "Testtitel NN" out of a row's accessibility label.
    static func placeholderTitle(in label: String) -> String {
        guard let range = label.range(of: #"Testtitel \d\d"#, options: .regularExpression) else { return "" }
        return String(label[range])
    }

    /// Round 11: Immersive layout — disc fully visible, controls inside the
    /// screen, and the disc keeps its place when the controls hide and show.
    func test5ImmersiveLayout() {
        prefix = "immersive"
        app.launchArguments += ["-ResonaUITestLongQueue", "-ResonaUITestPlayerStyle", "immersive"]
        // Always a fresh start: the previous test's app may still run (other
        // arguments, lyrics open).
        app.launch()
        for orientation in [UIDeviceOrientation.portrait, .landscapeLeft] {
            XCUIDevice.shared.orientation = orientation
            let name = orientation == .portrait ? "portrait" : "landscape"
            if !element("player.immersive").exists {
                guard tap("miniplayer", timeout: 25) else { return }
            }
            sleep(2)
            let window = mainWindow().frame
            let disc = element("player.immersive.disc")
            guard disc.waitForExistence(timeout: 6) else {
                snap("\(name)-missing-disc")
                return softFail("disc missing (\(name))")
            }
            let shown = disc.frame
            XCTAssertTrue(window.contains(shown), "[immersive] disc fully visible \(name): \(shown) in \(window)")
            let controls = element("player.immersive.controls")
            if controls.exists {
                XCTAssertTrue(window.contains(controls.frame), "[immersive] controls inside the screen \(name)")
                XCTAssertLessThanOrEqual(shown.maxY, controls.frame.minY + 1, "[immersive] controls below the disc \(name)")
            }
            snap("\(name)-controls")
            sleep(6)   // controls fade out after 4 s
            snap("\(name)-clean")
            XCTAssertEqual(disc.frame.minY, shown.minY, accuracy: 1, "[immersive] disc stays put when controls hide (\(name))")
            disc.tap()
            sleep(1)
            XCTAssertEqual(disc.frame.minY, shown.minY, accuracy: 1, "[immersive] disc stays put when controls show (\(name))")
            snap("\(name)-shown-again")
        }
        XCUIDevice.shared.orientation = .portrait
    }

    /// Round 11: music recognition from the search bar. The simulator has no
    /// microphone, so the app returns an invented song here.
    func test6MusicRecognition() {
        prefix = "recognition"
        app.launchArguments += ["-ResonaUITestRecognition"]
        app.launch()
        guard tap("tab.search", timeout: 25) else { return }
        guard tap("search.recognize") else { return }
        sleep(1)
        snap("listening")
        let title = element("recognition.title")
        XCTAssertTrue(title.waitForExistence(timeout: 8), "[recognition] shows the song")
        XCTAssertEqual(title.label, "Testtitel Erkannt")
        XCTAssertTrue(element("recognition.play").exists, "[recognition] offers to play it")
        snap("found")
        if tap("recognition.close") {
            sleep(1)
            XCTAssertFalse(title.exists, "[recognition] sheet closes")
        }
    }

    /// Round 11: lyrics depth (blur by distance) in portrait and landscape
    /// with 48 placeholder lines; screenshots for the record (placeholder
    /// text only, fine for docs).
    func test4LyricsDepth() {
        prefix = "lyricsdepth"
        XCUIDevice.shared.orientation = .portrait
        app.launchArguments.append("-ResonaUITestLongQueue")
        app.launch()
        guard tap("miniplayer", timeout: 25) else { return }
        sleep(2)
        guard tap("player.pill.quote.bubble") else { return }
        sleep(14)   // a few lines in, so there are lines above and below
        snap("portrait")
        XCUIDevice.shared.orientation = .landscapeLeft
        sleep(4)
        snap("landscape")
        XCUIDevice.shared.orientation = .portrait
        sleep(3)
        snap("portrait-again")
    }

    // MARK: Tour

    private func tour() {
        app.launch()
        sleep(4)
        snap("start")

        tabs()
        searchAndPlay()
        player()
        artistAndAlbum()
        settings()
    }

    private func tabs() {
        for tab in ["home", "search", "library"] {
            if tap("tab.\(tab)") {
                sleep(2)
                snap("tab-\(tab)")
            }
        }
    }

    private func searchAndPlay() {
        guard tap("tab.search") else { return }
        let field = element("search.field")
        guard field.waitForExistence(timeout: 8) else { return softFail("search field missing") }
        field.tap()
        // Specific query: with plain "numb" YouTube sometimes answers with remixes only
        // (no artist/album card, first song without most-replayed data → no drop button).
        field.typeText("numb linkin park")
        // Live suggestions while typing.
        let suggestion = element("suggestion.item")
        if suggestion.waitForExistence(timeout: 10) || element("suggestion.text").waitForExistence(timeout: 3) {
            sleep(1)
            snap("search-suggestions")
        } else {
            // Depends on YouTube answering the CI runner (bot checks): noted, not a failure.
            print("[\(prefix)] no live suggestions (network)")
            snap("no-live-suggestions")
        }
        // Submit → results.
        field.typeText("\n")
        sleep(5)
        snap("search-results")
        // Play the original if it is listed (has most-replayed data for the drop test), else the first song.
        let songs = app.descendants(matching: .any).matching(identifier: "result.song")
        // Exact title and artist: "Linkin Park" in the label alone also matched a fan upload
        // ("Linkin Park - Numb (Live …)" from another channel) without most-replayed data.
        // (Artist line can read "Linkin Park • 3:13".)
        let original = songs
            .containing(NSPredicate(format: "label ==[c] 'Numb'"))
            .containing(NSPredicate(format: "label BEGINSWITH[c] 'Linkin Park'")).firstMatch
        let song = original.waitForExistence(timeout: 10) ? original : songs.firstMatch
        if song.waitForExistence(timeout: 10) {
            // Tap the title (the row's own button), not the container centre.
            let title = song.staticTexts.firstMatch
            (title.exists ? title : song).tap()
            _ = element("miniplayer").waitForExistence(timeout: 20)
            sleep(2)
            snap("playing-miniplayer")
        } else {
            softFail("no song result")
        }
    }

    private func player() {
        guard tap("miniplayer", timeout: 15) else { return }
        sleep(3)
        snap("player")
        dropMenu()
        // The player may come up with the lyrics already open.
        if visibleButton("lyrics.close", attempts: 2) != nil {
            closeOverlay()
            snap("player-lyrics-were-open")
        }

        // Lyrics (in landscape the full-screen lyrics layout), closed by
        // swiping down on the header / top bar — by coordinates: element
        // queries inside the animated lyrics view take very long.
        if tap("player.pill.quote.bubble") {
            sleep(3)
            // Lyrics cover the player: the drop button still hittable means they did not open.
            if app.buttons["player.toggle.bolt.fill"].exists, app.buttons["player.toggle.bolt.fill"].isHittable,
               app.buttons["player.pill.quote.bubble"].isHittable {
                // Still the player: one more tap (a leftover menu ate the first one).
                _ = tap("player.pill.quote.bubble")
            }
            sleep(2)
            snap("lyrics")   // shown in the app; not embedded in docs/
            let window = mainWindow()
            // ✕ / ⋯ hidden by default; a tap on the header shows them.
            XCTAssertNil(visibleButton("lyrics.close", attempts: 1), "[\(prefix)] close button hidden by default")
            // On the header bar itself (portrait: song bar, landscape: the row of the hidden
            // ✕ / ⋯): lower down a tap can land on a lyric line, which seeks instead.
            let headerX = lyricsHeaderPoint.dx, headerY = lyricsHeaderPoint.dy
            window.coordinate(withNormalizedOffset: lyricsHeaderPoint).tap()
            XCTAssertNotNil(visibleButton("lyrics.close", attempts: 2), "[\(prefix)] close button appears after a tap")
            snap("lyrics-buttons-shown")
            let start = window.coordinate(withNormalizedOffset: CGVector(dx: headerX, dy: headerY))
            start.press(forDuration: 0.05, thenDragTo: window.coordinate(withNormalizedOffset: CGVector(dx: headerX, dy: 0.75)))
            sleep(2)
            snap("lyrics-after-swipe")
            if !app.buttons["player.pill.list.bullet"].waitForExistence(timeout: 4) {
                softFail("swipe down did not close the lyrics")
                closeOverlay()
            }
        }
        // Queue.
        if tap("player.pill.list.bullet") {
            sleep(2)
            snap("queue")
            closeOverlay()
        }
        // Player menu.
        if tap("player.action.ellipsis") {
            sleep(2)
            snap("player-menu")
            closeOverlay()
        }
        // Sleep timer (dialog with Cancel / OK, no ✕).
        if tap("player.sleep") {
            sleep(2)
            snap("sleep-timer")
            let cancel = app.buttons.matching(NSPredicate(format: "label IN {'Abbrechen', 'Cancel'}")).firstMatch
            if cancel.waitForExistence(timeout: 3), cancel.isHittable { cancel.tap() } else { closeOverlay() }
            sleep(1)
        }
        snap("player-after-sheets")
        collapsePlayerIfOpen()
    }

    /// Long press on the lightning button: both entries have text, are
    /// enabled and work (curve hides / shows again, jump shows its toast).
    private func dropMenu() {
        let bolt = app.buttons["player.toggle.bolt.fill"]
        // The heatmap request may be retried (up to three attempts, 10 s timeout each).
        let found = bolt.waitForExistence(timeout: 25)
        // Real data or the invented UI-test curve (CI IPs get YouTube's bot check), and why.
        let status = app.descendants(matching: .any)["player.heatmap.status"]
        let statusText = status.exists ? status.label : "no status element"
        print("[\(prefix)] most replayed: \(statusText)")
        guard found else {
            softFail("no drop button (most replayed: \(statusText))")
            return
        }
        // Context menu entries show up as buttons or menu items depending on the iOS version.
        func menuItem(_ labels: [String]) -> XCUIElement {
            // Never the bolt button itself: it once had the same label as its menu entry,
            // so "the menu is open" was true without a menu and the tap only closed it.
            app.descendants(matching: .any).matching(NSPredicate(format: "label IN %@ AND identifier != %@ AND (elementType == %d OR elementType == %d)",
                                                                labels, "player.toggle.bolt.fill", XCUIElement.ElementType.button.rawValue,
                                                                XCUIElement.ElementType.menuItem.rawValue)).firstMatch
        }
        /// Long press until the menu is there (the first press is sometimes taken as a tap).
        func openMenu(expecting labels: [String]) -> XCUIElement {
            for _ in 0..<3 {
                bolt.press(forDuration: 1.5)
                let item = menuItem(labels)
                if item.waitForExistence(timeout: 3) { return item }
            }
            return menuItem(labels)
        }
        let hide = ["Meistgehört-Kurve ausblenden", "Hide most-replayed curve"]
        let show = ["Meistgehört-Kurve anzeigen", "Show most-replayed curve"]
        let jump = ["Zum Drop springen", "Jump to the drop"]
        let curve = app.otherElements["player.heatmap"]
        XCTAssertTrue(curve.waitForExistence(timeout: 5), "[\(prefix)] most-replayed curve visible before")

        let hideItem = openMenu(expecting: hide), jumpItem = menuItem(jump)
        snap("drop-menu-open")
        XCTAssertTrue(hideItem.exists, "[\(prefix)] curve entry with text")
        XCTAssertTrue(jumpItem.exists, "[\(prefix)] jump entry with text")
        XCTAssertTrue(hideItem.isEnabled && jumpItem.isEnabled, "[\(prefix)] entries enabled")
        hideItem.tap()
        sleep(1)
        snap("drop-curve-hidden")
        XCTAssertFalse(curve.exists, "[\(prefix)] curve hidden after the menu entry")

        let showItem = openMenu(expecting: show)
        snap("drop-menu-open-again")
        XCTAssertTrue(showItem.exists, "[\(prefix)] entry now says 'show'")
        showItem.tap()
        sleep(1)
        XCTAssertTrue(curve.waitForExistence(timeout: 3), "[\(prefix)] curve visible again")

        // The jump goes to a fixed spot: jumping twice, a few seconds apart, lands on
        // the same position. (Comparing with the position before failed when the
        // song was already near the drop: 57 → 55 s.)
        let jumpAgain = openMenu(expecting: jump)
        XCTAssertTrue(jumpAgain.exists)
        jumpAgain.tap()
        // 3 s, not 1: a reading right after the tap can still show the old position while
        // the seek is under way (seen: 54 / 51 s with the drop at ~50 s).
        sleep(3)
        // Read before the screenshot, like the second reading: snap() takes a while.
        let first = elapsedSeconds()
        snap("drop-jumped")
        sleep(5)
        let secondJump = openMenu(expecting: jump)
        if secondJump.exists { secondJump.tap() }
        sleep(3)
        let second = elapsedSeconds()
        if let first, let second {
            XCTAssertLessThanOrEqual(abs(second - first), 2, "[\(prefix)] jump to the drop lands on the same spot (\(first) / \(second) s)")
        } else {
            XCTFail("[\(prefix)] elapsed time label not found")
        }
        dismissLeftoverMenu()
    }

    /// A context menu that stays up (hit point {-1,-1}) swallowed the next taps:
    /// the lyrics pill did nothing after the drop menu. Tap empty space first.
    private func dismissLeftoverMenu() {
        // Not the bolt button (same label as the menu entry until round 16): finding it made
        // this tap the top edge every time, which collapsed the player in portrait.
        let item = app.descendants(matching: .any).matching(NSPredicate(format: "label IN %@ AND identifier != %@",
            ["Zum Drop springen", "Jump to the drop", "Meistgehört-Kurve ausblenden", "Hide most-replayed curve",
             "Meistgehört-Kurve anzeigen", "Show most-replayed curve"], "player.toggle.bolt.fill")).firstMatch
        if item.exists {
            mainWindow().coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.04)).tap()
            sleep(1)
        }
    }

    /// The player's elapsed time ("m:ss", the smaller of the two labels).
    /// The elapsed time is the leftmost "m:ss" label (the right one can show the
    /// remaining time: 4:03 left of 5:00 was once read as "jumped to 243 s").
    private func elapsedSeconds() -> Int? {
        // One snapshot of the whole tree: reading labels element by element failed when a
        // time label re-rendered in between ("No matches found for Element at index …").
        guard let root = try? app.snapshot() else { return nil }
        var labels: [(x: CGFloat, seconds: Int)] = []
        func walk(_ node: XCUIElementSnapshot) {
            if node.elementType == .staticText {
                let parts = node.label.split(separator: ":")
                if parts.count == 2, let m = Int(parts[0]), m >= 0, let s = Int(parts[1]), parts[1].count == 2 {
                    labels.append((node.frame.minX, m * 60 + s))
                }
            }
            node.children.forEach(walk)
        }
        walk(root)
        return labels.min(by: { $0.x < $1.x })?.seconds
    }

    /// Back to the tabs: chevron if there is one (portrait), otherwise the
    /// player's own swipe-down gesture; the mini player must be visible.
    private func collapsePlayerIfOpen() {
        for _ in 0..<2 {
            if app.buttons["miniplayer"].exists, app.buttons["miniplayer"].isHittable { return }
            let chevron = app.buttons["player.collapse"]
            if chevron.exists, chevron.isHittable {
                chevron.tap()
            } else {
                let window = mainWindow()
                window.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25))
                    .press(forDuration: 0.05, thenDragTo: window.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.95)))
            }
            sleep(2)
        }
        if !(app.buttons["miniplayer"].exists && app.buttons["miniplayer"].isHittable) {
            softFail("player could not be collapsed")
            snap("player-not-collapsed")
        }
    }

    private func artistAndAlbum() {
        collapsePlayerIfOpen()
        guard tap("tab.search") else { return }
        // Results of the earlier search are still there (search path).
        let artist = app.descendants(matching: .any).matching(identifier: "result.artist").firstMatch
        if artist.waitForExistence(timeout: 8) {
            tapTolerant(artist)
            sleep(5)
            snap("artist")
            scrollDown()
            snap("artist-scrolled")
            back()
            sleep(2)
            snap("after-artist-back")
        } else {
            softFail("no artist result")
        }
        var album = app.descendants(matching: .any).matching(identifier: "result.album").firstMatch
        if !album.waitForExistence(timeout: 4) {
            scrollDown()
            album = app.descendants(matching: .any).matching(identifier: "result.album").firstMatch
        }
        if album.waitForExistence(timeout: 4) {
            tapTolerant(album)
            sleep(5)
            snap("album")
            back()
            sleep(2)
        } else {
            softFail("no album result")
            snap("missing-album")
        }
        let playlist = app.descendants(matching: .any).matching(identifier: "result.playlist").firstMatch
        if playlist.waitForExistence(timeout: 3) {
            tapTolerant(playlist)
            sleep(5)
            snap("playlist")
            collapsePlayerIfOpen()
            back()
            sleep(2)
        }
    }

    private func settings() {
        collapsePlayerIfOpen()
        guard tap("tab.home") else { return }
        sleep(2)
        guard tap("account.menu") else { return }
        _ = app.buttons["menu.gearshape"].waitForExistence(timeout: 4)
        snap("account-menu")
        guard tap("menu.gearshape") else { return }
        sleep(2)
        snap("settings")
        let pages = ["paintpalette", "music.note", "rays", "quote.bubble", "globe",
                     "sparkles", "slider.vertical.3", "internaldrive", "info.circle", "clock.arrow.circlepath"]
        for page in pages {
            let row = element("settings.\(page)")
            if !row.waitForExistence(timeout: 3) || !row.isHittable { scrollDown() }
            guard tap("settings.\(page)") else { continue }
            sleep(2)
            snap("settings-\(page.replacingOccurrences(of: ".", with: "-"))")
            scrollDown()
            snap("settings-\(page.replacingOccurrences(of: ".", with: "-"))-scrolled")
            back()
            sleep(1)
        }
    }

    // MARK: Helpers

    /// Taps an element that may be partly off screen: scrolls once, then
    /// taps its centre by coordinate (no hard "not hittable" failure).
    private func tapTolerant(_ element: XCUIElement) {
        if !element.isHittable { scrollDown() }
        if element.isHittable {
            element.tap()
        } else {
            element.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        }
    }

    /// A free spot on the lyrics header (portrait: song bar, landscape: the row of the
    /// hidden ✕ / ⋯). Lower down a tap can land on a lyric line, which seeks instead.
    private var lyricsHeaderPoint: CGVector {
        prefix == "landscape" ? CGVector(dx: 0.72, dy: 0.045) : CGVector(dx: 0.5, dy: 0.035)
    }

    /// The app's full-screen window. Not windows.firstMatch: with lyrics in Picture in
    /// Picture prepared, a 0×0 window can come first and coordinates would end up at (0, 0).
    private func mainWindow() -> XCUIElement {
        guard let root = try? app.snapshot() else { return app.windows.firstMatch }
        let windows = root.children.filter { $0.elementType == .window }
        guard let index = windows.indices.max(by: {
            windows[$0].frame.width * windows[$0].frame.height < windows[$1].frame.width * windows[$1].frame.height
        }) else { return app.windows.firstMatch }
        return app.windows.element(boundBy: index)
    }

    /// First visible button with this id, polling once per second. Hidden ✕ / ⋯ are
    /// disabled, so "enabled in one snapshot with a frame on screen" is enough;
    /// isHittable on an element that is fading or gone fails the whole test instead of
    /// returning false ("Activation point invalid").
    private func visibleButton(_ identifier: String, attempts: Int) -> XCUIElement? {
        for attempt in 0..<attempts {
            if attempt > 0 { sleep(1) }
            guard let root = try? app.snapshot() else { continue }
            let screen = root.children.filter { $0.elementType == .window }
                .map(\.frame).max(by: { $0.width * $0.height < $1.width * $1.height }) ?? root.frame
            var frames: [CGRect] = []
            func walk(_ node: XCUIElementSnapshot) {
                // Invisible ✕ / ⋯ are disabled (accessibilityHidden alone did not hide them here).
                if node.elementType == .button, node.identifier == identifier {
                    frames.append(node.isEnabled ? node.frame : .zero)
                }
                node.children.forEach(walk)
            }
            walk(root)
            if let index = frames.firstIndex(where: {
                $0.width > 1 && $0.height > 1 && screen.contains(CGPoint(x: $0.midX, y: $0.midY))
            }) {
                return app.buttons.matching(identifier: identifier).element(boundBy: index)
            }
        }
        return nil
    }

    private func element(_ identifier: String) -> XCUIElement {
        app.descendants(matching: .any).matching(identifier: identifier).firstMatch
    }

    @discardableResult
    private func tap(_ identifier: String, timeout: TimeInterval = 6) -> Bool {
        var target = element(identifier)
        guard target.waitForExistence(timeout: timeout) else {
            softFail("\(identifier) not found")
            snap("missing-\(identifier)")
            return false
        }
        if !target.isHittable,
           let visible = app.buttons.matching(identifier: identifier).allElementsBoundByIndex
               .first(where: { $0.isHittable }) {
            target = visible
        }
        if !target.isHittable {
            // Covered (sheet) or off screen: tap its centre anyway.
            target.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        } else {
            target.tap()
        }
        return true
    }

    /// Close button of the overlay (lyrics, queue, player menu), otherwise
    /// Escape (hardware keyboard → app's escape handling), then a swipe down
    /// on the sheet / a tap outside of a popover.
    private func closeOverlay() {
        XCTContext.runActivity(named: "close overlay") { _ in
            for attempt in 1...2 {
                for id in ["lyrics.close", "overlay.close"] {
                    // Several layouts may carry the id; take the visible one.
                    // Buttons only: a query over every element type times out
                    // in the animated lyrics view.
                    let candidates = app.buttons.matching(identifier: id).count
                    if let button = visibleButton(id, attempts: 3) {
                        let frame = button.frame
                        XCTContext.runActivity(named: "tap \(id) at \(Int(frame.midX)),\(Int(frame.midY)) (attempt \(attempt))") { _ in
                            button.tap()
                        }
                        sleep(2)
                        snap("after-close-\(id)")
                        if visibleButton(id, attempts: 1) == nil { return }
                        // Still there: pull the view down from the button's bar.
                        if id == "lyrics.close", let again = visibleButton(id, attempts: 1) {
                            let start = again.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).withOffset(CGVector(dx: -160, dy: 0))
                            start.press(forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: 500)))
                            sleep(2)
                            snap("after-close-swipe")
                            if visibleButton(id, attempts: 1) == nil { return }
                        }
                    } else if candidates > 0 {
                        XCTContext.runActivity(named: "\(id): \(candidates) found, none visible") { _ in }
                    }
                }
                // ✕ / ⋯ of the lyrics only appear after a tap on a free
                // area (header / top bar, not a lyric line): tap, retry.
                mainWindow().coordinate(withNormalizedOffset: lyricsHeaderPoint).tap()
                sleep(1)
            }
            XCTContext.runActivity(named: "fallback: escape / swipe") { _ in
                app.typeKey(XCUIKeyboardKey.escape, modifierFlags: [])
                sleep(1)
                if element("player.collapse").isHittable { return }
                let window = mainWindow()
                window.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.12))
                    .press(forDuration: 0.05, thenDragTo: window.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.95)))
                sleep(1)
            }
        }
    }

    private func back() {
        let custom = element("nav.back")
        if custom.exists, custom.isHittable { custom.tap(); return }
        let labelled = app.buttons.matching(NSPredicate(format: "label IN {'Back', 'Zurück'}")).firstMatch
        if labelled.exists, labelled.isHittable { labelled.tap(); return }
        let system = app.navigationBars.buttons.firstMatch
        if system.exists, system.isHittable { system.tap(); return }
        // Edge swipe.
        let window = mainWindow()
        window.coordinate(withNormalizedOffset: CGVector(dx: 0.005, dy: 0.5))
            .press(forDuration: 0.05, thenDragTo: window.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5)))
    }

    private func scrollDown() {
        let window = mainWindow()
        window.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.75))
            .press(forDuration: 0.05, thenDragTo: window.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3)))
        sleep(1)
    }

    private func snap(_ name: String) {
        step += 1
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        let safe = name.replacingOccurrences(of: ".", with: "-")
        attachment.name = String(format: "%@-%02d-%@", prefix, step, safe)
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    private func softFail(_ message: String) {
        // Recorded as an issue but the tour continues (continueAfterFailure).
        XCTFail("[\(prefix)] \(message)")
    }
}
