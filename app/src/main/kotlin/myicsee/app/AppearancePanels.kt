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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import myicsee.core.HomeTheme

private const val SAMPLE_TITLE_WIDTH = .65f
private const val SAMPLE_BUTTON_WIDTH = .55f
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
    Surface(Modifier.fillMaxWidth().height(64.dp), shape = MaterialTheme.shapes.medium, border = line) {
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
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (options.settingsError) SetupError(R.string.appearance_io_error)
        Panel {
            SectionHeading(R.drawable.ic_moon, R.string.home_appearance)
            ThemeChoices(options.theme, options.settingsEnabled, options.onTheme)
            Detail(R.string.mode21_video_theme)
        }
        Panel {
            SectionHeading(R.drawable.ic_shield, R.string.mode21_device)
            InfoRow(R.drawable.ic_person, R.string.ai_local) {
                Detail(R.string.ai_processing)
                Detail(R.string.events_history_notice)
            }
            HorizontalDivider(color = scheme.outlineVariant)
            InfoRow(R.drawable.ic_wifi, R.string.home_privacy) {
                Detail(R.string.home_privacy_note)
                Detail(R.string.local_warning)
            }
            HorizontalDivider(color = scheme.outlineVariant)
            InfoRow(R.drawable.ic_camera, R.string.options_frame_info) {
                Detail(R.string.home_preview_note)
            }
        }
        val version = remember(context) {
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        }
        if (!version.isNullOrBlank()) {
            Text(
                stringResource(R.string.mode21_info, version),
                Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                color = scheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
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
    val state = stringResource(if (expanded) R.string.setup_expanded else R.string.setup_collapsed)
    val action = stringResource(if (expanded) R.string.options_fewer else R.string.more_info)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = action, role = Role.Button) { expanded = !expanded }
            .semantics { stateDescription = state },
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
