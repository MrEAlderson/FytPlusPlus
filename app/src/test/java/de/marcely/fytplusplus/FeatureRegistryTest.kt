package de.marcely.fytplusplus

import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.ui.features.DEVELOPER_FEATURES
import de.marcely.fytplusplus.ui.features.FEATURES
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.Privilege
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureRegistryTest {

    @Test
    fun idsAreUnique() {
        // The selection is saved by id, and the list is keyed by it.
        assertEquals(FEATURES.size, FEATURES.map { it.id }.toSet().size)
    }

    @Test
    fun developerToolsAreOnlyListedUnderDeveloper() {
        assertTrue(FEATURES.none { it.category == FeatureCategory.DEVELOPER })
        assertTrue(DEVELOPER_FEATURES.none { it in FEATURES })
        assertTrue(DEVELOPER_FEATURES.any { it.id == "keep_alive" })
    }

    @Test
    fun noneNeedsNoAccess() {
        assertTrue(Privilege.NONE.isMetBy(null))
    }

    @Test
    fun shellIsMetByAnyAccessMode() {
        assertFalse(Privilege.SHELL.isMetBy(null))
        AccessMode.entries.forEach { assertTrue(it.name, Privilege.SHELL.isMetBy(it)) }
    }

    @Test
    fun rootIsOnlyMetByRoot() {
        assertFalse(Privilege.ROOT.isMetBy(null))
        AccessMode.entries.forEach { assertEquals(it.name, it == AccessMode.ROOT, Privilege.ROOT.isMetBy(it)) }
    }
}
