package myicsee.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import myicsee.app.camera.Candidate
import myicsee.app.camera.ManualConnection

private const val MODEL_TAB_WEIGHT = 1.3f
private const val INPUT_OVERFLOW_LIMIT = 513

internal enum class EntryMode(
    val label: String,
    val hint: Int,
    val sample: String,
) {
    ONVIF("ONVIF", R.string.manual_hint, "192.168.1.10:80"),
    RTSP("RTSP", R.string.setup21_rtsp, "rtsp://192.168.1.10:554/live"),
    X3("X3-WQ-B", R.string.setup21_x3, "192.168.1.10"),
}

// Session-local state only. Navigation to the sign-in form does not discard the typed address.
internal class ManualDraft {
    var expanded by mutableStateOf(false)
    var mode by mutableStateOf(EntryMode.ONVIF)
        private set
    var raw by mutableStateOf("")
        private set
    var invalid by mutableStateOf(false)
        private set

    fun select(type: EntryMode) {
        if (type == mode) return
        // Preserve only a validated local IPv4 address, never userinfo or arbitrary URL components.
        val host = when (mode) {
            EntryMode.ONVIF -> ManualConnection.onvif(raw)?.host
            EntryMode.X3 -> ManualConnection.x3Stream(raw)?.let { java.net.URI.create(it).host }
            EntryMode.RTSP -> ManualConnection.stream(raw)?.let { java.net.URI.create(it).host }
        }
        mode = type
        change(when {
            host == null -> ""
            type == EntryMode.RTSP -> "rtsp://$host:554/"
            else -> host
        })
    }

    fun change(value: String) {
        raw = value.take(INPUT_OVERFLOW_LIMIT)
        invalid = false
    }

    fun next(choose: (Candidate?, String?) -> Unit) {
        val camera = if (mode == EntryMode.ONVIF) ManualConnection.onvif(raw) else null
        val stream =
            when (mode) {
                EntryMode.X3 -> ManualConnection.x3Stream(raw)
                EntryMode.RTSP -> ManualConnection.stream(raw)
                EntryMode.ONVIF -> null
            }
        invalid = camera == null && stream == null
        if (!invalid) choose(camera, stream)
    }
}

@Composable
internal fun ManualDraft.ManualEntry(choose: (Candidate?, String?) -> Unit) {
    val focus = LocalFocusManager.current
    Surface(shape = MaterialTheme.shapes.medium) {
        Column {
            Disclosure(
                R.drawable.ic_edit,
                R.string.manual_title,
                if (expanded) null else R.string.setup21_protocols,
                expanded,
            ) {
                focus.clearFocus()
                expanded = !expanded
            }
            if (expanded) {
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HorizontalDivider()
                    ModeSelector(mode) {
                        focus.clearFocus()
                        select(it)
                    }
                    Detail(mode.hint)
                    AddressField { next(choose) }
                    Button(
                        onClick = { next(choose) },
                        enabled = raw.isNotBlank(),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.manual_next))
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeSelector(
    mode: EntryMode,
    select: (EntryMode) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        if (maxWidth < 242.dp || LocalDensity.current.fontScale > 1.24f) {
            Column {
                EntryMode.entries.forEach { entry ->
                    Choice(entry.label, mode == entry, true) { select(entry) }
                }
            }
        } else {
            ModeTabs(mode, select)
        }
    }
}

@Composable
private fun ModeTabs(mode: EntryMode, select: (EntryMode) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (type in EntryMode.entries) {
            val current = type == mode
            Surface(
                selected = current,
                onClick = { select(type) },
                color = if (current) scheme.primaryContainer else scheme.surfaceContainerHigh,
                contentColor = if (current) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(if (type == EntryMode.X3) MODEL_TAB_WEIGHT else 1f),
            ) {
                Text(
                    type.label,
                    Modifier.heightIn(min = 48.dp).padding(vertical = 14.dp),
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ManualDraft.AddressField(onNext: () -> Unit) {
    val label = if (mode == EntryMode.X3) R.string.x3_ip else R.string.manual_url
    OutlinedTextField(
        value = raw,
        onValueChange = ::change,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        label = { Text(stringResource(label)) },
        singleLine = true,
        placeholder = { Text(mode.sample) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (raw.isNotBlank()) onNext() }),
        trailingIcon = if (raw.isEmpty()) null else {
            { IconButton(onClick = { change("") }) { Glyph(R.drawable.ic_close, stringResource(R.string.setup21_clear)) } }
        },
        isError = invalid,
    )
    if (invalid) {
        SetupError(
            when {
                '@' in raw -> R.string.setup21_nosecrets
                mode == EntryMode.X3 -> R.string.setup21_ip
                mode == EntryMode.RTSP -> R.string.setup21_bad_stream
                else -> R.string.manual_invalid
            },
        )
    }
}
