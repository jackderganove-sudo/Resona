/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.recap

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.recap.RecapText

private val Paper = Color(0xFFFBF9F2)
private val PaperInk = Color(0xFF26241F)

/** Torn-off paper: small teeth at the top and the bottom. */
private val PaperShape: Shape =
    GenericShape { size, _ ->
        val teeth = 28
        val step = size.width / teeth
        val depth = step * 0.6f
        moveTo(0f, depth)
        repeat(teeth) {
            lineTo((it + 0.5f) * step, 0f)
            lineTo((it + 1) * step, depth)
        }
        lineTo(size.width, size.height - depth)
        repeat(teeth) {
            lineTo(size.width - (it + 0.5f) * step, size.height)
            lineTo(size.width - (it + 1) * step, size.height - depth)
        }
        close()
    }

/** The listening of a period as a till receipt: plays are the quantity, listening time is the price. */
@Composable
internal fun RecapReceiptView(receipt: RecapReceipt, year: Int, month: Int?, text: RecapText, modifier: Modifier = Modifier) {
    val layer = rememberGraphicsLayer()
    val share = rememberLayerSharer()
    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            Modifier
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .recordInto(layer)
                .clip(PaperShape)
                .background(Paper)
                .padding(horizontal = 20.dp, vertical = 30.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompositionLocalProvider(
                LocalTextStyle provides
                    TextStyle(color = PaperInk, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 17.sp),
            ) {
                ReceiptContent(receipt, text.period(year, month), text)
            }
        }
        ShareButton(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        ) { share(layer, "receipt_${year}_${month ?: 0}") }
    }
}

@Composable
private fun ColumnScope.ReceiptContent(receipt: RecapReceipt, period: String, text: RecapText) {
    val centered = Modifier.fillMaxWidth()
    Text(
        stringResource(R.string.app_name).uppercase(),
        centered,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.Black,
        textAlign = TextAlign.Center,
    )
    Text(stringResource(R.string.resona_recap_receipt_heading, period), centered, textAlign = TextAlign.Center)
    Text(receipt.printed.format(rememberDateFormat("ddMMyyyyHHmm")), centered, textAlign = TextAlign.Center)
    Dashes()
    ReceiptLine(
        stringResource(R.string.resona_recap_receipt_quantity),
        stringResource(R.string.resona_recap_receipt_item),
        stringResource(R.string.resona_recap_receipt_price),
        bold = true,
    )
    receipt.items.forEach { ReceiptLine("${text.number(it.plays)}×", it.title, RecapReceipt.price(it.milliseconds), it.subtitle) }
    if (receipt.otherTracks > 0L) {
        ReceiptLine(
            "${text.number(receipt.otherPlays)}×",
            stringResource(R.string.resona_recap_receipt_others, text.number(receipt.otherTracks)),
            RecapReceipt.price(receipt.otherMilliseconds),
        )
    }
    Dashes()
    TotalLine(stringResource(R.string.resona_recap_receipt_total), RecapReceipt.price(receipt.milliseconds), large = true)
    TotalLine(stringResource(R.string.resona_recap_measure_plays), text.number(receipt.plays))
    if (receipt.nightMilliseconds >= 60_000L) {
        TotalLine(stringResource(R.string.resona_recap_receipt_night), RecapReceipt.price(receipt.nightMilliseconds))
    }
    receipt.topArtist?.let { TotalLine(stringResource(R.string.resona_recap_receipt_served), it) }
    Dashes()
    Text(stringResource(R.string.resona_recap_receipt_thanks), centered, textAlign = TextAlign.Center)
    if (receipt.estimated) {
        Text(stringResource(R.string.resona_recap_estimated), centered, fontSize = 10.sp, lineHeight = 13.sp, textAlign = TextAlign.Center)
    }
    Barcode(receipt.number, Modifier.align(Alignment.CenterHorizontally))
}

@Composable
private fun ReceiptLine(quantity: String, item: String, price: String, detail: String = "", bold: Boolean = false) {
    val weight = if (bold) FontWeight.Bold else FontWeight.Normal
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(quantity, Modifier.widthIn(min = 50.dp), fontWeight = weight, maxLines = 1)
        Column(Modifier.weight(1f)) {
            Text(item, fontWeight = weight, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) {
                Text(detail, color = PaperInk.copy(alpha = 0.65f), fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(price, fontWeight = weight, maxLines = 1)
    }
}

@Composable
private fun TotalLine(label: String, value: String, large: Boolean = false) {
    val style =
        if (large) LocalTextStyle.current.copy(fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.Black) else LocalTextStyle.current
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = style)
        Text(value, Modifier.weight(1f), style = style, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Dashes() {
    Canvas(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp)) {
        drawLine(
            PaperInk.copy(alpha = 0.6f),
            Offset.Zero,
            Offset(size.width, 0f),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
        )
    }
}

/** Decoration only, no scanner format. */
@Composable
private fun Barcode(number: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(top = 6.dp).clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.width(220.dp).height(48.dp)) {
            // Each digit gives two bars and two gaps of one to four units.
            val units = number.flatMap { digit -> (digit - '0').let { listOf(1 + it % 3, 1 + it / 4, 1 + (it + 1) % 2, 2) } }
            val unit = size.width / units.sum()
            var x = 0f
            units.forEachIndexed { index, width ->
                if (index % 2 == 0) drawRect(PaperInk, Offset(x, 0f), Size(width * unit, size.height))
                x += width * unit
            }
        }
        Text(number, letterSpacing = 3.sp, fontSize = 11.sp)
    }
}
