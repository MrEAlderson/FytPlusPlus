package de.marcely.fytplusplus.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** From this width on, list and details are shown side by side. */
private val TWO_PANE_MIN_WIDTH = 640.dp

/**
 * A list on the left and the selected entry's details on the right; on narrow screens one of the
 * two at a time. Both panes scroll on their own.
 *
 * @param title the list's heading, also the label of the way back to it
 * @param selectedId null for none; wide screens then show the first entry
 * @param list the list's rows; `selectedId` is null if no row should be highlighted
 * @param details the selected entry's page; its children are spaced
 */
@Composable
fun <T> ListDetailLayout(
    title: String,
    items: List<T>,
    idOf: (T) -> String,
    selectedId: String?,
    onSelectedIdChange: (String?) -> Unit,
    modifier: Modifier = Modifier,
    list: @Composable ColumnScope.(selectedId: String?) -> Unit,
    details: @Composable (T) -> Unit
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isTwoPane = maxWidth >= TWO_PANE_MIN_WIDTH
        val selected = items.firstOrNull { idOf(it) == selectedId }
            ?: if (isTwoPane) items.firstOrNull() else null

        val listPane: @Composable (Modifier) -> Unit = { paneModifier ->
            Column(
                modifier = paneModifier
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                ScreenHeader(title = title, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp))
                list(selected?.takeIf { isTwoPane }?.let(idOf))
            }
        }
        val detailPane: @Composable (T, Modifier) -> Unit = { item, paneModifier ->
            // Keyed so that another entry starts at the top, with its sections closed.
            key(idOf(item)) {
                Column(
                    modifier = paneModifier
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (!isTwoPane) {
                        TextButton(onClick = { onSelectedIdChange(null) }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(title)
                        }
                    }
                    details(item)
                }
            }
        }

        if (isTwoPane) {
            Row(modifier = Modifier.fillMaxSize()) {
                listPane(Modifier.weight(0.42f).fillMaxHeight())
                VerticalDivider()
                selected?.let { detailPane(it, Modifier.weight(0.58f).fillMaxHeight()) }
            }
        } else if (selected == null) {
            listPane(Modifier.fillMaxSize())
        } else {
            BackHandler { onSelectedIdChange(null) }
            detailPane(selected, Modifier.fillMaxSize())
        }
    }
}
