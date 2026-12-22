/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.karaoke

import android.content.Context
import moe.rukamori.archivetune.resona.aisync.WhisperModels
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * The separation model UVR_MDXNET_9482 (Ultimate Vocal Remover), loaded once from its original
 * place. Its time axis is fixed in two spots of the file; they are halved here from 256 to 128
 * frames, which needs about 40 % less memory and halves the wait at the start.
 */
internal object KaraokeModel {
    private const val URL =
        "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/UVR_MDXNET_9482.onnx"
    const val APPROX_MB = 30
    const val ORIGINAL_SHA256 = "f4f365207c56deb115bceedff3ad8fe98a751c745f9e370cecec6226b8b47184"
    const val PATCHED_SHA256 = "9fbb20d3604239fca7257adb8785f715edcf38828043be0613c56ff4e23ac71b"
    private val FRAME_FIELDS = longArrayOf(29_704_384L, 29_704_430L)

    fun file(context: Context): File = File(context.filesDir, "karaoke/uvr-mdxnet-9482-t128.onnx")

    fun isInstalled(context: Context): Boolean = file(context).length() > 0

    suspend fun install(context: Context, onProgress: (Double) -> Unit) {
        val target = file(context)
        val download = File(target.parentFile, "download.onnx")
        try {
            WhisperModels.downloadUrl(context, URL, download, APPROX_MB, onProgress)
            prepare(download)
            check(download.renameTo(target)) { "could not store the model" }
        } finally {
            download.delete()
        }
    }

    /** Checks the download and sets the shorter time axis; throws if the file is not the known one. */
    fun prepare(file: File) {
        check(sha256(file) == ORIGINAL_SHA256) { "unexpected model file" }
        RandomAccessFile(file, "rw").use { access ->
            for (field in FRAME_FIELDS) {
                access.seek(field)
                access.write(byteArrayOf(0x80.toByte(), 0x01))
            }
        }
        check(sha256(file) == PATCHED_SHA256) { "model could not be prepared" }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
