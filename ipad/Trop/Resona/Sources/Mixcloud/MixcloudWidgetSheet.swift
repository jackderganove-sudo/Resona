//
//  MixcloudWidgetSheet.swift
//  Resona
//
//  Round 17 point 2: fallback when the stream extraction fails – the official
//  Mixcloud widget (visible, as Mixcloud requires), driven by its JS API
//  (widget.mixcloud.com/media/js/widgetApi.js), starting where Resona stopped.
//  Audio then runs inside the widget, without Resona's EQ/crossfade.
//

import SwiftUI
import WebKit

enum MixcloudWidget {
    static func embedHTML(key: String, startSeconds: Int, dark: Bool) -> String {
        let feed = MixcloudSource.normalizeKey(key)
            .addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        let light = dark ? "0" : "1"
        return """
        <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <style>html,body{margin:0;background:transparent}iframe{border:0;width:100%;height:120px}</style></head><body>
        <iframe id="mc" allow="autoplay" src="https://player-widget.mixcloud.com/widget/iframe/?hide_cover=1&mini=1&light=\(light)&autoplay=1&feed=\(feed)"></iframe>
        <script src="https://widget.mixcloud.com/media/js/widgetApi.js"></script>
        <script>
        var w = Mixcloud.PlayerWidget(document.getElementById('mc'));
        w.ready.then(function(){
          w.play().then(function(){ if (\(startSeconds) > 0) w.seek(\(startSeconds)); });
          w.events.error.on(function(){ window.webkit.messageHandlers.resonaMixcloud.postMessage('error'); });
        });
        </script></body></html>
        """
    }
}

struct MixcloudWidgetSheet: View {
    let mediaId: String
    let startSeconds: Int
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss
    @State private var failed = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(String(localized: "Play in Mixcloud player"))
                    .font(.headline)
                Spacer()
                Button(String(localized: "Close")) { dismiss() }
            }
            MixcloudWidgetWebView(
                html: MixcloudWidget.embedHTML(key: ResonaSources.key(of: mediaId), startSeconds: startSeconds,
                                               dark: colorScheme == .dark),
                onError: { failed = true })
                .frame(height: 130)
            if failed {
                Text(MixcloudPlayback.message(for: .extractionFailed))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(16)
    }
}

private struct MixcloudWidgetWebView: UIViewRepresentable {
    let html: String
    let onError: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onError: onError) }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        config.userContentController.add(context.coordinator, name: "resonaMixcloud")
        let view = WKWebView(frame: .zero, configuration: config)
        view.isOpaque = false
        view.backgroundColor = .clear
        view.loadHTMLString(html, baseURL: URL(string: "https://www.mixcloud.com/"))
        return view
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    static func dismantleUIView(_ uiView: WKWebView, coordinator: Coordinator) {
        uiView.configuration.userContentController.removeScriptMessageHandler(forName: "resonaMixcloud")
        uiView.loadHTMLString("", baseURL: nil)
    }

    final class Coordinator: NSObject, WKScriptMessageHandler {
        let onError: () -> Void
        init(onError: @escaping () -> Void) { self.onError = onError }
        func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
            if message.body as? String == "error" { onError() }
        }
    }
}
