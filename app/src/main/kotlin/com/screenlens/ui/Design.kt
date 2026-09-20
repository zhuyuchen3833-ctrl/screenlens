package com.screenlens.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.screenlens.ui.theme.Palette

/**
 * The shared visual language.
 *
 * Everything on screen is built from these pieces so the app looks like one instrument rather than a
 * pile of forms: a dark canvas, thin blue-grey borders, one cool accent reserved for "live", and
 * monospace for anything measured.
 */

/** The canvas: a deep vertical gradient with a single soft accent bloom at the top. */
@Composable
fun ScreenBackground(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to Palette.BackgroundElevated,
                    0.35f to Palette.Background,
                    1f to Color(0xFF05070C),
                ),
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Palette.Accent.copy(alpha = 0.10f), Color.Transparent),
                        radius = 900f,
                    ),
                ),
        )
        content()
    }
}

/** A bordered panel. The border is what makes a dark interface readable without shadows. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Palette.Surface)
            .border(
                width = 1.dp,
                color = accent?.copy(alpha = 0.45f) ?: Palette.Border,
                shape = RoundedCornerShape(18.dp),
            )
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** A small uppercase label with an accent tick, used to head a panel. */
@Composable
fun PanelLabel(text: String, accent: Color = Palette.Accent) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(width = 3.dp, height = 12.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(accent),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text.uppercase(),
            color = Palette.Muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.2.sp,
        )
    }
}

/** Body copy. */
@Composable
fun Body(text: String, color: Color = Palette.Muted) {
    Text(text = text, color = color, fontSize = 13.sp, lineHeight = 19.sp)
}

/** A measured value. Monospace, so a changing number does not jitter. */
@Composable
fun Value(text: String, color: Color = Palette.OnSurface) {
    Text(text = text, color = color, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
}

/** Label on the left, value on the right, aligned down the panel. */
@Composable
fun MetricRow(label: String, value: String, valueColor: Color = Palette.OnSurface) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = Palette.Muted, fontSize = 13.sp)
        Text(text = value, color = valueColor, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
    }
}

/** A state light. The halo is what reads as "live" at a glance. */
@Composable
fun StatusDot(active: Boolean, onColor: Color = Palette.Success) {
    val color = if (active) onColor else Palette.Faint
    Box(contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = if (active) 0.18f else 0f)),
        )
        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(color))
    }
}

/** A compact state pill, e.g. the engine in use. */
@Composable
fun Chip(text: String, tone: Color = Palette.Accent) {
    Text(
        text = text.uppercase(),
        color = tone,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.9.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(tone.copy(alpha = 0.12f))
            .border(1.dp, tone.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** A chip the user can pick, used for the engine and the model pack. */
@Composable
fun SelectableChip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    tone: Color = Palette.Accent,
    onClick: () -> Unit,
) {
    Text(
        text = text,
        color = if (selected) tone else Palette.Muted,
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) tone.copy(alpha = 0.14f) else Color.Transparent)
            .border(
                1.dp,
                if (selected) tone.copy(alpha = 0.55f) else Palette.Border,
                RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

/**
 * A tappable row that leads to a secondary screen.
 *
 * Secondary screens are reached from here rather than being stacked on the home screen, which is the
 * point of the layout: the home screen answers "is it ready and what do I press", and everything that
 * needs reading sits one level down.
 */
@Composable
fun NavRow(
    title: String,
    subtitle: String,
    trailing: String? = null,
    tone: Color = Palette.Accent,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = 3.dp, height = 30.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(tone.copy(alpha = 0.5f)),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = Palette.OnSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(text = subtitle, color = Palette.Muted, fontSize = 12.sp)
        }
        if (trailing != null) {
            Text(
                text = trailing,
                color = tone,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(text = "\u203A", color = Palette.Faint, fontSize = 20.sp)
    }
}

/**
 * The app's only button.
 *
 * Material's default button is a large filled pill in the theme's primary colour; against this
 * palette that produced enormous green lozenges that swallowed the panels. This is deliberately
 * quieter: a dark surface, a thin border, and the accent used for the label rather than the fill,
 * so a screen with six buttons still reads as a control surface rather than a wall of colour.
 */
@Composable
fun ActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: Color = Palette.Accent,
    filled: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val resolved = if (enabled) tone else Palette.Faint
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (filled && enabled) tone.copy(alpha = 0.9f) else tone.copy(alpha = 0.10f))
            .border(
                1.dp,
                if (enabled) tone.copy(alpha = if (filled) 0f else 0.40f) else Palette.Border,
                RoundedCornerShape(10.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides
                if (filled && enabled) Color(0xFF04140F) else resolved,
        ) {
            content()
        }
    }
}

/**
 * A text field that belongs in a dark panel.
 *
 * Material's outlined field draws its own container and label treatment, which fought the panel
 * borders. This keeps the same call shape so callers did not have to change.
 */
@Composable
fun ActionField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
) {
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        textStyle = androidx.compose.ui.text.TextStyle(
            color = Palette.OnSurface,
            fontSize = 14.sp,
        ),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(Palette.Accent),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.BackgroundElevated)
            .border(1.dp, Palette.Border, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        decorationBox = { inner ->
            Column {
                Text(
                    text = label.uppercase(),
                    color = Palette.Faint,
                    fontSize = 10.sp,
                    letterSpacing = 0.8.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(3.dp))
                inner()
            }
        },
    )
}

/**
 * The pair chooser, shared by the home screen and the translation settings.
 *
 * Exactly one pair is shown, and tapping it moves to the next. There is nothing else to choose: a pair
 * reverses by itself, so a direction is never picked, and the installed packs are an implementation
 * detail - listing them turns a screen about what the app will do into a screen about which files
 * happen to be present.
 *
 * Being one composable used in both places is the point. Two copies of this would eventually show two
 * different pairs, which is exactly what happened.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PairSelector(context: android.content.Context, modifier: Modifier = Modifier) {
    val packs = androidx.compose.runtime.remember(
        com.screenlens.translate.TranslationStore.engineChoice,
        com.screenlens.translate.TranslationStore.preferredDirection,
    ) { com.screenlens.translate.offline.InstalledPacks.scan(context) }

    if (packs.isEmpty()) {
        Body(androidx.compose.ui.res.stringResource(com.screenlens.R.string.engine_offline_none))
        return
    }

    // Only real directions, and one of them is always in force.
    //
    // There is deliberately no "automatic" entry: the direction determines which OCR model runs, and
    // that has to be known before there is any text to detect a language from. Guessing it was tried
    // and failed in both directions. When nothing is stored yet, the first direction that produces the
    // device's language is used, so the app always has one.
    val options = com.screenlens.translate.LanguageRouter.availableDirections(packs)
    val deviceLanguage = com.screenlens.translate.TranslationStore.deviceLanguage()
    val fallback = options.firstOrNull { it.first.endsWith("->" + deviceLanguage) }
        ?: options.first()
    val selected = options.firstOrNull {
        it.first == com.screenlens.translate.TranslationStore.preferredDirection
    } ?: fallback

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = androidx.compose.ui.res.stringResource(com.screenlens.R.string.direction_label),
            color = Palette.Muted,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(6.dp))

        // Every direction is visible and directly tappable.
        //
        // This replaced a single row that cycled through the options on each tap, which was unusable:
        // five options existed, none of them were listed, and the only feedback was the label changing
        // under the finger. Landing on the wrong one - and being unable to tell - is what "no matter
        // how I switch it, it always translates Chinese into Japanese" turned out to be.
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            options.forEach { option ->
                SelectableChip(
                    text = option.second,
                    selected = option.first == selected.first,
                    tone = if (option.first.isEmpty()) Palette.Accent else Palette.Violet,
                    onClick = {
                        com.screenlens.translate.TranslationStore
                            .setPreferredDirection(context, option.first)
                    },
                )
            }
        }
    }
}

/** A thin divider that matches the panel borders. */
@Composable
fun Hairline() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Palette.Border),
    )
}

/** The header bar for a secondary screen. */
@Composable
fun ScreenHeader(title: String, subtitle: String? = null, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, Palette.Border, RoundedCornerShape(10.dp))
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "\u2039", color = Palette.OnSurface, fontSize = 20.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = title,
                color = Palette.OnSurface,
                style = MaterialTheme.typography.titleMedium,
            )
            if (subtitle != null) {
                Text(text = subtitle, color = Palette.Muted, fontSize = 12.sp)
            }
        }
    }
}
