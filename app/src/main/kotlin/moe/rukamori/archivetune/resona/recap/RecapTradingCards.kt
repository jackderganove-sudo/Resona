/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.recap

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.recap.RecapText

/** Cards are laid out at this size and scaled, so small, large and shared cards look the same. */
private const val CARD_WIDTH = 300
private const val CARD_HEIGHT = 450

private val HoloColors =
    listOf(
        Color(0xFFFF9AD5), Color(0xFFFFD27A), Color(0xFFB8F59A), Color(0xFF7FE8F2), Color(0xFFA9A5FF), Color(0xFFFF9AD5),
    )

private fun RecapCardTier?.frame(): List<Color> =
    when (this) {
        null -> listOf(Color(0xFF4A4C52), Color(0xFF33353A))
        RecapCardTier.BRONZE -> listOf(Color(0xFFE0A070), Color(0xFF9A5B34), Color(0xFFD08A58))
        RecapCardTier.SILVER -> listOf(Color(0xFFF2F5F9), Color(0xFF98A2B0), Color(0xFFDDE3EA))
        RecapCardTier.GOLD -> listOf(Color(0xFFFFEBA0), Color(0xFFC98F22), Color(0xFFFBD765))
        RecapCardTier.HOLO -> HoloColors
    }

private fun RecapCardKind.icon(): Int =
    when (this) {
        RecapCardKind.ARTIST -> R.drawable.artist
        RecapCardKind.SONG -> R.drawable.music_note
        RecapCardKind.ALBUM -> R.drawable.album
        RecapCardKind.TIME -> R.drawable.timer
        RecapCardKind.MARATHON -> R.drawable.bolt
        RecapCardKind.STREAK -> R.drawable.fire
        RecapCardKind.NIGHT -> R.drawable.bedtime
        RecapCardKind.MORNING -> R.drawable.coffee
        RecapCardKind.LOOP -> R.drawable.repeat_one
        RecapCardKind.LOYAL -> R.drawable.favorite
        RecapCardKind.DISCOVERY -> R.drawable.explore_outlined
        RecapCardKind.VARIETY -> R.drawable.palette
    }

/** Background of the picture area for cards without a cover. */
private fun RecapCardKind.scene(): List<Color> =
    when (this) {
        RecapCardKind.NIGHT -> listOf(Color(0xFF141B4D), Color(0xFF4B3A8C))
        RecapCardKind.MORNING -> listOf(Color(0xFFF2994A), Color(0xFFE2608A))
        RecapCardKind.STREAK -> listOf(Color(0xFFE0453A), Color(0xFFF08A2C))
        RecapCardKind.MARATHON -> listOf(Color(0xFF6A3DE8), Color(0xFFC13FB8))
        RecapCardKind.DISCOVERY -> listOf(Color(0xFF0E7C7B), Color(0xFF3FA66B))
        RecapCardKind.VARIETY -> listOf(Color(0xFFC2397A), Color(0xFF5B5BD6))
        else -> listOf(Color(0xFF2A5BD0), Color(0xFF2FA7C9))
    }

@Composable
private fun RecapCardKind.title(): String =
    stringResource(
        when (this) {
            RecapCardKind.ARTIST -> R.string.recap_top_artist
            RecapCardKind.SONG -> R.string.recap_top_song
            RecapCardKind.ALBUM -> R.string.recap_top_album
            RecapCardKind.TIME -> R.string.resona_recap_card_time
            RecapCardKind.MARATHON -> R.string.resona_recap_card_marathon
            RecapCardKind.STREAK -> R.string.resona_recap_card_streak
            RecapCardKind.NIGHT -> R.string.resona_recap_card_night
            RecapCardKind.MORNING -> R.string.resona_recap_card_morning
            RecapCardKind.LOOP -> R.string.resona_recap_card_loop
            RecapCardKind.LOYAL -> R.string.resona_recap_card_loyal
            RecapCardKind.DISCOVERY -> R.string.resona_recap_card_discovery
            RecapCardKind.VARIETY -> R.string.resona_recap_card_variety
        },
    )

@Composable
private fun RecapCardKind.meaning(): String =
    stringResource(
        when (this) {
            RecapCardKind.ARTIST -> R.string.resona_recap_card_artist_desc
            RecapCardKind.SONG -> R.string.resona_recap_card_song_desc
            RecapCardKind.ALBUM -> R.string.resona_recap_card_album_desc
            RecapCardKind.TIME -> R.string.resona_recap_card_time_desc
            RecapCardKind.MARATHON -> R.string.resona_recap_card_marathon_desc
            RecapCardKind.STREAK -> R.string.resona_recap_card_streak_desc
            RecapCardKind.NIGHT -> R.string.resona_recap_card_night_desc
            RecapCardKind.MORNING -> R.string.resona_recap_card_morning_desc
            RecapCardKind.LOOP -> R.string.resona_recap_card_loop_desc
            RecapCardKind.LOYAL -> R.string.resona_recap_card_loyal_desc
            RecapCardKind.DISCOVERY -> R.string.resona_recap_card_discovery_desc
            RecapCardKind.VARIETY -> R.string.resona_recap_card_variety_desc
        },
    )

@Composable
private fun RecapCardKind.format(value: Long, text: RecapText): String =
    when {
        isTime -> recapTime(value)
        this == RecapCardKind.STREAK -> text.days(value.toInt())
        this == RecapCardKind.LOYAL -> pluralStringResource(R.plurals.resona_recap_months, value.toInt(), value.toInt())
        this == RecapCardKind.DISCOVERY -> pluralStringResource(R.plurals.resona_recap_artists, value.toInt(), text.number(value))
        this == RecapCardKind.VARIETY -> pluralStringResource(R.plurals.resona_recap_tracks, value.toInt(), text.number(value))
        else -> text.plays(value)
    }

@Composable
private fun RecapCardTier.label(): String =
    stringResource(
        when (this) {
            RecapCardTier.BRONZE -> R.string.resona_recap_tier_bronze
            RecapCardTier.SILVER -> R.string.resona_recap_tier_silver
            RecapCardTier.GOLD -> R.string.resona_recap_tier_gold
            RecapCardTier.HOLO -> R.string.resona_recap_tier_holo
        },
    )

/** What is still missing for the next tier, null when there is none left. */
@Composable
private fun RecapCard.goal(text: RecapText): String? {
    if (!countable) return stringResource(R.string.resona_recap_card_first_year)
    val next = nextTier ?: return null
    return stringResource(R.string.resona_recap_card_goal, next.label(), kind.format(nextGoal ?: return null, text))
}

/** All cards of the year in a row; tapping one shows it large. */
@Composable
internal fun RecapCardShelf(cards: List<RecapCard>, year: Int, text: RecapText, modifier: Modifier = Modifier) {
    var open by rememberSaveable(year) { mutableStateOf<RecapCardKind?>(null) }
    Column(modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(R.string.resona_recap_cards_count, cards.count { it.tier != null }, cards.size),
            Modifier.padding(horizontal = 20.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(cards, key = { it.kind.name }, contentType = { "card" }) { card ->
                TradingCard(
                    card,
                    year,
                    text,
                    width = 156.dp,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) { open = card.kind },
                )
            }
        }
    }
    cards.firstOrNull { it.kind == open }?.let { card -> TradingCardDialog(card, year, text) { open = null } }
}

@Composable
private fun TradingCard(
    card: RecapCard,
    year: Int,
    text: RecapText,
    width: Dp,
    modifier: Modifier = Modifier,
    light: () -> Offset = { Offset(0.3f, 0.2f) },
) {
    val value = card.kind.format(card.value, text)
    val goal = card.goal(text)
    val description =
        listOfNotNull(
            card.kind.title(),
            card.tier?.label() ?: stringResource(R.string.resona_recap_card_locked),
            card.entry?.title,
            value.takeIf { card.countable },
            goal,
        ).joinToString(", ")
    val density = LocalDensity.current
    Box(modifier.size(width, width * (CARD_HEIGHT.toFloat() / CARD_WIDTH)).clearAndSetSemantics { contentDescription = description }) {
        CompositionLocalProvider(LocalDensity provides Density(density.density * (width.value / CARD_WIDTH), 1f)) {
            CardFace(card, year, value, goal, text, light)
        }
    }
}

@Composable
private fun CardFace(card: RecapCard, year: Int, value: String, goal: String?, text: RecapText, light: () -> Offset) {
    val tier = card.tier
    val collected = tier != null
    val frame = tier.frame()
    val art = if (collected) card.entry?.artwork else null
    Box(
        Modifier
            .size(CARD_WIDTH.dp, CARD_HEIGHT.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(frame))
            .padding(10.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF17181C)),
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(236.dp)
                    .background(
                        Brush.linearGradient(if (collected) card.kind.scene() else listOf(Color(0xFF2B2D32), Color(0xFF1F2024))),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(if (collected) card.kind.icon() else R.drawable.lock),
                    null,
                    Modifier.size(if (collected) 128.dp else 84.dp),
                    tint = Color.White.copy(alpha = if (collected) 0.92f else 0.35f),
                )
                if (art != null) {
                    AsyncImage(rememberShareableArtwork(art), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                }
                Text(
                    year.toString(),
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 12.dp, vertical = 3.dp),
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Column(
                Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    card.kind.title(),
                    color = Color.White.copy(alpha = if (collected) 1f else 0.7f),
                    fontSize = 27.sp,
                    lineHeight = 31.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (collected) card.entry?.title ?: card.kind.meaning() else goal.orEmpty(),
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 20.sp,
                    lineHeight = 24.sp,
                    maxLines = if (collected) 2 else 4,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                if (collected) {
                    Text(
                        value,
                        color = frame.first(),
                        fontSize = 29.sp,
                        lineHeight = 34.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tier?.label().orEmpty(),
                        Modifier.weight(1f),
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Text(
                        "${text.number(card.kind.ordinal + 1L)}/${text.number(RecapCardKind.entries.size.toLong())}",
                        color = Color.White.copy(alpha = 0.5f),
                        fontSize = 18.sp,
                    )
                }
            }
        }
        if (tier == RecapCardTier.GOLD || tier == RecapCardTier.HOLO) {
            Box(
                Modifier.matchParentSize().drawWithContent {
                    val at = light()
                    val start = Offset((at.x * 2f - 1f) * size.width, (at.y * 2f - 1f) * size.height)
                    val shine =
                        if (tier == RecapCardTier.HOLO) {
                            HoloColors.map { it.copy(alpha = 0.2f) }
                        } else {
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.22f), Color.Transparent)
                        }
                    drawRect(
                        Brush.linearGradient(shine, start, start + Offset(size.width, size.height), TileMode.Mirror),
                        blendMode = BlendMode.Screen,
                    )
                },
            )
        }
    }
}

/** One card large: it tilts under the finger and can be shared. */
@Composable
private fun TradingCardDialog(card: RecapCard, year: Int, text: RecapText, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val layer = rememberGraphicsLayer()
        val share = rememberLayerSharer()
        val scope = rememberCoroutineScope()
        // -1..1 in both directions, 0 at rest.
        val tilt = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss)
                .safeDrawingPadding(),
            contentAlignment = Alignment.Center,
        ) {
            val width = minOf(maxWidth - 64.dp, (maxHeight - 200.dp) * (CARD_WIDTH.toFloat() / CARD_HEIGHT), 340.dp).coerceAtLeast(140.dp)
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                TradingCard(
                    card,
                    year,
                    text,
                    width,
                    Modifier
                        .pointerInput(Unit) {
                            val settle: () -> Unit = {
                                scope.launch { tilt.animateTo(Offset.Zero, spring(dampingRatio = 0.5f, stiffness = 180f)) }
                            }
                            detectDragGestures(onDragEnd = settle, onDragCancel = settle) { change, _ ->
                                change.consume()
                                val x = (change.position.x / size.width * 2f - 1f).coerceIn(-1f, 1f)
                                val y = (change.position.y / size.height * 2f - 1f).coerceIn(-1f, 1f)
                                scope.launch { tilt.snapTo(Offset(x, y)) }
                            }
                        }.graphicsLayer {
                            rotationY = tilt.value.x * 16f
                            rotationX = -tilt.value.y * 12f
                            cameraDistance = 14f * density
                        }.recordInto(layer),
                    light = { Offset(0.3f + tilt.value.x * 0.5f, 0.2f + tilt.value.y * 0.5f) },
                )
                Text(
                    listOfNotNull(
                        card.kind.meaning(),
                        card.day?.format(rememberDateFormat("dMMMMyyyy")),
                        card.goal(text),
                    ).joinToString("\n"),
                    Modifier.widthIn(max = 340.dp),
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
                if (card.tier != null) {
                    ShareButton(Color.White, Color(0xFF1C1C1E)) { share(layer, "card_${year}_${card.kind.name}") }
                }
            }
        }
    }
}

@Composable
internal fun ShareButton(container: Color, content: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = modifier, shape = CircleShape, color = container, contentColor = content) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(painterResource(R.drawable.share), null, Modifier.size(20.dp))
            Text(stringResource(R.string.share), fontWeight = FontWeight.SemiBold)
        }
    }
}
