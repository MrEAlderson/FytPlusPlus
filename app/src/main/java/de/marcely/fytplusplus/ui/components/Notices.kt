package de.marcely.fytplusplus.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.theme.OnProblemRed
import de.marcely.fytplusplus.ui.theme.ProblemRed
import de.marcely.fytplusplus.util.str

/*
 * How the app tells that something is wrong, missing or fine. Everywhere the same: a round badge, a
 * short title and a sentence below it. Keep the title to a few words and the text to what the user can
 * do about it; what only helps with finding the cause goes into `detail`.
 */

/** Background and symbol color of a badge or tag. */
@Composable
fun StatusTone.badgeColors(): Pair<Color, Color> = with(MaterialTheme.colorScheme) {
    when (this@badgeColors) {
        StatusTone.NEUTRAL -> secondaryContainer to onSecondaryContainer
        StatusTone.ACTIVE -> primaryContainer to onPrimaryContainer
        StatusTone.UNSUPPORTED, StatusTone.WARNING, StatusTone.ERROR -> ProblemRed to OnProblemRed
    }
}

/** Background of a card or notice: slightly red for a problem. */
@Composable
fun StatusTone.cardColor(): Color {
    val base = MaterialTheme.colorScheme.surfaceContainerLow
    return if (isProblem) ProblemRed.copy(alpha = 0.16f).compositeOver(base) else base
}

private val StatusTone.isProblem get() = this != StatusTone.NEUTRAL && this != StatusTone.ACTIVE

/** The symbol of a notice that doesn't bring its own. */
val StatusTone.icon: ImageVector
    get() = when (this) {
        StatusTone.NEUTRAL -> Icons.Rounded.Info
        StatusTone.ACTIVE -> Icons.Rounded.CheckCircle
        StatusTone.UNSUPPORTED -> Icons.Rounded.Block
        StatusTone.WARNING -> Icons.Rounded.PriorityHigh
        StatusTone.ERROR -> Icons.Rounded.ErrorOutline
    }

/** The round symbol in front of a status. [isBusy] puts a spinner around the large one. */
@Composable
fun StatusBadge(icon: ImageVector, tone: StatusTone, isLarge: Boolean = false, isBusy: Boolean = false) {
    val (container, content) = tone.badgeColors()
    val background by animateColorAsState(container, label = "badge")
    val tint by animateColorAsState(content, label = "symbol")
    Box(modifier = Modifier.size(if (isLarge) 64.dp else 40.dp), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier.size(if (isLarge) 56.dp else 40.dp).clip(CircleShape).background(background),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(if (isLarge) 30.dp else 22.dp))
        }
        if (isLarge && isBusy) CircularProgressIndicator(modifier = Modifier.size(64.dp), strokeWidth = 3.dp)
    }
}

/**
 * How a feature is doing, at the top of its page. For single problems further down use [Notice].
 *
 * @param steps what the user has to do, in order
 * @param content more lines below the text
 */
@Composable
fun StatusCard(
    title: String,
    text: String,
    tone: StatusTone,
    modifier: Modifier = Modifier,
    icon: ImageVector = tone.icon,
    isBusy: Boolean = false,
    steps: List<String> = emptyList(),
    content: @Composable ColumnScope.() -> Unit = {}
) {
    PlainCard(modifier, tone) {
        Row(modifier = Modifier.animateContentSize(), verticalAlignment = Alignment.CenterVertically) {
            StatusBadge(icon, tone, isLarge = true, isBusy = isBusy)
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                content()
            }
        }
        if (steps.isNotEmpty()) Steps(steps, modifier = Modifier.padding(start = 80.dp))
    }
}

/**
 * Something the user should know, inside a [SettingsCard]. [NoticeCard] is the same with a card of its own.
 *
 * @param steps what the user has to do, in order
 * @param detail the technical reason, shown smaller
 * @param onDismiss shows a button that closes the notice
 * @param actions buttons that solve it, see [NoticeAction]
 */
@Composable
fun Notice(
    title: String,
    text: String?,
    modifier: Modifier = Modifier,
    tone: StatusTone = StatusTone.WARNING,
    icon: ImageVector = tone.icon,
    steps: List<String> = emptyList(),
    detail: String? = null,
    onDismiss: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null
) {
    val background = if (!tone.isProblem) Modifier else {
        Modifier.clip(RoundedCornerShape(12.dp)).background(tone.cardColor()).padding(12.dp)
    }
    NoticeContent(title, text, modifier.then(background), tone, icon, steps, detail, onDismiss, actions)
}

@Composable
private fun NoticeContent(
    title: String,
    text: String?,
    modifier: Modifier,
    tone: StatusTone,
    icon: ImageVector,
    steps: List<String>,
    detail: String?,
    onDismiss: (() -> Unit)?,
    actions: (@Composable () -> Unit)?
) {
    // With only a line or two, the badge is centered next to them.
    val isShort = steps.isEmpty() && detail == null && actions == null
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = if (isShort) Alignment.CenterVertically else Alignment.Top
    ) {
        StatusBadge(icon, tone)
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            text?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (steps.isNotEmpty()) Steps(steps, modifier = Modifier.padding(top = 4.dp))
            detail?.let { Note(it) }
            actions?.let {
                FlowRow(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) { it() }
            }
        }
        onDismiss?.let {
            IconButton(onClick = it) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.notices_dismiss)) }
        }
    }
}

/** A [Notice] that stands on its own. */
@Composable
fun NoticeCard(
    title: String,
    text: String?,
    modifier: Modifier = Modifier,
    tone: StatusTone = StatusTone.WARNING,
    icon: ImageVector = tone.icon,
    steps: List<String> = emptyList(),
    detail: String? = null,
    onDismiss: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null
) {
    PlainCard(modifier, tone) {
        NoticeContent(title, text, Modifier, tone, icon, steps, detail, onDismiss, actions)
    }
}

/** The button of a [Notice]. */
@Composable
fun NoticeAction(text: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick) { Text(text) }
}

/** The firmware's service, which many features talk to, doesn't answer. */
@Composable
fun HeadUnitNotice(modifier: Modifier = Modifier) {
    NoticeCard(
        title = stringResource(R.string.common_head_unit_not_reachable),
        text = stringResource(R.string.notices_system_service_doesnt_answer_this),
        modifier = modifier,
        icon = Icons.Rounded.LinkOff,
        detail = "Service: com.syu.ms"
    )
}

/** Numbered instructions. */
@Composable
fun Steps(steps: List<String>, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        steps.forEachIndexed { index, step -> MarkedLine("${index + 1}.", step) }
    }
}

/** [text] with [mark] in front; further lines start below the text, not below the mark. */
@Composable
internal fun MarkedLine(mark: String, text: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Row {
        Text(
            mark,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = color,
            modifier = Modifier.width(24.dp)
        )
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.weight(1f))
    }
}

/** What to do when the part of FYT++ inside the firmware isn't running, for [Notice] and [StatusCard]. */
fun vectorSteps(scope: String? = null): List<String> = listOf(
    if (scope != null) str(R.string.notices_open_vector_lsposed_manager_enable, scope)
    else str(R.string.notices_open_vector_lsposed_manager_enable_2),
    str(R.string.notices_restart_head_unit_this_also)
)
