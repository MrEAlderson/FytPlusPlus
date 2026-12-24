package de.marcely.fytplusplus.ui.features

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.ui.components.DetailHeader
import de.marcely.fytplusplus.ui.components.ListDetailLayout
import de.marcely.fytplusplus.ui.components.NoticeAction
import de.marcely.fytplusplus.ui.components.NoticeCard
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingRow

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
        title = stringResource(R.string.common_features),
        items = ordered,
        idOf = Feature::id,
        selectedId = selectedId,
        onSelectedIdChange = { selectedId = it },
        modifier = modifier,
        list = { highlightedId ->
            if (isInitialCheckDone && activeMode == null) {
                NoticeCard(
                    title = stringResource(R.string.common_access_isnt_set_up),
                    text = stringResource(R.string.features_most_features_need),
                    icon = Icons.Rounded.Lock
                ) { NoticeAction(stringResource(R.string.common_set_up), onOpenAccess) }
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
        if (!isUnlocked) AccessNotice(feature.requires, onOpenAccess)
        FeatureDetails(feature, isUnlocked)
    }
}

@Composable
private fun FeatureRow(feature: Feature, isSelected: Boolean, isUnlocked: Boolean, onClick: () -> Unit) {
    val state = feature.rowState(isUnlocked)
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
        Switch(checked = toggle.isChecked, onCheckedChange = toggle.onCheckedChange, enabled = toggle.isUsable)
    }
}
