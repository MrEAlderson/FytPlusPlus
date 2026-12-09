package de.marcely.fytplusplus.ui.features

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.ui.components.DetailHeader
import de.marcely.fytplusplus.ui.components.ListDetailLayout
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingRow
import de.marcely.fytplusplus.ui.components.StatusTone

/**
 * The grouped list of features and the details of the selected one.
 *
 * @param activeMode the working access mode, null if there is none
 * @param isInitialCheckDone false while the saved access mode is still being verified
 * @param onOpenAccess leads to where access is set up
 */
@Composable
fun FeaturesScreen(
    activeMode: AccessMode?,
    isInitialCheckDone: Boolean,
    onOpenAccess: () -> Unit,
    modifier: Modifier = Modifier,
    features: List<Feature> = FEATURES
) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    features.forEach { key(it.id) { it.KeepFresh() } }

    // In the order of the list, so that a wide screen starts with the top row selected.
    val ordered = features.sortedBy { it.category }

    ListDetailLayout(
        title = "Features",
        items = ordered,
        idOf = Feature::id,
        selectedId = selectedId,
        onSelectedIdChange = { selectedId = it },
        modifier = modifier,
        list = { highlightedId ->
            if (isInitialCheckDone && activeMode == null) {
                AccessHint("No shell access. Most features need it.", onOpenAccess)
            }
            FeatureCategory.entries.forEach { category ->
                val inCategory = ordered.filter { it.category == category }
                if (inCategory.isEmpty()) return@forEach
                SectionLabel(category.title)
                inCategory.forEach { feature ->
                    key(feature.id) {
                        FeatureRow(
                            feature = feature,
                            isSelected = feature.id == highlightedId,
                            isUnlocked = feature.requires.isMetBy(activeMode),
                            onClick = { selectedId = feature.id }
                        )
                    }
                }
            }
        }
    ) { feature ->
        val isUnlocked = feature.requires.isMetBy(activeMode)
        val toggle = if (isUnlocked) feature.state().toggle else null
        DetailHeader(icon = feature.icon, title = feature.title, description = feature.description) {
            toggle?.let { ToggleControl(it) }
        }
        if (!isUnlocked) {
            AccessHint("${feature.title}: ${feature.requires.lockedText.lowercase()}.", onOpenAccess)
        }
        feature.Details(isUnlocked)
    }
}

@Composable
private fun FeatureRow(feature: Feature, isSelected: Boolean, isUnlocked: Boolean, onClick: () -> Unit) {
    val state = if (isUnlocked) feature.state() else FeatureState(feature.requires.lockedText, StatusTone.WARNING)
    SettingRow(
        icon = feature.icon,
        title = feature.title,
        status = state.status,
        statusTone = state.tone,
        isSelected = isSelected,
        onClick = onClick
    ) {
        val toggle = state.toggle
        when {
            !isUnlocked -> Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(20.dp))
            toggle != null -> ToggleControl(toggle)
            else -> Icon(Icons.Rounded.ChevronRight, contentDescription = null)
        }
    }
}

@Composable
private fun ToggleControl(toggle: FeatureToggle) {
    if (toggle.isLoading) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
    } else {
        Switch(checked = toggle.isChecked, onCheckedChange = toggle.onCheckedChange)
    }
}

@Composable
private fun AccessHint(text: String, onOpenAccess: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onOpenAccess) {
                Text("Set up", color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}
