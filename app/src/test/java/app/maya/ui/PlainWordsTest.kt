package app.maya.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * UX-8: a word check of the everyday screens. Every string literal in the first run, Home, the permission guide and
 * Settings (and the word lists they show) is read straight from the source and checked for technical words.
 */
class PlainWordsTest {
    private val banned = listOf("API", "MCP", "GGUF", "127.0.0.1", "proot", "harness", "OAuth", "localhost", "JSON")

    /** Everyday-screen sources, relative to app/src/main/java/app/maya/ui. */
    private val folders = listOf("firstrun", "home", "permission", "settings")

    private fun root(): File {
        val candidates = listOf("src/main/java/app/maya/ui", "app/src/main/java/app/maya/ui")
        return candidates.map(::File).firstOrNull { it.isDirectory }
            ?: error("everyday screen sources not found from " + File(".").absolutePath)
    }

    private val literal = Regex("\"((?:[^\"\\\\\\n]|\\\\.)*)\"")

    /** The banned words found in [text], as whole words, any case. */
    fun findBanned(text: String): List<String> = banned.filter { w ->
        Regex("(?<![A-Za-z0-9_])" + Regex.escape(w) + "(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE).containsMatchIn(text)
    }

    private fun strings(): List<Pair<String, String>> = folders.flatMap { f ->
        File(root(), f).walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
            file.readLines()
                .filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") || it.trimStart().startsWith("/*") }
                .flatMap { line -> literal.findAll(line).map { file.name to it.groupValues[1] }.toList() }
        }.toList()
    }

    @Test
    fun ux8_everydayScreens_haveNoTechnicalWords() {
        val all = strings()
        assertTrue("found too few strings to be a real check: ${all.size}", all.size > 50)
        val bad = all.filter { findBanned(it.second).isNotEmpty() }
        assertEquals("technical words on everyday screens: $bad", emptyList<Pair<String, String>>(), bad)
    }

    @Test
    fun ux8_theCheckItselfCatchesThem() {
        assertEquals(listOf("API"), findBanned("Paste your API key"))
        assertEquals(listOf("GGUF"), findBanned("gemma.gguf"))
        assertEquals(listOf("127.0.0.1"), findBanned("server on 127.0.0.1:8765"))
        assertEquals(listOf("harness"), findBanned("Pick a harness"))
        assertEquals(emptyList<String>(), findBanned("Rapid replies"))
        assertEquals(emptyList<String>(), findBanned("Maya needs to see and tap the screen."))
    }
}
