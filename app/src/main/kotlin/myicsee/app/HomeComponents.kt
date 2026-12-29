package myicsee.app

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private const val ADD_ICON = 25

internal const val CAMERAS = 0
internal const val ADD = 1
internal const val SETTINGS = 2
internal const val EVENTS = 3

@Composable
internal fun Glyph(
    @DrawableRes id: Int,
    label: String? = null,
    size: Int = 22,
    color: Color = LocalContentColor.current,
) {
    Icon(painterResource(id), label, Modifier.size(size.dp), tint = color)
}

@Composable
internal fun HomeBar(
    page: Int,
    enabled: Boolean,
    navigate: (Int) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    NavigationBar(containerColor = scheme.surface, tonalElevation = 0.dp) {
        @Composable fun RowScope.destination(
            index: Int,
            label: Int,
            icon: Int,
        ) {
            NavigationBarItem(
                selected = page == index,
                enabled = enabled,
                onClick = { navigate(index) },
                icon = { Glyph(icon, size = 24) },
                label = { Text(stringResource(label)) },
                colors =
                    NavigationBarItemDefaults.colors(
                        selectedIconColor = scheme.primary,
                        selectedTextColor = scheme.primary,
                        indicatorColor = scheme.primaryContainer,
                        unselectedIconColor = scheme.onSurfaceVariant,
                        unselectedTextColor = scheme.onSurfaceVariant,
                    ),
            )
        }
        destination(CAMERAS, R.string.home_tab_cameras, R.drawable.ic_camera)
        destination(EVENTS, R.string.my_events, R.drawable.ic_events)
        destination(SETTINGS, R.string.home_tab_settings, R.drawable.ic_settings)
    }
}

internal class HeaderActions(
    val navigate: (Int) -> Unit,
    val search: () -> Unit,
    val liveHome: Boolean,
    val toggleHome: () -> Unit,
    val reload: () -> Unit,
)

@Composable
internal fun HomeHeader(
    page: Int,
    enabled: Boolean,
    canAdd: Boolean,
    canSearch: Boolean,
    actions: HeaderActions,
) {
    val heading =
        when (page) {
            ADD -> R.string.add_device
            SETTINGS -> R.string.home_tab_settings
            EVENTS -> R.string.my_events
            else -> if (canSearch) R.string.home_tab_cameras else R.string.saved_cameras
        }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (page == ADD) {
            IconButton(onClick = { actions.navigate(CAMERAS) }, enabled = enabled) {
                Glyph(R.drawable.ic_back, stringResource(R.string.nav_back))
            }
        }
        Column(Modifier.weight(1f)) {
            if (page == CAMERAS && !canSearch) {
                Text(
                    stringResource(R.string.brand),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            Text(
                stringResource(heading),
                Modifier.semantics { heading() },
                maxLines = if (page == CAMERAS) 1 else 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style =
                    if (page == ADD || canSearch) {
                        MaterialTheme.typography.headlineSmall
                    } else {
                        MaterialTheme.typography.headlineLarge
                    },
            )
        }
        if (page == CAMERAS && canSearch) {
            IconButton(onClick = actions.toggleHome, enabled = enabled) {
                if (actions.liveHome) {
                    Glyph(R.drawable.ic_home_pause, stringResource(R.string.home_live_pause))
                } else {
                    Glyph(R.drawable.ic_play, stringResource(R.string.home_live_resume))
                }
            }
            IconButton(onClick = actions.search, enabled = enabled) {
                Glyph(R.drawable.ic_search, stringResource(R.string.home_search))
            }
        }
        if (page == CAMERAS && canAdd) {
            FilledIconButton(onClick = { actions.navigate(ADD) }, enabled = enabled) {
                Glyph(R.drawable.ic_plus, stringResource(R.string.add_device), ADD_ICON)
            }
        }
        if (page == EVENTS) {
            IconButton(onClick = actions.reload, enabled = enabled) {
                Glyph(R.drawable.ic_refresh, stringResource(R.string.events_reload))
            }
        }
    }
}

@Composable
internal fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
internal fun SectionHeading(
    @DrawableRes icon: Int,
    @StringRes label: Int,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Glyph(icon, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(label), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun Detail(
    @StringRes text: Int,
) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun Choice(
    text: String,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Text(text)
    }
}

@Composable
private fun CameraIllustration() {
    androidx.compose.foundation.Image(
        painterResource(R.drawable.camera_welcome),
        contentDescription = null,
        modifier = Modifier.fillMaxWidth().height(228.dp),
    )
}

@Composable
internal fun Welcome(
    enabled: Boolean,
    add: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 18.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CameraIllustration()
        Text(
            stringResource(R.string.new_camera),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.first_hint),
            Modifier.widthIn(max = 330.dp),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = add,
            enabled = enabled,
            modifier =
                Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .heightIn(min = 54.dp),
            shape = MaterialTheme.shapes.medium,
        ) {
            Glyph(R.drawable.ic_wifi)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.add_device))
        }
    }
}

@Composable
internal fun WallEntry(
    enabled: Boolean,
    open: () -> Unit,
) {
    FilledTonalButton(
        onClick = open,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
        shape = MaterialTheme.shapes.medium,
    ) {
        Glyph(R.drawable.ic_wall)
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.wall_open), Modifier.weight(1f))
        Glyph(R.drawable.ic_right)
    }
}
