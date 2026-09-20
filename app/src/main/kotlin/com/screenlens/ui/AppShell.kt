package com.screenlens.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.screenlens.R
import com.screenlens.diagnostics.DeviceAudit
import com.screenlens.ocr.OcrStore
import com.screenlens.service.ScreenLensAccessibilityService
import com.screenlens.settings.TriggerMode
import com.screenlens.settings.TriggerModeStore
import com.screenlens.translate.EngineBadge
import com.screenlens.translate.TranslationEngineChoice
import com.screenlens.translate.TranslationStore
import com.screenlens.ui.theme.Palette
import com.screenlens.ui.theme.ScreenLensTheme

/**
 * Navigation, such as it is.
 *
 * The previous layout was one long scroll of eight cards, which meant the answer to "is it working"
 * and the answer to "what is the retry policy on a pack download" sat at the same level. Here the home
 * screen carries only what is needed to start and to see that it is alive; everything that requires
 * reading moved one level down. A sealed class rather than a navigation library, because there are
 * seven destinations and a back stack would be more machinery than the problem has.
 */
/**
 * Debug builds only: forces the app to open on one screen so each can be inspected without taps,
 * which this device cannot deliver to Compose. Release builds never assign it.
 */
var debugInitialScreen: Screen? = null

sealed interface Screen {
    data object Home : Screen
    data object Translate : Screen
    data object Packs : Screen
    /**
     * Kept deliberately, and deliberately unreachable from the interface.
     *
     * The answering pass works - it has a privacy gate, a question detector and a rate limiter, all
     * verified - but it is not part of what this build offers. Leaving the destination in place means
     * restoring it is one navigation row, not a rewrite.
     */
    data object Answer : Screen
    data object Setup : Screen
    data object Diagnostics : Screen
}

@Composable
fun ScreenLensApp(
    audit: DeviceAudit,
    permissionTick: Int,
    onOpenOverlaySettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onStartBubble: () -> Unit,
    onStopBubble: () -> Unit,
) {
    var screen by remember { mutableStateOf<Screen>(debugInitialScreen ?: Screen.Home) }

    BackHandler(enabled = screen != Screen.Home) { screen = Screen.Home }

    ScreenLensTheme {
        ScreenBackground {
            AnimatedContent(
                targetState = screen,
                // The background deliberately runs edge to edge; the content does not. Without this
                // the header sits behind the status bar, which is what it did before.
                modifier = Modifier.safeDrawingPadding(),
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "screen",
            ) { target ->
                when (target) {
                    Screen.Home -> HomeScreen(
                        audit = audit,
                        permissionTick = permissionTick,
                        onStartBubble = onStartBubble,
                        onStopBubble = onStopBubble,
                        onNavigate = { screen = it },
                    )

                    Screen.Translate -> SecondaryScreen(
                        title = stringResource(R.string.nav_translate),
                        subtitle = stringResource(R.string.nav_translate_sub),
                        onBack = { screen = Screen.Home },
                    ) {
                        SectionCard(title = stringResource(R.string.section_read)) { ReadSection() }
                        SectionCard(title = stringResource(R.string.section_translate)) {
                            TranslationSection()
                        }
                    }

                    Screen.Packs -> SecondaryScreen(
                        title = stringResource(R.string.nav_packs),
                        subtitle = stringResource(R.string.nav_packs_sub),
                        onBack = { screen = Screen.Home },
                    ) {
                        SectionCard(title = stringResource(R.string.section_packs)) { PackSection() }
                    }

                    Screen.Answer -> SecondaryScreen(
                        title = stringResource(R.string.nav_answer),
                        subtitle = stringResource(R.string.nav_answer_sub),
                        onBack = { screen = Screen.Home },
                    ) {
                        SectionCard(title = stringResource(R.string.section_answer)) { AnswerSection() }
                    }


                    Screen.Setup -> SecondaryScreen(
                        title = stringResource(R.string.nav_setup),
                        subtitle = stringResource(R.string.nav_setup_sub),
                        onBack = { screen = Screen.Home },
                    ) {
                        SetupSection(
                            permissionTick = permissionTick,
                            onOpenOverlaySettings = onOpenOverlaySettings,
                            onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                        )
                    }

                    Screen.Diagnostics -> SecondaryScreen(
                        title = stringResource(R.string.nav_diag),
                        subtitle = stringResource(R.string.nav_diag_sub),
                        onBack = { screen = Screen.Home },
                    ) {
                        SectionCard(title = stringResource(R.string.section_diagnostics)) {
                            DeviceAuditSection(audit)
                        }
                    }
                }
            }
        }
    }
}

/** A secondary screen: header, then the one section it exists for. */
@Composable
private fun SecondaryScreen(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenHeader(title = title, subtitle = subtitle, onBack = onBack)
        content()
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * The home screen.
 *
 * Three questions, in order: is it ready, what happens when I press it, and where is everything else.
 */
@Composable
private fun HomeScreen(
    audit: DeviceAudit,
    permissionTick: Int,
    onStartBubble: () -> Unit,
    onStopBubble: () -> Unit,
    onNavigate: (Screen) -> Unit,
) {
    val context = LocalContext.current
    val canDrawOverlays = remember(permissionTick) { Settings.canDrawOverlays(context) }
    val notificationsGranted = remember(permissionTick) { hasNotificationPermission(context) }
    val accessibilityEnabled =
        remember(permissionTick) { ScreenLensAccessibilityService.isEnabledInSettings(context) }
    val accessibilityConnected = ScreenLensAccessibilityService.isConnected.value

    val checks = listOfNotNull(
        canDrawOverlays,
        accessibilityEnabled,
        accessibilityConnected,
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notificationsGranted else null,
    )
    val ready = checks.all { it }
    val bubbleRunning = com.screenlens.service.OverlayService.isRunning.value
    val inPlaceShowing = com.screenlens.overlay.InPlaceOverlayController.isShowing

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Identity and liveness. The status light is the first thing the eye lands on.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = stringResource(R.string.app_name),
                    color = Palette.OnSurface,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.5).sp,
                )

            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(active = ready)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(if (ready) R.string.home_ready else R.string.home_not_ready),
                    color = if (ready) Palette.Accent else Palette.Warning,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                )
            }
        }

        // Readiness as four lights rather than a list; the checklist itself is one level down.
        Panel(
            accent = if (ready) Palette.Accent else Palette.Warning,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PanelLabel(
                    text = stringResource(R.string.home_status),
                    accent = if (ready) Palette.Accent else Palette.Warning,
                )
                Text(
                    text = checks.count { it }.toString() + " / " + checks.size.toString(),
                    color = Palette.OnSurface,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                checks.forEach { StatusDot(active = it) }
            }
            if (!ready) {
                Body(stringResource(R.string.home_fix_hint))
                Button(
                    onClick = { onNavigate(Screen.Setup) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Palette.Warning.copy(alpha = 0.16f),
                        contentColor = Palette.Warning,
                    ),
                ) { Text(text = stringResource(R.string.nav_setup)) }
            }
        }

        // The one action that matters, plus what the app will do when it is used.
        Panel(accent = Palette.Accent) {
            PanelLabel(text = stringResource(R.string.home_action))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            if (TriggerModeStore.mode == TriggerMode.MANUAL) {
                                R.string.mode_manual_label
                            } else {
                                R.string.mode_realtime_label
                            },
                        ),
                        color = Palette.OnSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.home_mode_hint),
                        color = Palette.Muted,
                        fontSize = 12.sp,
                    )
                }
            }

            // The engine is chosen here, next to the button that uses it, rather than only in the
            // settings screen: which engine runs changes what the bubble does, whether anything
            // leaves the device, and whether it works without a network at all.
            Text(
                text = stringResource(R.string.engine_choice_label),
                color = Palette.Muted,
                fontSize = 12.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectableChip(
                    text = stringResource(R.string.engine_online),
                    selected = TranslationStore.engineChoice == TranslationEngineChoice.ONLINE,
                    onClick = {
                        TranslationStore.setEngineChoice(context, TranslationEngineChoice.ONLINE)
                    },
                )
                SelectableChip(
                    text = stringResource(R.string.engine_offline),
                    selected = TranslationStore.engineChoice == TranslationEngineChoice.OFFLINE,
                    tone = Palette.Violet,
                    onClick = {
                        TranslationStore.setEngineChoice(context, TranslationEngineChoice.OFFLINE)
                    },
                )
            }

            // The packs are not chosen here, and neither is a direction: both are decided per screen
            // from the detected language. What is worth showing is which pairs exist, and because a
            // direction reverses automatically, the two directions of a pair are one line with a
            // double arrow rather than two entries.
            if (TranslationStore.engineChoice == TranslationEngineChoice.ONLINE) {
                val source = TranslationStore.sourceLanguage.ifBlank { "auto" }
                val target = TranslationStore.targetLanguage.ifBlank {
                    TranslationStore.deviceLanguage()
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.pair_label),
                        color = Palette.Muted,
                        fontSize = 13.sp,
                    )
                    Text(
                        text = com.screenlens.translate.LanguageRouter.label(source) + " \u21C4 " +
                            com.screenlens.translate.LanguageRouter.label(target),
                        color = Palette.Accent,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                    )
                }
            } else {
                PairSelector(context)
            }

            if (TriggerModeStore.mode == TriggerMode.MANUAL) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onStartBubble,
                        enabled = canDrawOverlays && !bubbleRunning,
                        modifier = Modifier.weight(1f),
                    ) { Text(text = stringResource(R.string.bubble_start)) }

                    Button(
                        onClick = onStopBubble,
                        enabled = bubbleRunning,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Palette.SurfaceHigh,
                            contentColor = Palette.OnSurface,
                        ),
                        modifier = Modifier.weight(1f),
                    ) { Text(text = stringResource(R.string.bubble_stop)) }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.inplace_label),
                            color = Palette.OnSurface,
                            fontSize = 14.sp,
                        )
                        Text(
                            text = stringResource(R.string.inplace_short),
                            color = Palette.Muted,
                            fontSize = 12.sp,
                        )
                    }
                    Switch(
                        checked = TriggerModeStore.inPlaceEnabled,
                        onCheckedChange = { TriggerModeStore.setInPlaceEnabled(context, it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = Palette.AccentDim),
                    )
                }

                if (inPlaceShowing) {
                    Button(
                        onClick = {
                            com.screenlens.overlay.InPlaceOverlayController.clear(context, "user_cleared")
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Palette.SurfaceHigh,
                            contentColor = Palette.Accent,
                        ),
                    ) { Text(text = stringResource(R.string.inplace_clear)) }
                }
            }
        }

        // The last thing the app produced, so the home screen reports rather than only offers.
        val lastResult = TranslationStore.lastResult
        Panel {
            PanelLabel(text = stringResource(R.string.home_recent), accent = Palette.Violet)
            if (lastResult == null) {
                Body(stringResource(R.string.home_recent_empty))
            } else {
                Text(
                    text = lastResult.translatedText.take(160),
                    color = Palette.OnSurface,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                Hairline()
                MetricRow(
                    label = stringResource(R.string.home_engine),
                    value = lastResult.engineLabel,
                    valueColor = if (lastResult.badge == EngineBadge.OFFLINE_PACK) {
                        Palette.Violet
                    } else {
                        Palette.Accent
                    },
                )
                MetricRow(
                    label = stringResource(R.string.home_latency),
                    value = lastResult.latencyMs.toString() + " ms",
                )
            }
        }

        Panel {
            PanelLabel(text = stringResource(R.string.home_more))
            NavRow(
                title = stringResource(R.string.nav_translate),
                subtitle = stringResource(R.string.nav_translate_sub),
                onClick = { onNavigate(Screen.Translate) },
            )
            Hairline()
            NavRow(
                title = stringResource(R.string.nav_packs),
                subtitle = stringResource(R.string.nav_packs_sub),
                tone = Palette.Violet,
                onClick = { onNavigate(Screen.Packs) },
            )
            // The answering pass and the history list are deliberately absent from the interface. The
            // answering screen, its engine and its request gate are still here and still compile - see
            // Screen.Answer and AnswerSection - so it can be brought back without rebuilding it.
            NavRow(
                title = stringResource(R.string.nav_diag),
                subtitle = stringResource(R.string.nav_diag_sub),
                trailing = "Android " + audit.release,
                tone = Palette.Muted,
                onClick = { onNavigate(Screen.Diagnostics) },
            )
        }

        Spacer(Modifier.height(20.dp))
    }
}

/**
 * The permission checklist, moved off the home screen.
 *
 * It is needed once, at setup, and afterwards it is noise - but it must stay reachable, because
 * permissions can be revoked at any time by the system or by the user.
 */
@Composable
private fun SetupSection(
    permissionTick: Int,
    onOpenOverlaySettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
) {
    val context = LocalContext.current
    val canDrawOverlays = remember(permissionTick) { Settings.canDrawOverlays(context) }
    val notificationsGranted = remember(permissionTick) { hasNotificationPermission(context) }
    val accessibilityEnabled =
        remember(permissionTick) { ScreenLensAccessibilityService.isEnabledInSettings(context) }
    val accessibilityConnected = ScreenLensAccessibilityService.isConnected.value
    val needsNotifications = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    val checks = listOfNotNull(
        canDrawOverlays,
        accessibilityEnabled,
        accessibilityConnected,
        if (needsNotifications) notificationsGranted else null,
    )

    Panel(accent = if (checks.all { it }) Palette.Accent else Palette.Warning) {
        PanelLabel(text = stringResource(R.string.section_setup))
        MetricRow(
            label = stringResource(R.string.home_status),
            value = checks.count { it }.toString() + " / " + checks.size.toString(),
        )
        Hairline()
        CheckRow(
            label = stringResource(R.string.perm_overlay),
            ok = canDrawOverlays,
            actionLabel = if (canDrawOverlays) null else stringResource(R.string.perm_grant),
            onAction = if (canDrawOverlays) null else onOpenOverlaySettings,
        )
        CheckRow(
            label = stringResource(R.string.perm_accessibility_enabled),
            ok = accessibilityEnabled,
            actionLabel = if (accessibilityEnabled) null else stringResource(R.string.perm_grant),
            onAction = if (accessibilityEnabled) null else onOpenAccessibilitySettings,
        )
        CheckRow(
            label = stringResource(R.string.perm_accessibility_running),
            ok = accessibilityConnected,
        )
        if (accessibilityEnabled && !accessibilityConnected) {
            Body(stringResource(R.string.accessibility_dead))
        }
        if (needsNotifications) {
            CheckRow(
                label = stringResource(R.string.perm_notifications),
                ok = notificationsGranted,
                actionLabel = if (notificationsGranted) null else stringResource(R.string.perm_grant),
                onAction = if (notificationsGranted) {
                    null
                } else {
                    { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                },
            )
        }
    }
}

private fun hasNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
}
