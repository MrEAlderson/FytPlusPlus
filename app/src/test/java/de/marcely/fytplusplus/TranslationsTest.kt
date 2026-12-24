package de.marcely.fytplusplus

import androidx.test.ext.junit.runners.AndroidJUnit4
import de.marcely.fytplusplus.ui.navigation.AppTab
import de.marcely.fytplusplus.util.plural
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.w3c.dom.Element

/** Every language is complete, takes the same values as the English texts, and follows the system. */
@RunWith(AndroidJUnit4::class)
class TranslationsTest {
    private val res = File("src/main/res")

    @Test
    fun everyLanguage_hasEveryText() {
        val english = texts("values")
        LANGUAGES.forEach { language ->
            assertEquals(language, english.keys, texts("values-$language").keys)
        }
    }

    /** A missing or additional one crashes or shows the wrong thing. */
    @Test
    fun everyLanguage_takesTheSameValues() {
        val english = texts("values")
        LANGUAGES.forEach { language ->
            texts("values-$language").forEach { (name, variants) ->
                val expected = values(english.getValue(name).first())
                variants.forEach { assertEquals("$language $name", expected, values(it)) }
            }
        }
    }

    @Test
    @Config(qualifiers = "de")
    fun german_followsTheSystem() = assertEquals("Funktionen", AppTab.FEATURES.title)

    @Test
    @Config(qualifiers = "ru")
    fun russian_hasItsOwnPlurals() {
        val events = listOf(1, 2, 5, 21).map { plural(R.plurals.events_events, it, it) }
        assertEquals(listOf("1 событие", "2 события", "5 событий", "21 событие"), events)
    }

    @Test
    @Config(qualifiers = "ja")
    fun anUnknownLanguage_isEnglish() = assertEquals("Features", AppTab.FEATURES.title)

    /** Name to text, or to each of the forms for a plural. */
    private fun texts(folder: String): Map<String, List<String>> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings.xml")).documentElement
        val result = mutableMapOf<String, List<String>>()
        for (i in 0 until root.childNodes.length) {
            val node = root.childNodes.item(i) as? Element ?: continue
            if (node.getAttribute("translatable") == "false") continue
            val items = node.getElementsByTagName("item")
            result[node.getAttribute("name")] =
                if (items.length == 0) listOf(node.textContent) else List(items.length) { items.item(it).textContent }
        }
        assertTrue(folder, result.isNotEmpty())
        return result
    }

    private fun values(text: String): Set<String> = VALUE.findAll(text).map { it.value }.toSet()

    private companion object {
        val LANGUAGES = listOf("de", "es", "fr", "it", "ko", "pl", "ru", "tr", "uk", "vi")
        val VALUE = Regex("""%(\d+\$)?(\.\d)?[sdf]""")
    }
}
