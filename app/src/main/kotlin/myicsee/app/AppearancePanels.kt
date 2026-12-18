package myicsee.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import myicsee.core.HomeTheme

private const val LONG_INTERVAL = 120
private const val NORMAL_INTERVAL = 60
private const val SHORT_INTERVAL = 30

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
        if (maxWidth < 294.dp || LocalDensity.current.fontScale > THEME_MAX_FONT_SCALE) {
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
                            style = MaterialTheme.typography.labelLarge,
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
    Surface(Modifier.fillMaxWidth().height(80.dp), shape = MaterialTheme.shapes.medium, border = line) {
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
                    Box(contentAlignment = Alignment.Center) { Glyph(R.drawable.ic_done) }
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
        Box(Modifier.size(12.dp).background(scheme.primary, CircleShape))
        Box(Modifier.fillMaxWidth().weight(1f).background(scheme.surfaceContainerHigh, MaterialTheme.shapes.small))
        Box(Modifier.fillMaxWidth().height(7.dp).background(scheme.primaryContainer, CircleShape))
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
            SectionHeading(R.drawable.ic_moon, R.string.home_appearance)
            ThemeChoices(options.theme, enabled, options.onTheme)
            Detail(R.string.home_theme_note)
        }
        Panel {
            SectionHeading(R.drawable.ic_time, R.string.obs_settings)
            Detail(R.string.preview_auto_interval)
            val intervals = listOf(SHORT_INTERVAL, NORMAL_INTERVAL, LONG_INTERVAL)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                intervals.forEachIndexed { index, value ->
                    SegmentedButton(
                        selected = options.refreshSeconds == value,
                        onClick = { options.onRefresh(value) },
                        enabled = enabled,
                        shape = SegmentedButtonDefaults.itemShape(index, intervals.size),
                    ) {
                        Text(stringResource(R.string.preview_auto_seconds, value))
                    }
                }
            }
            Detail(R.string.preview_auto_note)
        }
        Panel {
            SectionHeading(R.drawable.ic_person, R.string.ai_local)
            Detail(R.string.ai_processing)
        }
        Panel {
            SectionHeading(R.drawable.ic_shield, R.string.home_privacy)
            Detail(R.string.home_privacy_note)
            var show by remember { mutableStateOf(false) }
            TextButton(onClick = { show = !show }) {
                Text(stringResource(if (show) R.string.nav_back else R.string.more_info))
            }
            if (show) {
                Detail(R.string.local_warning)
                Detail(R.string.home_preview_note)
                Detail(R.string.preview_jpeg_note)
                Detail(R.string.events_history_notice)
            }
        }
    }
}
