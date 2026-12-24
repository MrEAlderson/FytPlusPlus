package de.marcely.fytplusplus.ui.events

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.FilterAltOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.events.AppEvent
import de.marcely.fytplusplus.events.EventApp
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventFilter
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.ui.common.rememberAppIconBitmap
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.badgeColors
import de.marcely.fytplusplus.ui.components.color
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme
import de.marcely.fytplusplus.util.str
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

private val EventCategory.label: String
    get() = when (this) {
        EventCategory.CAR -> str(R.string.events_car)
        EventCategory.AUTO_START -> str(R.string.common_auto_start)
        EventCategory.EXTRA_DIM -> "Extra Dim"
        EventCategory.SOUND -> str(R.string.common_sound)
        EventCategory.WIFI -> "Wi-Fi"
        EventCategory.SYSTEM -> str(R.string.common_system)
    }

private val EventCategory.icon: ImageVector
    get() = when (this) {
        EventCategory.CAR -> Icons.Rounded.DirectionsCar
        EventCategory.AUTO_START -> Icons.Rounded.PlayArrow
        EventCategory.EXTRA_DIM -> Icons.Rounded.BrightnessMedium
        EventCategory.SOUND -> Icons.AutoMirrored.Rounded.VolumeUp
        EventCategory.WIFI -> Icons.Rounded.Wifi
        EventCategory.SYSTEM -> Icons.Rounded.Settings
    }

@Composable
fun EventsScreen(modifier: Modifier = Modifier) {
    val events by EventLog.events.collectAsStateWithLifecycle()
    EventsContent(events = events, onClear = EventLog::clear, modifier = modifier)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EventsContent(
    events: List<AppEvent>,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    var query by rememberSaveable { mutableStateOf("") }
    var categoryNames by rememberSaveable { mutableStateOf(listOf<String>()) }
    var problemsOnly by rememberSaveable { mutableStateOf(false) }
    var isClearDialogVisible by remember { mutableStateOf(false) }

    val filter = EventFilter(query, categoryNames.map { EventCategory.valueOf(it) }.toSet(), problemsOnly)
    val groups = remember(events, filter) { groupByDay(filter.apply(events)) }
    val resetFilter = {
        query = ""
        categoryNames = emptyList()
        problemsOnly = false
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "header") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.common_events),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.events_what_fyt_plus_plus_did),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (events.isNotEmpty()) {
                    IconButton(onClick = { isClearDialogVisible = true }) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = stringResource(R.string.events_clear_events))
                    }
                }
            }
        }

        if (events.isNotEmpty()) {
            item(key = "filters") {
                Filters(
                    filter = filter,
                    events = events,
                    onQueryChange = { query = it },
                    onToggleCategory = { category ->
                        val name = category.name
                        categoryNames = if (name in categoryNames) categoryNames - name else categoryNames + name
                    },
                    onToggleProblems = { problemsOnly = !problemsOnly },
                    onReset = resetFilter
                )
            }
        }

        groups.forEach { (day, dayEvents) ->
            // Keyed by the newest event: with a wrong clock the same day can come up twice.
            stickyHeader(key = "day-${dayEvents.first().id}") { DayHeader(day, dayEvents.size) }
            items(dayEvents, key = { it.id }) { event ->
                EventCard(event, modifier = Modifier.animateItem())
            }
        }

        if (groups.isEmpty()) {
            item(key = "empty") {
                if (events.isEmpty()) {
                    EmptyState(
                        icon = Icons.Rounded.History,
                        title = stringResource(R.string.events_no_events_yet),
                        text = stringResource(R.string.events_acc_off_started_apps_extra)
                    )
                } else {
                    EmptyState(
                        icon = Icons.Rounded.FilterAltOff,
                        title = stringResource(R.string.events_no_matching_events),
                        text = stringResource(R.string.events_try_another_search_or_fewer),
                        action = { TextButton(onClick = resetFilter) { Text(stringResource(R.string.events_reset_filters)) } }
                    )
                }
            }
        }
    }

    if (isClearDialogVisible) {
        AlertDialog(
            onDismissRequest = { isClearDialogVisible = false },
            icon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null) },
            title = { Text(stringResource(R.string.events_clear_all_events)) },
            text = { Text(stringResource(R.string.events_whole_history_deleted_this_cant)) },
            confirmButton = {
                TextButton(onClick = {
                    isClearDialogVisible = false
                    resetFilter()
                    onClear()
                }) { Text(stringResource(R.string.common_clear), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { isClearDialogVisible = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}

@Composable
private fun Filters(
    filter: EventFilter,
    events: List<AppEvent>,
    onQueryChange: (String) -> Unit,
    onToggleCategory: (EventCategory) -> Unit,
    onToggleProblems: () -> Unit,
    onReset: () -> Unit
) {
    val counts = remember(events) { events.groupingBy { it.category }.eachCount() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = filter.query,
            onValueChange = onQueryChange,
            placeholder = { Text(stringResource(R.string.events_search_events_or_apps)) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = if (filter.query.isEmpty()) null else {
                {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.events_clear_search))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = filter.problemsOnly,
                onClick = onToggleProblems,
                label = { Text(stringResource(R.string.events_problems)) },
                leadingIcon = { ChipIcon(Icons.Rounded.WarningAmber) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.onErrorContainer
                )
            )
            // Only what there is to filter for.
            EventCategory.entries.filter { it in counts || it in filter.categories }.forEach { category ->
                FilterChip(
                    selected = category in filter.categories,
                    onClick = { onToggleCategory(category) },
                    label = { Text("${category.label} · ${counts[category] ?: 0}") },
                    leadingIcon = { ChipIcon(category.icon) }
                )
            }
            if (filter.isActive) {
                TextButton(onClick = onReset) { Text(stringResource(R.string.common_reset)) }
            }
        }
    }
}

@Composable
private fun ChipIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize))
}

@Composable
private fun DayHeader(day: String, count: Int) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = day,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = pluralStringResource(R.plurals.events_events, count, count),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** The same colors as everywhere else in the app. */
internal val EventLevel.tone: StatusTone
    get() = when (this) {
        EventLevel.INFO -> StatusTone.NEUTRAL
        EventLevel.SUCCESS -> StatusTone.ACTIVE
        EventLevel.WARNING -> StatusTone.WARNING
        EventLevel.ERROR -> StatusTone.ERROR
    }

@Composable
private fun EventCard(event: AppEvent, modifier: Modifier = Modifier) {
    val (container, content) = event.level.tone.badgeColors()
    Card(
        modifier = modifier.fillMaxWidth().animateContentSize(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(modifier = Modifier.padding(12.dp)) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape).background(container),
                contentAlignment = Alignment.Center
            ) {
                Icon(event.category.icon, contentDescription = event.category.label, tint = content, modifier = Modifier.size(22.dp))
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = event.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (event.level == EventLevel.ERROR) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (event.isProblem) {
                        Icon(
                            Icons.Rounded.WarningAmber,
                            contentDescription = stringResource(R.string.events_problem),
                            tint = event.level.tone.color(),
                            modifier = Modifier.padding(start = 6.dp).size(16.dp)
                        )
                    }
                    if (event.count > 1) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            shape = CircleShape,
                            modifier = Modifier.padding(start = 6.dp)
                        ) {
                            Text(
                                text = "×${event.count}",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                event.detail?.let { detail ->
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                event.apps.forEach { app -> EventAppRow(app) }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatTime(event.lastAt),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (event.count > 1) {
                    Text(
                        text = stringResource(R.string.events_since, formatTime(event.at)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        }
    }
}

@Composable
private fun EventAppRow(app: EventApp) {
    val icon by rememberAppIconBitmap(app.packageName, 96)
    Row(
        modifier = Modifier.padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val bitmap = icon
        if (bitmap != null) {
            Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.size(24.dp))
        } else {
            Icon(
                Icons.Rounded.Apps,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column {
            Text(
                text = app.label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            app.note?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun EmptyState(icon: ImageVector, title: String, text: String, action: @Composable () -> Unit = {}) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.outline)
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp)
        )
        action()
    }
}

private fun formatTime(millis: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis))

/** Consecutive events of the same day, with the day's label; keeps the order of [events]. */
internal fun groupByDay(
    events: List<AppEvent>,
    now: Long = System.currentTimeMillis()
): List<Pair<String, List<AppEvent>>> {
    val groups = mutableListOf<Pair<String, MutableList<AppEvent>>>()
    events.forEach { event ->
        val label = dayLabel(event.lastAt, now)
        if (groups.lastOrNull()?.first == label) groups.last().second += event
        else groups += label to mutableListOf(event)
    }
    return groups
}

private fun dayLabel(millis: Long, now: Long): String {
    fun dayOf(time: Long, offsetDays: Int = 0) = Calendar.getInstance().run {
        timeInMillis = time
        add(Calendar.DAY_OF_YEAR, offsetDays)
        get(Calendar.YEAR) to get(Calendar.DAY_OF_YEAR)
    }
    return when (dayOf(millis)) {
        dayOf(now) -> str(R.string.common_today)
        dayOf(now, -1) -> str(R.string.events_yesterday)
        else -> DateFormat.getDateInstance(DateFormat.FULL).format(Date(millis))
    }
}

internal fun sampleEvents(now: Long = System.currentTimeMillis()): List<AppEvent> {
    val minute = 60_000L
    return listOf(
        AppEvent(
            6, now - 2 * minute, EventCategory.AUTO_START, EventLevel.WARNING, "Restarted a killed app",
            "Trigger: periodic check",
            listOf(EventApp("com.example.speedcam", "Speed camera app", SAMPLE_NOTE)), count = 3, lastAt = now
        ),
        AppEvent(5, now - 8 * minute, EventCategory.WIFI, EventLevel.SUCCESS, "Wi-Fi connected", "Connected to \"MyHotspot\" (trigger: ACC ON)"),
        AppEvent(4, now - 9 * minute, EventCategory.EXTRA_DIM, EventLevel.SUCCESS, "Extra Dim re-applied", "Extra Dim re-applied (on, intensity 45) 5.1 s after the wake-up."),
        AppEvent(
            3, now - 9 * minute, EventCategory.AUTO_START, EventLevel.SUCCESS, "Started 2 items", "Trigger: ACC ON",
            listOf(EventApp("com.example.maps", "Maps"), EventApp("com.example.music", "Music"))
        ),
        AppEvent(2, now - 10 * minute, EventCategory.CAR, EventLevel.INFO, "Car switched on", "ACC ON received"),
        AppEvent(1, now - 26 * 60 * minute, EventCategory.WIFI, EventLevel.ERROR, "Wi-Fi not connected", "Hotspot not found.")
    )
}

private const val SAMPLE_NOTE = "had been killed; only its process was brought back"

@Preview(showBackground = true, widthDp = 900, heightDp = 700)
@Composable
private fun EventsPreview() {
    FytPlusPlusTheme { EventsContent(events = sampleEvents(), onClear = {}) }
}
