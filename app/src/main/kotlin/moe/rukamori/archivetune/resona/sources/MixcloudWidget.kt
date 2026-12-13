/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sources

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import moe.rukamori.archivetune.R
import java.net.URLEncoder

/**
 * Round 17 point 2: fallback when the stream extraction fails – the official Mixcloud
 * widget (embedded, visible as Mixcloud requires), driven by its JS API
 * (widget.mixcloud.com/media/js/widgetApi.js): start at the position Resona had reached.
 * Audio then runs inside the widget, without Resona's EQ/crossfade.
 */
object MixcloudWidget {
    fun embedHtml(key: String, startSeconds: Int, dark: Boolean): String {
        val feed = URLEncoder.encode(MixcloudKeys.normalize(key), "UTF-8")
        val light = if (dark) "0" else "1"
        return """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;background:transparent}iframe{border:0;width:100%;height:120px}</style></head><body>
<iframe id="mc" allow="autoplay" src="https://player-widget.mixcloud.com/widget/iframe/?hide_cover=1&mini=1&light=$light&autoplay=1&feed=$feed"></iframe>
<script src="https://widget.mixcloud.com/media/js/widgetApi.js"></script>
<script>
var w = Mixcloud.PlayerWidget(document.getElementById('mc'));
w.ready.then(function(){
  w.play().then(function(){ if ($startSeconds > 0) w.seek($startSeconds); });
  w.events.error.on(function(){ if (window.ResonaMixcloud) ResonaMixcloud.onError(); });
  w.events.progress.on(function(p){ if (window.ResonaMixcloud) ResonaMixcloud.onProgress(p); });
});
</script></body></html>"""
    }
}

/** Key helpers shared with the player ("/user/slug/"). */
object MixcloudKeys {
    fun normalize(keyOrUrl: String): String =
        moe.rukamori.archivetune.sources.mixcloud.MixcloudSource.normalizeKey(keyOrUrl)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MixcloudWidgetDialog(
    mediaId: String,
    title: String?,
    startSeconds: Int,
    dark: Boolean,
    onDismiss: () -> Unit,
) {
    var widgetFailed by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) { onDispose { webView?.destroy() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title ?: stringResource(R.string.resona_mixcloud_widget_fallback)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AndroidView(
                    modifier = Modifier.fillMaxWidth().height(130.dp).padding(top = 4.dp),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            settings.domStorageEnabled = true
                            setBackgroundColor(android.graphics.Color.TRANSPARENT)
                            webViewClient = WebViewClient()
                            webChromeClient = WebChromeClient()
                            addJavascriptInterface(
                                object {
                                    @JavascriptInterface fun onError() { widgetFailed = true }
                                    @JavascriptInterface fun onProgress(@Suppress("UNUSED_PARAMETER") p: Double) {}
                                },
                                "ResonaMixcloud",
                            )
                            loadDataWithBaseURL(
                                "https://www.mixcloud.com/",
                                MixcloudWidget.embedHtml(ResonaSources.keyOf(mediaId), startSeconds, dark),
                                "text/html", "utf-8", null,
                            )
                            webView = this
                        }
                    },
                )
                if (widgetFailed) Text(stringResource(R.string.resona_mixcloud_error_extraction))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}
