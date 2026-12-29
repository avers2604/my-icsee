package myicsee.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import myicsee.core.HomeTheme

private const val SAMPLE_TITLE_WIDTH = .65f
private const val SAMPLE_BUTTON_WIDTH = .55f
private const val LONG_INTERVAL = 120
private const val NORMAL_INTERVAL = 60
private const val SHORT_INTERVAL = 30
private const val INTERVAL_MAX_SCALE = 1.3f
private const val EXPANDED_CARET = -90f
private const val CLOSED_CARET = 90f

@Composable
private fun ThemeChoices(
    theme: HomeTheme,
    enabled: Boolean,
    onTheme: (HomeTheme) -> Unit,
) {
    val options =
        listOf(
            HomeTheme.SYSTEM to R.string.home_theme_system,
            HomeTheme.LIGHT to R.string.home_theme_light,
            HomeTheme.DARK to R.string.home_theme_dark,
        )
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        if (maxWidth < 254.dp || LocalDensity.current.fontScale > THEME_MAX_FONT_SCALE) {
            Column {
                options.forEach { (value, label) ->
                    Choice(stringResource(label), theme == value, enabled) { onTheme(value) }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { (value, label) ->
                    val selected = value == theme
                    Column(
                        Modifier.weight(1f).selectable(selected, enabled, role = Role.RadioButton) { onTheme(value) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ThemePreview(value, selected)
                        Text(
                            stringResource(label),
                            style = MaterialTheme.typography.labelMedium,
                            textAlign = TextAlign.Center,
                            color =
                                if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                        )
                    }
                }
            }
        }
    }
}

private const val THEME_MAX_FONT_SCALE = 1.15f

@Composable
private fun ThemePreview(
    theme: HomeTheme,
    selected: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val line = if (selected) BorderStroke(2.dp, colors.primary) else BorderStroke(1.dp, colors.outlineVariant)
    Surface(Modifier.fillMaxWidth().height(72.dp), shape = MaterialTheme.shapes.medium, border = line) {
        Box(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxSize()) {
                if (theme != HomeTheme.DARK) ThemeSample(Modifier.weight(1f), Day)
                if (theme != HomeTheme.LIGHT) ThemeSample(Modifier.weight(1f), Night)
            }
            if (selected) {
                Surface(
                    Modifier.align(Alignment.BottomEnd).padding(6.dp).size(22.dp),
                    shape = CircleShape,
                    color = colors.primary,
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                    ) { Glyph(R.drawable.ic_done, size = 16, color = colors.onPrimary) }
                }
            }
        }
    }
}

@Composable
private fun ThemeSample(
    modifier: Modifier,
    scheme: androidx.compose.material3.ColorScheme,
) {
    Column(
        modifier.fillMaxHeight().background(scheme.background).padding(7.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.fillMaxWidth(SAMPLE_TITLE_WIDTH).height(4.dp).background(scheme.onSurfaceVariant, CircleShape))
        Box(
            Modifier.fillMaxWidth().weight(1f).background(scheme.secondaryContainer, MaterialTheme.shapes.small),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(R.drawable.ic_play, size = 16, color = scheme.onSecondaryContainer)
        }
        Box(Modifier.fillMaxWidth(SAMPLE_BUTTON_WIDTH).height(6.dp).background(scheme.primary, CircleShape))
    }
}

@Composable
internal fun SettingsPanels(options: HomeOptions) {
    val enabled = options.settingsEnabled
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (options.settingsError) {
            Text(
                stringResource(R.string.appearance_io_error),
                color = MaterialTheme.colorScheme.error,
            )
        }
        Panel {
            val context = androidx.compose.ui.platform.LocalContext.current
            val prefs = remember(context) { context.getSharedPreferences("home_modes", 0) }
            var startLive by remember(prefs) { mutableStateOf(prefs.getBoolean("live_start", true)) }
            SectionHeading(R.drawable.ic_camera, R.string.cap_start)
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                for (choice in listOf(true, false)) {
                    Choice(stringResource(if (choice) R.string.cap_live else R.string.cap_still), choice == startLive, enabled) {
                        prefs.edit().putBoolean("live_start", choice).apply()
                        startLive = choice
                    }
                }
            }
            Detail(R.string.cap_start_hint)
        }
        Panel {
            SectionHeading(R.drawable.ic_moon, R.string.home_appearance)
            ThemeChoices(options.theme, enabled, options.onTheme)
            Detail(R.string.home_theme_note)
        }
        Panel {
            SectionHeading(R.drawable.ic_time, R.string.obs_settings)
            Detail(R.string.preview_auto_interval)
            RefreshChoices(options)
            Detail(R.string.options_auto_hint)
        }
        Panel {
            SectionHeading(R.drawable.ic_shield, R.string.options_device_info)
            InfoRow(R.drawable.ic_person, R.string.ai_local) {
                Detail(R.string.ai_processing)
                Detail(R.string.events_history_notice)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            InfoRow(R.drawable.ic_wifi, R.string.home_privacy) {
                Detail(R.string.home_privacy_note)
                Detail(R.string.local_warning)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            InfoRow(R.drawable.ic_still, R.string.options_frame_info) {
                Detail(R.string.preview_auto_note)
                Detail(R.string.home_preview_note)
                Detail(R.string.preview_jpeg_note)
            }
        }
    }
}

@Composable
private fun RefreshChoices(options: HomeOptions) {
    val intervals = listOf(SHORT_INTERVAL, NORMAL_INTERVAL, LONG_INTERVAL)
    val scheme = MaterialTheme.colorScheme
    val enabled = options.settingsEnabled
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        if (maxWidth < 240.dp || LocalDensity.current.fontScale > INTERVAL_MAX_SCALE) {
            Column {
                intervals.forEach { value ->
                    val label = stringResource(R.string.preview_auto_seconds, value)
                    Choice(label, options.refreshSeconds == value, enabled) { options.onRefresh(value) }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                intervals.forEach { value ->
                    val selected = options.refreshSeconds == value
                    Surface(
                        modifier =
                            Modifier.weight(1f).selectable(selected, enabled, role = Role.RadioButton) {
                                options.onRefresh(value)
                            },
                        shape = MaterialTheme.shapes.small,
                        color = if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh,
                        contentColor = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                        border = if (selected) BorderStroke(1.dp, scheme.primary) else null,
                    ) {
                        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                            Text(
                                stringResource(R.string.preview_auto_seconds, value),
                                style = MaterialTheme.typography.labelLarge,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoRow(
    icon: Int,
    title: Int,
    content: @Composable () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val action = stringResource(if (expanded) R.string.options_fewer else R.string.more_info)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = action, role = Role.Button) { expanded = !expanded },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Glyph(icon, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.rotate(if (expanded) EXPANDED_CARET else CLOSED_CARET)) {
            Glyph(R.drawable.ic_right, size = 18, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (expanded) content()
}
