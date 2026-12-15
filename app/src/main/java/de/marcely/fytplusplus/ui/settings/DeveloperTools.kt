package de.marcely.fytplusplus.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.ui.components.DetailHeader
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingRow
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.DEVELOPER_FEATURES
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureState

/**
 * The [DEVELOPER_FEATURES] on the Developer page: one block per tool. Most are closed until
 * tapped; those with [Feature.isSubpage] lead to a page of their own instead.
 *
 * @param activeMode the working access mode, null if there is none
 * @param onOpenAccess leads to where access is set up
 * @param onOpenPage opens the page of a tool with [Feature.isSubpage]
 */
@Composable
fun DeveloperTools(activeMode: AccessMode?, onOpenAccess: () -> Unit, onOpenPage: (Feature) -> Unit) {
    SectionLabel("Tools")
    DEVELOPER_FEATURES.forEach { feature ->
        key(feature.id) {
            DeveloperTool(feature, feature.requires.isMetBy(activeMode), onOpenAccess, onOpenPage)
        }
    }
}

/** The page of a tool with [Feature.isSubpage], below the Developer page. */
@Composable
fun DeveloperToolPage(feature: Feature, activeMode: AccessMode?, onBack: () -> Unit, onOpenAccess: () -> Unit) {
    val isUnlocked = feature.requires.isMetBy(activeMode)
    BackHandler(onBack = onBack)
    TextButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text("Developer")
    }
    DetailHeader(icon = feature.icon, title = feature.title, description = feature.description)
    if (!isUnlocked) {
        Row {
            Text(
                text = "${feature.title}: ${feature.requires.lockedText.lowercase()}.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onOpenAccess) { Text("Set up") }
        }
    }
    feature.Details(isUnlocked)
}

@Composable
private fun DeveloperTool(
    feature: Feature,
    isUnlocked: Boolean,
    onOpenAccess: () -> Unit,
    onOpenPage: (Feature) -> Unit
) {
    var isExpanded by rememberSaveable(feature.id) { mutableStateOf(false) }
    val state = if (isUnlocked) feature.state() else FeatureState(feature.requires.lockedText, StatusTone.WARNING)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(bottom = if (isExpanded) 12.dp else 0.dp)) {
            SettingRow(
                icon = feature.icon,
                title = feature.title,
                status = state.status,
                statusTone = state.tone,
                isSelected = false,
                onClick = { if (feature.isSubpage) onOpenPage(feature) else isExpanded = !isExpanded }
            ) {
                when {
                    !isUnlocked && !feature.isSubpage -> Icon(Icons.Rounded.Lock, contentDescription = null)
                    feature.isSubpage -> Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                    isExpanded -> Icon(Icons.Rounded.ExpandLess, contentDescription = "Collapse")
                    else -> Icon(Icons.Rounded.ExpandMore, contentDescription = "Expand")
                }
            }
            AnimatedVisibility(visible = isExpanded && !feature.isSubpage) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = feature.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!isUnlocked) {
                        Row {
                            Text(
                                text = "${feature.title}: ${feature.requires.lockedText.lowercase()}.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onOpenAccess) { Text("Set up") }
                        }
                    }
                    feature.Details(isUnlocked)
                }
            }
        }
    }
}
