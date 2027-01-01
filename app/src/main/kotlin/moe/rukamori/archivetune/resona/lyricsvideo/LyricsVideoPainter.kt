/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lyricsvideo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.utils.ComposeToImage
import kotlin.math.max
import kotlin.math.sin

/** The pictures of a lyrics video: the cover and its blurred, darkened version for the background. */
class LyricsVideoArt(val cover: Bitmap?, val background: Bitmap) {
    companion object {
        private const val WIDTH = 180
        private const val HEIGHT = 320

        suspend fun load(context: Context, coverUrl: String?): LyricsVideoArt =
            withContext(Dispatchers.Default) {
                val cover =
                    coverUrl?.let {
                        val request = ImageRequest.Builder(context).data(it).size(640).allowHardware(false).build()
                        context.imageLoader.execute(request).image?.toBitmap()
                    }
                LyricsVideoArt(cover, background(cover))
            }

        private fun background(cover: Bitmap?): Bitmap {
            val small = createBitmap(WIDTH, HEIGHT)
            val canvas = Canvas(small)
            canvas.drawColor(Color.rgb(44, 44, 54))
            if (cover != null) {
                val scale = max(WIDTH / cover.width.toFloat(), HEIGHT / cover.height.toFloat())
                val matrix = Matrix().apply {
                    setScale(scale, scale)
                    postTranslate((WIDTH - cover.width * scale) / 2, (HEIGHT - cover.height * scale) / 2)
                }
                canvas.drawBitmap(cover, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
            }
            val blurred = ComposeToImage.blurBitmap(small, 46f).copy(Bitmap.Config.ARGB_8888, true)
            // White text has to stay readable on a bright cover.
            val shade = Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, HEIGHT.toFloat(), Color.argb(110, 0, 0, 0), Color.argb(165, 0, 0, 0), Shader.TileMode.CLAMP)
            }
            Canvas(blurred).drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), shade)
            return blurred
        }
    }
}

/**
 * Draws one picture of the video in a [WIDTH] x [HEIGHT] space. Used for the preview and the file,
 * one instance each: it is not thread-safe.
 */
class LyricsVideoPainter(private val clip: LyricsVideoClip, private val art: LyricsVideoArt, title: String, artist: String) {
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = -0.01f
    }
    private val lines: List<StaticLayout>
    private val tops: FloatArray

    private val headerWidth = WIDTH - 2 * MARGIN - if (art.cover != null) COVER_SIZE + COVER_GAP else 0f
    private val titleLayout = header(title, 52f, Typeface.DEFAULT_BOLD, 255)
    private val artistLayout = header(artist, 42f, Typeface.DEFAULT, 190)

    private val coverRect = RectF(MARGIN, HEADER_TOP, MARGIN + COVER_SIZE, HEADER_TOP + COVER_SIZE)
    private val coverPaint = art.cover?.let { cover ->
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                val scale = COVER_SIZE / minOf(cover.width, cover.height)
                setLocalMatrix(
                    Matrix().apply {
                        setScale(scale, scale)
                        postTranslate(
                            coverRect.centerX() - cover.width * scale / 2,
                            coverRect.centerY() - cover.height * scale / 2,
                        )
                    },
                )
            }
        }
    }
    private val backgroundPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val backgroundMatrix = Matrix()

    init {
        // Smaller letters if a line would otherwise fill the picture on its own.
        var layouts = emptyList<StaticLayout>()
        for (size in TEXT_SIZES) {
            textPaint.textSize = size
            layouts = clip.lines.map { line ->
                StaticLayout.Builder
                    .obtain(line.text, 0, line.text.length, textPaint, (WIDTH - 2 * MARGIN).toInt())
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(0f, 1.05f)
                    .setIncludePad(false)
                    .build()
            }
            if (layouts.all { it.lineCount <= 4 }) break
        }
        lines = layouts
        tops = FloatArray(lines.size)
        for (i in 1 until lines.size) tops[i] = tops[i - 1] + lines[i - 1].height + LINE_GAP
    }

    private fun header(text: String, size: Float, face: Typeface, opacity: Int): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            alpha = opacity
            textSize = size
            typeface = face
        }
        return StaticLayout.Builder
            .obtain(text, 0, text.length, paint, headerWidth.toInt())
            .setIncludePad(false)
            .setMaxLines(1)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    /** The background, slowly moving; the file draws the same with the graphics chip. */
    fun drawBackground(canvas: Canvas, songMs: Long) {
        val view = backgroundView(songMs)
        val scale = WIDTH / art.background.width * view.zoom
        backgroundMatrix.setScale(scale, scale)
        backgroundMatrix.postTranslate(WIDTH / 2 - view.centerX * WIDTH * view.zoom, HEIGHT / 2 - view.centerY * HEIGHT * view.zoom)
        canvas.drawBitmap(art.background, backgroundMatrix, backgroundPaint)
    }

    /** What part of the background picture is visible; the centre in fractions of the picture. */
    fun backgroundView(songMs: Long): BackgroundView {
        val seconds = (songMs - clip.startMs) / 1000f
        return BackgroundView(
            zoom = 1.25f + 0.06f * sin(seconds / 5f),
            centerX = 0.5f + 0.05f * sin(seconds / 3.5f),
            centerY = 0.5f + 0.05f * sin(seconds / 4.5f + 1f),
        )
    }

    class BackgroundView(val zoom: Float, val centerX: Float, val centerY: Float)

    fun drawText(canvas: Canvas, songMs: Long) {
        coverPaint?.let { canvas.drawRoundRect(coverRect, 28f, 28f, it) }
        val headerLeft = if (coverPaint != null) coverRect.right + COVER_GAP else MARGIN
        val headerHeight = titleLayout.height + 10f + artistLayout.height
        canvas.withSave {
            translate(headerLeft, coverRect.centerY() - headerHeight / 2)
            titleLayout.draw(this)
            translate(0f, titleLayout.height + 10f)
            artistLayout.draw(this)
        }

        val position = clip.linePosition(songMs)
        val from = position.toInt().coerceIn(lines.indices)
        val to = (from + 1).coerceAtMost(lines.lastIndex)
        val scroll = tops[from] + (tops[to] - tops[from]) * (position - from)
        for (i in lines.indices) {
            val top = ACTIVE_TOP + tops[i] - scroll
            if (top < LYRICS_BOTTOM && top + lines[i].height > LYRICS_TOP) drawLine(canvas, i, top, songMs)
        }
    }

    /** Row by row, so that a long line fades out towards the header and never runs into it. */
    private fun drawLine(canvas: Canvas, index: Int, top: Float, songMs: Long) {
        val layout = lines[index]
        val line = clip.lines[index]
        val light = clip.brightness(index, songMs)
        val sung = if (light > 0f) line.sungCharacters(songMs) else 0f
        for (row in 0 until layout.lineCount) {
            val rowTop = layout.getLineTop(row).toFloat()
            val rowBottom = layout.getLineBottom(row).toFloat()
            // The bottom is where apps lay their buttons.
            val visible = minOf((top + rowTop - LYRICS_TOP) / EDGE, (LYRICS_BOTTOM - top - rowBottom) / EDGE).coerceIn(0f, 1f)
            if (visible <= 0f) continue
            canvas.withSave {
                translate(MARGIN, top)
                clipRect(-MARGIN, rowTop, WIDTH - MARGIN, rowBottom)
                textPaint.alpha = (255 * visible * DIM).toInt()
                layout.draw(this)

                val start = layout.getLineStart(row)
                if (light <= 0f || sung <= start) return@withSave
                if (sung < layout.getLineEnd(row)) {
                    val edge = sungEdge(layout, row, sung)
                    if (layout.getParagraphDirection(row) == Layout.DIR_RIGHT_TO_LEFT) {
                        clipRect(edge, rowTop, WIDTH, rowBottom)
                    } else {
                        clipRect(-MARGIN, rowTop, edge, rowBottom)
                    }
                }
                // On top of the dim text, so that both together are as bright as `light` says.
                val shown = DIM + (1 - DIM) * light
                textPaint.alpha = (255 * ((shown - DIM) * visible / (1 - DIM * visible)).coerceIn(0f, 1f)).toInt()
                layout.draw(this)
            }
        }
    }

    /** Where in this row the singing has got to. */
    private fun sungEdge(layout: StaticLayout, row: Int, sung: Float): Float {
        val whole = sung.toInt()
        val here = layout.getPrimaryHorizontal(whole)
        val next =
            when {
                whole + 1 < layout.getLineEnd(row) -> layout.getPrimaryHorizontal(whole + 1)
                // The next letter is already on the next row.
                layout.getParagraphDirection(row) == Layout.DIR_RIGHT_TO_LEFT -> layout.getLineLeft(row)
                else -> layout.getLineRight(row)
            }
        return here + (next - here) * (sung - whole)
    }

    companion object {
        const val WIDTH = 1080f
        const val HEIGHT = 1920f
        private const val MARGIN = 96f
        private const val COVER_SIZE = 190f
        private const val COVER_GAP = 36f

        // The top and bottom of a portrait video are covered by the buttons of most apps.
        private const val HEADER_TOP = 270f
        private const val LYRICS_TOP = 540f
        private const val LYRICS_BOTTOM = 1560f
        private const val ACTIVE_TOP = 780f
        private const val EDGE = 110f
        private const val LINE_GAP = 52f
        private const val DIM = 0.38f
        private val TEXT_SIZES = floatArrayOf(88f, 72f, 58f)
    }
}
