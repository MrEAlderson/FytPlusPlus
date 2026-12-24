package de.marcely.fytplusplus.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.marcely.fytplusplus.R

/**
 * What a status means. [WARNING] is for what needs the user or can't work here, such as a missing setup;
 * [ERROR] only for what failed or needs attention now. Both are red and differ in their symbol.
 * [UNSUPPORTED] is for what can't be used on this unit, or not without access: in lists only a hint of red.
 */
enum class StatusTone { NEUTRAL, ACTIVE, UNSUPPORTED, WARNING, ERROR }

@Composable
fun StatusTone.color(): Color = when (this) {
    StatusTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    StatusTone.ACTIVE -> MaterialTheme.colorScheme.primary
    StatusTone.UNSUPPORTED -> with(MaterialTheme.colorScheme) { lerp(onSurfaceVariant, error, 0.25f) }
    StatusTone.WARNING, StatusTone.ERROR -> MaterialTheme.colorScheme.error
}

/** Title of a screen with an optional explanation below it. */
@Composable
fun ScreenHeader(title: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        subtitle?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Heading above a group of rows. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp)
    )
}

/**
 * One line of a settings list: icon, title, current state and an optional control. Tall enough to
 * hit while driving.
 */
@Composable
fun SettingRow(
    icon: ImageVector,
    title: String,
    status: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    statusTone: StatusTone = StatusTone.NEUTRAL,
    isSelected: Boolean = false,
    trailing: @Composable () -> Unit = {}
) {
    Surface(
        selected = isSelected,
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 64.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Text(text = status, style = MaterialTheme.typography.bodySmall, color = statusTone.color())
            }
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
    }
}

/** Collapsed by default, so long texts and logs don't bury the controls. */
@Composable
fun ExpandableSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var isExpanded by rememberSaveable { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = if (isExpanded) stringResource(R.string.common_collapse) else stringResource(R.string.common_expand)) { isExpanded = !isExpanded }
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null
            )
        }
        AnimatedVisibility(visible = isExpanded) { content() }
    }
}

/**
 * Explanation and limitations of a feature.
 *
 * @param text paragraphs separated by an empty line; lines starting with "• " become a list
 */
@Composable
fun HelpSection(text: String, modifier: Modifier = Modifier, title: String = stringResource(R.string.components_how_works)) {
    ExpandableSection(title = title, modifier = modifier) {
        Paragraphs(text, modifier = Modifier.padding(bottom = 8.dp))
    }
}

/** Like the other one, for longer explanations: [topics] are pairs of a heading and its text. */
@Composable
fun HelpSection(vararg topics: Pair<String, String>, modifier: Modifier = Modifier, title: String = stringResource(R.string.components_how_works)) {
    ExpandableSection(title = title, modifier = modifier) {
        Column(modifier = Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            topics.forEach { (heading, text) ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(text = heading, style = MaterialTheme.typography.titleSmall)
                    Paragraphs(text)
                }
            }
        }
    }
}

@Composable
private fun Paragraphs(text: String, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        text.split("\n\n").forEach { paragraph ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                paragraph.lines().forEach { line ->
                    if (line.startsWith(BULLET)) MarkedLine(BULLET.trim(), line.removePrefix(BULLET), color)
                    else Text(text = line, style = MaterialTheme.typography.bodyMedium, color = color)
                }
            }
        }
    }
}

private const val BULLET = "• "

/** What a background helper did, with a button to read it again. */
@Composable
fun LogSection(
    log: String?,
    emptyText: String,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    ExpandableSection(title = stringResource(R.string.components_activity_log), modifier = modifier) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
            shape = RoundedCornerShape(12.dp)
        ) {
            Row {
                Text(
                    text = log ?: emptyText,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .padding(12.dp)
                )
                IconButton(onClick = onRefresh) {
                    Icon(imageVector = Icons.Rounded.Refresh, contentDescription = stringResource(R.string.components_refresh_log))
                }
            }
        }
    }
}
