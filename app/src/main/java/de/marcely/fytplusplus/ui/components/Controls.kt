package de.marcely.fytplusplus.ui.components

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** False on the page of a feature this unit can't use: every [SettingsCard] is greyed out and ignores taps. */
val LocalSettingsUsable = compositionLocalOf { true }

/** Whether a row draws itself as usable: in a card that is greyed out as a whole, it isn't dimmed once more. */
@Composable
private fun looksEnabled(isEnabled: Boolean) = isEnabled || !LocalSettingsUsable.current

/** How strongly something that can't be used is still visible. */
internal const val DISABLED_ALPHA = 0.38f

/**
 * Card that groups the controls belonging together. A [tone] that means trouble tints it.
 * What should stay readable on the page of an unsupported feature is a [NoticeCard] or [StatusCard].
 */
@Composable
fun SettingsCard(
    modifier: Modifier = Modifier,
    tone: StatusTone = StatusTone.NEUTRAL,
    content: @Composable ColumnScope.() -> Unit
) {
    if (LocalSettingsUsable.current) {
        PlainCard(modifier, tone, content)
        return
    }
    Box(modifier = modifier) {
        // Not reachable with keys either.
        PlainCard(
            modifier = Modifier.alpha(DISABLED_ALPHA).focusProperties { onEnter = { cancelFocusChange() } }.focusGroup(),
            tone = tone,
            content = content
        )
        // On top, so that it gets the taps instead of the controls. Scrolling still works.
        Box(modifier = Modifier.matchParentSize().pointerInput(Unit) {})
    }
}

/** The card itself, never greyed out. */
@Composable
internal fun PlainCard(modifier: Modifier, tone: StatusTone, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = tone.cardColor()),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

/** Top of a details page: what this is, and its main switch if it has one. */
@Composable
fun DetailHeader(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {}
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(32.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        trailing()
    }
}

/** An on/off option; the whole row toggles it. */
@Composable
fun SwitchRow(
    title: String,
    isChecked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    isEnabled: Boolean = true
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = isChecked, enabled = isEnabled, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TitleAndDescription(title, description, Modifier.weight(1f), isEnabled = isEnabled)
        Spacer(modifier = Modifier.width(8.dp))
        Switch(checked = isChecked, onCheckedChange = null, enabled = looksEnabled(isEnabled))
    }
}

/** One of several options that can be on at the same time; the whole row toggles it. */
@Composable
fun CheckRow(
    title: String,
    isChecked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    isEnabled: Boolean = true
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = isChecked, enabled = isEnabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = isChecked, onCheckedChange = null, enabled = looksEnabled(isEnabled))
        Spacer(modifier = Modifier.width(12.dp))
        TitleAndDescription(title, description, Modifier.weight(1f), isEnabled = isEnabled)
    }
}

/**
 * One of several exclusive choices. Put them in a column with `Modifier.selectableGroup()`.
 *
 * @param warning a word or two on why it can't be chosen
 */
@Composable
fun OptionRow(
    title: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    icon: ImageVector? = null,
    isEnabled: Boolean = true,
    tag: String? = null,
    warning: String? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .selectable(selected = isSelected, enabled = isEnabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = isSelected, onClick = null, enabled = looksEnabled(isEnabled))
        Spacer(modifier = Modifier.width(12.dp))
        icon?.let {
            Icon(
                imageVector = it,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.alpha(if (looksEnabled(isEnabled)) 1f else DISABLED_ALPHA)
            )
            Spacer(modifier = Modifier.width(12.dp))
        }
        TitleAndDescription(title, description, Modifier.weight(1f), tag, warning, isEnabled)
    }
}

/** Exclusive choices with short names, side by side behind [title]. Below it if there is too little room. */
@Composable
fun <T> InlineOptions(
    title: String,
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    name: (T) -> String,
    modifier: Modifier = Modifier
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, style = MaterialTheme.typography.titleSmall)
        Row(modifier = Modifier.selectableGroup()) {
            options.forEach { option ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(selected = option == selected, role = Role.RadioButton, onClick = { onSelect(option) })
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = option == selected, onClick = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = name(option), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun TitleAndDescription(
    title: String,
    description: String?,
    modifier: Modifier = Modifier,
    tag: String? = null,
    warning: String? = null,
    isEnabled: Boolean = true
) {
    // The warning says why it is greyed out, so it isn't.
    val dimmed = Modifier.alpha(if (looksEnabled(isEnabled)) 1f else DISABLED_ALPHA)
    Column(modifier = modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, modifier = dimmed)
            tag?.let { Tag(it) }
            warning?.let { Tag(it, StatusTone.WARNING) }
        }
        description?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = dimmed
            )
        }
    }
}

/** A word or two next to a title. */
@Composable
fun Tag(text: String, tone: StatusTone = StatusTone.NEUTRAL) {
    val (container, content) = tone.badgeColors()
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(6.dp)) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

/** A line of explanation or status. Warnings and errors are a [Notice]. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier, tone: StatusTone = StatusTone.NEUTRAL) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = tone.color(), modifier = modifier)
}

/** A button that starts something, with a spinner while it runs and the latest outcome below. */
@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    isRunning: Boolean,
    modifier: Modifier = Modifier,
    status: String? = null,
    isEnabled: Boolean = true
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onClick, enabled = isEnabled && !isRunning) { Text(text) }
            if (isRunning) {
                Spacer(modifier = Modifier.width(12.dp))
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
        status?.let { Note(it) }
    }
}
