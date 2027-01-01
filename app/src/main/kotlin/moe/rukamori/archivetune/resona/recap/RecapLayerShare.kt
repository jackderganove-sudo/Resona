/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.recap

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import coil3.request.ImageRequest
import coil3.request.allowHardware
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.player.rememberOfflineArtworkImageRequest
import moe.rukamori.archivetune.utils.reportException
import java.io.File
import java.util.UUID

/** Records what is drawn here, so the same picture can be shared. */
internal fun Modifier.recordInto(layer: GraphicsLayer): Modifier =
    drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
    }

/** Covers on shareable pictures: hardware bitmaps cannot be copied on older Android versions. */
@Composable
internal fun rememberShareableArtwork(url: String?): ImageRequest? {
    val request = rememberOfflineArtworkImageRequest(url)
    return remember(request) { request?.newBuilder()?.allowHardware(false)?.build() }
}

/** Shares a recorded layer as PNG. */
@Composable
internal fun rememberLayerSharer(): (GraphicsLayer, String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(context, scope) {
        { layer, name ->
            scope.launch {
                try {
                    val bitmap = layer.toImageBitmap().asAndroidBitmap()
                    val uri =
                        withContext(Dispatchers.IO) {
                            val directory = File(context.cacheDir, "recap")
                            check(directory.isDirectory || directory.mkdirs())
                            directory
                                .listFiles()
                                ?.filter { it.lastModified() < System.currentTimeMillis() - 86_400_000L }
                                ?.forEach { it.delete() }
                            val file = File(directory, "${name}_${UUID.randomUUID()}.png")
                            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                            FileProvider.getUriForFile(context, "${context.packageName}.FileProvider", file)
                        }
                    val intent =
                        Intent(Intent.ACTION_SEND).apply {
                            type = "image/png"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri(null, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_summary)))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    reportException(failure)
                    Toast.makeText(context, R.string.recap_share_error, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
