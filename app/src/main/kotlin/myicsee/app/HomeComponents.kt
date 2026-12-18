package myicsee.app

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import myicsee.core.HomeTheme

internal const val CAMERAS = 0
internal const val ADD = 1
internal const val SETTINGS = 2
internal const val EVENTS = 3

@Composable
internal fun Glyph(@DrawableRes id: Int, label: String? = null, size: Int = 22, color: Color = LocalContentColor.current) {
    Icon(painterResource(id), label, Modifier.size(size.dp), tint = color)
}

@Composable
internal fun HomeBar(page: Int, enabled: Boolean, navigate: (Int) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    NavigationBar(containerColor = scheme.surface, tonalElevation = 0.dp) {
        @Composable fun RowScope.destination(index: Int, label: Int, icon: Int) {
            NavigationBarItem(
                selected = page == index, enabled = enabled, onClick = { navigate(index) },
                icon = { Glyph(icon, size = 24) }, label = { Text(stringResource(label)) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = scheme.primary, selectedTextColor = scheme.primary,
                    indicatorColor = scheme.primaryContainer, unselectedIconColor = scheme.onSurfaceVariant,
                    unselectedTextColor = scheme.onSurfaceVariant
                )
            )
        }
        destination(CAMERAS, R.string.home_tab_cameras, R.drawable.ic_camera)
        destination(EVENTS, R.string.my_events, R.drawable.ic_events)
        destination(SETTINGS, R.string.home_tab_settings, R.drawable.ic_settings)
    }
}

@Composable
internal fun HomeHeader(
    page: Int, enabled: Boolean, canAdd: Boolean, canSearch: Boolean,
    navigate: (Int) -> Unit, search: () -> Unit, reload: () -> Unit
) {
    val heading = when (page) {
        ADD -> R.string.add_device
        SETTINGS -> R.string.home_tab_settings
        EVENTS -> R.string.my_events
        else -> R.string.saved_cameras
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (page == ADD) IconButton(onClick = { navigate(CAMERAS) }, enabled = enabled) {
            Glyph(R.drawable.ic_back, stringResource(R.string.nav_back))
        }
        Text(stringResource(heading), Modifier.weight(1f).semantics { heading() },
            style = if (page == ADD) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge)
        if (page == CAMERAS && canSearch) IconButton(onClick = search, enabled = enabled) {
            Glyph(R.drawable.ic_search, stringResource(R.string.home_search))
        }
        if (page == CAMERAS && canAdd) FilledIconButton(onClick = { navigate(ADD) }, enabled = enabled) {
            Glyph(R.drawable.ic_plus, stringResource(R.string.add_device), 25)
        }
        if (page == EVENTS) IconButton(onClick = reload, enabled = enabled) {
            Glyph(R.drawable.ic_refresh, stringResource(R.string.events_reload))
        }
    }
}

@Composable
internal fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun SectionHeading(@DrawableRes icon: Int, @StringRes label: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Glyph(icon, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(label), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun Detail(@StringRes text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Choice(text: String, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Text(text)
    }
}

@Composable
internal fun SettingsPanels(
    theme: HomeTheme, seconds: Int, enabled: Boolean, error: Boolean,
    onTheme: (HomeTheme) -> Unit, onInterval: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (error) Text(stringResource(R.string.appearance_io_error), color = MaterialTheme.colorScheme.error)
        Panel {
            SectionHeading(R.drawable.ic_moon, R.string.home_appearance)
            Column {
                listOf(HomeTheme.SYSTEM to R.string.home_theme_system, HomeTheme.LIGHT to R.string.home_theme_light,
                    HomeTheme.DARK to R.string.home_theme_dark).forEach { (value, label) ->
                    Choice(stringResource(label), theme == value, enabled) { onTheme(value) }
                }
            }
            Detail(R.string.home_theme_note)
        }
        Panel {
            SectionHeading(R.drawable.ic_time, R.string.obs_settings)
            Detail(R.string.preview_auto_interval)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (value in listOf(30, 60, 120)) {
                    FilterChip(seconds == value, { onInterval(value) }, enabled = enabled,
                        label = { Text(stringResource(R.string.preview_auto_seconds, value)) }, modifier = Modifier.weight(1f))
                }
            }
            Detail(R.string.preview_auto_note)
        }
        Panel {
            SectionHeading(R.drawable.ic_shield, R.string.home_privacy)
            Detail(R.string.home_privacy_note)
            Detail(R.string.local_warning)
            var show by remember { mutableStateOf(false) }
            TextButton(onClick = { show = !show }) { Text(stringResource(if (show) R.string.nav_back else R.string.more_info)) }
            if (show) {
                Detail(R.string.home_preview_note)
                Detail(R.string.preview_jpeg_note)
                Detail(R.string.events_history_notice)
            }
        }
    }
}

/** Original camera illustration. Pure canvas so the empty state never needs a sample feed. */
@Composable
private fun CameraIllustration() {
    val accent = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(218.dp)) {
        val u = minOf(size.width / 280, size.height / 218)
        val ink = Color(0xFF112237)
        val mint = Color(0xFF69F6CA)
        translate(center.x, center.y) {
            for (radius in listOf(70, 88, 106)) {
                drawCircle(accent.copy(alpha = .085f), radius * u, Offset.Zero, style = Stroke(u * 1.4f))
            }
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = .25f), Color.Transparent),
                center = Offset.Zero, radius = 102 * u), 102 * u, Offset.Zero)
            fun dot(x: Float, y: Float, r: Float, color: Color) = drawCircle(color, r * u, Offset(x * u, y * u))
            dot(-86f, -21f, 4f, accent)
            dot(77f, 44f, 3f, accent)
            dot(45f, -78f, 3.5f, Color(0xFF739FF8))
            drawOval(ink.copy(alpha = .15f), Offset(-59*u, 61*u), Size(118*u, 14*u))
            val shell = Brush.linearGradient(listOf(Color.White, Color(0xFFE2F0FF), Color(0xFF91AAC1)),
                Offset(-37*u, -48*u), Offset(46*u, 50*u))
            drawRoundRect(shell, Offset(-34*u, 8*u), Size(68*u, 56*u), CornerRadius(24*u))
            drawRoundRect(shell, Offset(-47*u, 53*u), Size(94*u, 13*u), CornerRadius(7*u))
            drawRoundRect(shell, Offset(-54*u, -69*u), Size(108*u, 110*u), CornerRadius(42*u))
            drawRoundRect(ink, Offset(-44*u, -59*u), Size(88*u, 87*u), CornerRadius(34*u))
            dot(0f, -16f, 29f, Color(0xFF284052))
            dot(0f, -16f, 24f, Color(0xFF050E1D))
            dot(0f, -16f, 18f, Color(0xFF316C7B))
            dot(0f, -16f, 13f, Color(0xFF082037))
            dot(-6f, -23f, 5f, Color(0xFFA8FCE9))
            dot(5f, -12f, 2f, Color.White)
            dot(0f, 19f, 2.5f, mint)
        }
    }
}

@Composable
internal fun Welcome(enabled: Boolean, add: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        CameraIllustration()
        Text(stringResource(R.string.new_camera), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(stringResource(R.string.first_hint), Modifier.widthIn(max = 330.dp), textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = add, enabled = enabled, modifier = Modifier.padding(top = 8.dp).heightIn(min = 54.dp),
            shape = MaterialTheme.shapes.medium) {
            Glyph(R.drawable.ic_plus)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.add_device))
        }
    }
}
