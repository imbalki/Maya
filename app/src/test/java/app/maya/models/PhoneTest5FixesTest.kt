package app.maya.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phone test 5 (Narzo 20): "Try it" answer markdown, speed line and request settings (LM-5, UX-6). */
class PhoneTest5FixesTest {
    private val B = MiniMarkdown.Style.BOLD
    private val I = MiniMarkdown.Style.ITALIC
    private val C = MiniMarkdown.Style.CODE

    // ---- LM-5: markdown in the answer

    @Test
    fun lm5_markdown_bold_losesStars() {
        val r = MiniMarkdown.render("The capital is **Paris**, in __France__.")
        assertEquals("The capital is Paris, in France.", r.text)
        assertEquals(listOf("Paris", "France"), r.styled(B))
    }

    @Test
    fun lm5_markdown_italic_andSnakeCaseLeftAlone() {
        val r = MiniMarkdown.render("It is *very* old and _quite_ big; see my_var_name.")
        assertEquals("It is very old and quite big; see my_var_name.", r.text)
        assertEquals(listOf("very", "quite"), r.styled(I))
    }

    @Test
    fun lm5_markdown_boldWithItalicInside() {
        val r = MiniMarkdown.render("**a *b* c**")
        assertEquals("a b c", r.text)
        assertEquals(listOf("a b c"), r.styled(B))
        assertEquals(listOf("b"), r.styled(I))
    }

    @Test
    fun lm5_markdown_lists_bulletsAndNumbers() {
        val r = MiniMarkdown.render("Fruits:\n- apple\n* **pear**\n+ fig\n1. one\n2) two")
        assertEquals("Fruits:\n\u2022 apple\n\u2022 pear\n\u2022 fig\n1. one\n2. two", r.text)
        assertEquals(listOf("pear"), r.styled(B))
    }

    @Test
    fun lm5_markdown_headingIsBoldLine_ruleLeftOut() {
        val r = MiniMarkdown.render("## Summary\n---\nDone.")
        assertEquals("Summary\nDone.", r.text)
        assertEquals(listOf("Summary"), r.styled(B))
    }

    @Test
    fun lm5_markdown_inlineCode_notStyledInside() {
        val r = MiniMarkdown.render("Run `ls **-la**` now")
        assertEquals("Run ls **-la** now", r.text)
        assertEquals(listOf("ls **-la**"), r.styled(C))
        assertTrue(r.styled(B).isEmpty())
    }

    @Test
    fun lm5_markdown_codeBlock_keptAsWritten() {
        val r = MiniMarkdown.render("Code:\n```kotlin\nval x = **1**\nprint(x)\n```\nEnd")
        assertEquals("Code:\nval x = **1**\nprint(x)\nEnd", r.text)
        assertEquals(listOf("val x = **1**\nprint(x)"), r.styled(C))
        assertTrue(r.styled(B).isEmpty())
    }

    @Test
    fun lm5_markdown_unclosedWhileStreaming_staysPlain() {
        val r = MiniMarkdown.render("Half **writ")
        assertEquals("Half **writ", r.text)
        assertTrue(r.spans.isEmpty())
        val code = MiniMarkdown.render("```\nabc")
        assertEquals("abc", code.text)
        assertEquals(listOf("abc"), code.styled(C))
    }

    @Test
    fun lm5_markdown_spansInsideText() {
        val r = MiniMarkdown.render("# T\n- **x** `y` *z*\n\n")
        r.spans.forEach { assertTrue(it.start >= 0 && it.end <= r.text.length && it.start < it.end) }
        assertFalse(r.text.endsWith("\n"))
    }

    // ---- LM-5: speed line

    @Test
    fun lm5_speedLine_oneWord_onlyFirstWord() {
        assertEquals("First word after 1.4 s", LocalServerArgs.tryLine(1400, 3000, 1))
        assertEquals("First word after 0.9 s", LocalServerArgs.tryLine(900, 900, 0))
    }

    @Test
    fun lm5_speedLine_tooQuickAfterFirstWord_onlyFirstWord() {
        assertEquals("First word after 1.0 s", LocalServerArgs.tryLine(1000, 1199, 5))
    }

    @Test
    fun lm5_speedLine_enoughAnswer_showsSpeed() {
        assertEquals("First word after 1.0 s · 5.0 words a second", LocalServerArgs.tryLine(1000, 3000, 11))
        assertEquals("First word after 1.0 s · 5.0 words a second", LocalServerArgs.tryLine(1000, 1200, 2))
    }

    // ---- LM-5: request settings

    @Test
    fun lm5_askRequest_lowTemperature_andShortSystemMessage() {
        val o = org.json.JSONObject(LocalServerArgs.askRequest("bonsai", "Capital of France?"))
        assertEquals(0.2, o.getDouble("temperature"), 1e-9)
        val m = o.getJSONArray("messages")
        assertEquals(2, m.length())
        assertEquals("system", m.getJSONObject(0).getString("role"))
        assertEquals("Answer briefly and accurately.", m.getJSONObject(0).getString("content"))
        assertEquals("user", m.getJSONObject(1).getString("role"))
        assertEquals("Capital of France?", m.getJSONObject(1).getString("content"))
    }

    @Test
    fun lm5_askRequest_overridable() {
        val o = org.json.JSONObject(LocalServerArgs.askRequest("bonsai", "Hi", temperature = 0.7, system = null))
        assertEquals(0.7, o.getDouble("temperature"), 1e-9)
        assertEquals(1, o.getJSONArray("messages").length())
    }
}
