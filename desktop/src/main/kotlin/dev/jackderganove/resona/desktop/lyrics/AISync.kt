package dev.jackderganove.resona.desktop.lyrics

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import dev.jackderganove.resona.desktop.data.Paths
import dev.jackderganove.resona.desktop.data.Track
import dev.jackderganove.resona.desktop.system.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.resona.aisync.AlignedLine
import moe.rukamori.archivetune.resona.aisync.CtcAligner
import moe.rukamori.archivetune.resona.aisync.LyricsAligner
import moe.rukamori.archivetune.resona.aisync.RecognizedWord
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sqrt

/**
 * AI lyrics sync on the desktop, same pipeline as Android:
 * 1. Lyrics in Latin script: forced alignment with the wav2vec2 CTC model (ONNX Runtime,
 *    native x86_64 inside the onnxruntime jar) + the shared CtcAligner.
 * 2. Otherwise (or no usable result): whisper.cpp (`whisper-cli`, Arch package whisper.cpp)
 *    transcribes with word timestamps; the shared LyricsAligner maps them onto the lyrics.
 * Audio: the downloaded file or the stream (yt-dlp -g), decoded by ffmpeg to 16 kHz mono.
 */
object AISync {
    sealed interface Phase {
        data object Idle : Phase
        data object Audio : Phase
        data class Model(val fraction: Double) : Phase
        data class Working(val fraction: Double, val engine: String) : Phase
        data class Done(val lrc: String, val matched: Double, val engine: String) : Phase
        data class Failed(val reason: String) : Phase
    }

    const val CTC_URL = "https://huggingface.co/onnx-community/wav2vec2-base-960h-ONNX/resolve/main/onnx/model_int8.onnx"
    const val WHISPER_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin"
    private const val WINDOW = 30 * 16_000

    private val modelDir get() = File(Paths.dataDir, "models").apply { mkdirs() }

    fun whisperBinary(): String? =
        listOf("whisper-cli", "whisper-cpp", "whisper.cpp").firstNotNullOfOrNull(Platform::findTool)

    fun suitsCtc(texts: List<String>): Boolean {
        val letters = texts.joinToString("").filter { it.isLetter() }
        if (letters.length < 20) return false
        return CtcAligner.letters(letters).size >= letters.length * 0.8
    }

    suspend fun run(t: Track, localFile: String?, texts: List<String>, durationS: Double, onPhase: (Phase) -> Unit): Phase {
        if (texts.size < 2) return Phase.Failed("no lyrics").also(onPhase)
        return try {
            onPhase(Phase.Audio)
            val audio = withContext(Dispatchers.IO) { decode(localFile ?: streamUrl(t)) }
            val total = maxOf(durationS, audio.size / 16_000.0)
            if (suitsCtc(texts)) {
                val words = runCatching { ctc(audio, texts, onPhase) }.getOrNull()
                if (words != null && words.isNotEmpty()) {
                    val a = LyricsAligner.align(texts, words, total)
                    if (a.matchedRatio >= 0.3) return Phase.Done(serialize(a.lines), a.matchedRatio, "CTC").also(onPhase)
                }
            }
            val bin = whisperBinary() ?: return Phase.Failed(if (Platform.isMac) "whisper.cpp fehlt (brew install whisper-cpp)" else "whisper.cpp fehlt (sudo pacman -S whisper.cpp)").also(onPhase)
            val words = whisper(bin, audio, onPhase)
            if (words.isEmpty()) return Phase.Failed("no words").also(onPhase)
            val a = LyricsAligner.align(texts, words, total)
            if (a.matchedRatio < 0.3) return Phase.Failed("low match ${(a.matchedRatio * 100).toInt()} %").also(onPhase)
            Phase.Done(serialize(a.lines), a.matchedRatio, "Whisper").also(onPhase)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Phase.Failed(e.message ?: e.javaClass.simpleName).also(onPhase)
        }
    }

    fun serialize(lines: List<AlignedLine>): String =
        lines.filter { it.startTime != null }.joinToString("\n") { line ->
            val words = line.words
            val body = if (words.isNullOrEmpty()) line.text else words.joinToString(" ") { "<" + LyricsParser.stamp(it.start) + ">" + it.text }
            "[" + LyricsParser.stamp(line.startTime!!) + "]" + body
        }

    private fun streamUrl(t: Track): String {
        val url = if (t.source == "youtube") "https://music.youtube.com/watch?v=${t.id}" else t.webUrl ?: error("no URL")
        val p = Platform.process(listOf("yt-dlp", "-f", "bestaudio", "-g", "--no-playlist", url)).redirectErrorStream(false).start()
        val out = p.inputStream.bufferedReader().readText().trim().lines().lastOrNull().orEmpty()
        p.waitFor(60, TimeUnit.SECONDS)
        require(out.startsWith("http")) { "yt-dlp gave no stream" }
        return out
    }

    /** ffmpeg → 16 kHz mono float32. */
    fun decode(input: String): FloatArray {
        val p = Platform.process(listOf("ffmpeg", "-v", "error", "-i", input, "-ac", "1", "-ar", "16000", "-f", "f32le", "-")).start()
        val bytes = p.inputStream.readBytes()
        p.waitFor(5, TimeUnit.MINUTES)
        require(bytes.size > 16_000 * 4) { "ffmpeg decoded nothing" }
        val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(fb.remaining()).also { fb.get(it) }
    }

    private suspend fun download(url: String, target: File, onPhase: (Phase) -> Unit) {
        if (target.isFile && target.length() > 1_000_000) return
        val tmp = File(target.parentFile, target.name + ".part")
        val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.ALWAYS).build()
        val res = client.send(HttpRequest.newBuilder(URI(url)).GET().build(), HttpResponse.BodyHandlers.ofInputStream())
        require(res.statusCode() == 200) { "model download HTTP ${res.statusCode()}" }
        val total = res.headers().firstValueAsLong("content-length").orElse(-1)
        res.body().use { input ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                var done = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0) onPhase(Phase.Model(done.toDouble() / total))
                }
            }
        }
        tmp.renameTo(target)
    }

    private suspend fun ctc(audio: FloatArray, texts: List<String>, onPhase: (Phase) -> Unit): List<RecognizedWord> {
        val model = File(modelDir, "wav2vec2-base-960h-int8.onnx")
        download(CTC_URL, model, onPhase)
        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 8)) }
        val frames = ArrayList<FloatArray>(audio.size / 320 + 1)
        env.createSession(model.path, opts).use { session ->
            val input = session.inputNames.first()
            var offset = 0
            while (offset < audio.size) {
                currentCoroutineContext().ensureActive()
                val piece = normalized(audio, offset, min(audio.size, offset + WINDOW))
                OnnxTensor.createTensor(env, FloatBuffer.wrap(piece), longArrayOf(1, piece.size.toLong())).use { tensor ->
                    session.run(mapOf(input to tensor)).use { result ->
                        val logits = result[0] as OnnxTensor
                        val shape = logits.info.shape
                        val buffer = logits.floatBuffer
                        repeat(shape[1].toInt()) {
                            val row = FloatArray(shape[2].toInt())
                            buffer.get(row)
                            frames += logSoftmax(row)
                        }
                    }
                }
                offset += WINDOW
                onPhase(Phase.Working(min(1.0, offset.toDouble() / audio.size), "CTC"))
            }
        }
        val lyricWords = texts.flatMap { it.split(Regex("\\s+")) }.filter { it.isNotBlank() }
        return CtcAligner.words(frames.toTypedArray(), lyricWords, 0.05)
    }

    private fun normalized(audio: FloatArray, from: Int, to: Int): FloatArray {
        val count = (to - from).coerceAtLeast(1)
        var mean = 0.0
        for (i in from until to) mean += audio[i]
        mean /= count
        var variance = 0.0
        for (i in from until to) variance += (audio[i] - mean) * (audio[i] - mean)
        val scale = sqrt(variance / count + 1e-7)
        return FloatArray(to - from) { ((audio[from + it] - mean) / scale).toFloat() }
    }

    private fun logSoftmax(row: FloatArray): FloatArray {
        var top = Float.NEGATIVE_INFINITY
        for (v in row) if (v > top) top = v
        var sum = 0.0
        for (v in row) sum += exp((v - top).toDouble())
        val log = ln(sum).toFloat()
        return FloatArray(row.size) { row[it] - top - log }
    }

    private suspend fun whisper(bin: String, audio: FloatArray, onPhase: (Phase) -> Unit): List<RecognizedWord> {
        val model = File(modelDir, "ggml-base.bin")
        download(WHISPER_URL, model, onPhase)
        val dir = File(Paths.cacheDir, "aisync").apply { mkdirs() }
        val wav = File(dir, "in.wav")
        writeWav(wav, audio)
        val outBase = File(dir, "out")
        onPhase(Phase.Working(0.0, "Whisper"))
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 8).toString()
        val p = ProcessBuilder(bin, "-m", model.path, "-f", wav.path, "-l", "auto", "-t", threads, "-ml", "1", "-sow", "-oj", "-of", outBase.path, "-np")
            .redirectErrorStream(true).start()
        withContext(Dispatchers.IO) {
            p.inputStream.bufferedReader().forEachLine { }
            p.waitFor(30, TimeUnit.MINUTES)
        }
        val json = File(outBase.path + ".json").takeIf { it.isFile }?.readText() ?: error("whisper gave no output")
        return parseWhisperJson(json)
    }

    /** whisper.cpp `-oj -ml 1`: one segment per word with offsets in ms. */
    fun parseWhisperJson(json: String): List<RecognizedWord> {
        val root = kotlinx.serialization.json.Json.parseToJsonElement(json)
        val segs = (root as kotlinx.serialization.json.JsonObject)["transcription"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return segs.mapNotNull { s ->
            val o = s as kotlinx.serialization.json.JsonObject
            val text = (o["text"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim().orEmpty()
            val off = o["offsets"] as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val from = (off["from"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull() ?: return@mapNotNull null
            val to = (off["to"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull() ?: return@mapNotNull null
            if (text.isEmpty() || text.startsWith("[")) null else RecognizedWord(text, from / 1000, to / 1000)
        }
    }

    private fun writeWav(f: File, audio: FloatArray) {
        val data = ByteBuffer.allocate(audio.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in audio) data.putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + data.capacity()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(16_000).putInt(32_000).putShort(2).putShort(16).put("data".toByteArray()).putInt(data.capacity())
        f.outputStream().use {
            it.write(h.array())
            it.write(data.array())
        }
    }

    @Suppress("unused")
    private fun fmt(v: Double) = String.format(Locale.ROOT, "%.2f", v)
}
