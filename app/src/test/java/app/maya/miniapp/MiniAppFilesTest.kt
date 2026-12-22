package app.maya.miniapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** MA-1, MA-5: the model's files in Maya's strict format, the manifest, and the checks before saving. */
class MiniAppFilesTest {
    @Test
    fun ma5_parse_strictFormat_fencesOff_unknownNamesAndPathsLeftOut() {
        val answer = """
Sure! Here it is.
=== FILE: manifest.json ===
```json
{"id":"expense-tracker","name":"Expense tracker","share":{"accepts":"image/*"},"widget":{"title":"Expenses","lines":[{"label":"This month","op":"sum","field":"amount","period":"month","prefix":"₹"}]}}
```
=== FILE: index.html ===
<html><head><link rel="stylesheet" href="style.css"></head><body><div id="app"></div><script src="app.js"></script></body></html>
=== FILE: app.js ===
(function(){ var rows = maya.rows(); document.getElementById('app').textContent = rows.length; })();
=== FILE: ../evil.js ===
alert(1)
=== FILE: secret.sh ===
rm -rf /
=== FILE: data.json ===
{"rows":[]}
=== END ===
Enjoy!
""".trimIndent()
        val f = MiniAppFiles.parse(answer)
        assertEquals(listOf("manifest.json", "index.html", "app.js", "evil.js", "data.json"), f.keys.toList())
        assertTrue(f.getValue("manifest.json").trim().startsWith("{"))
        assertFalse(f.getValue("manifest.json").contains("```"))
        assertFalse(f.getValue("data.json").contains("Enjoy"))
        assertEquals(emptyList<String>(), MiniAppFiles.problems(f - "evil.js"))
        val m = MiniAppManifest.parse(f["manifest.json"])!!
        assertEquals("expense-tracker", m.id)
        assertEquals("Expense tracker", m.name)
        assertNotNull(m.share)
        assertEquals("sum", m.widget!!.lines[0].op)
        assertFalse(m.network)
    }

    @Test
    fun ma5_allowedNames_neverAPath() {
        for (n in listOf("index.html", "app.js", "style.css", "data.json", "manifest.json", "chart-helper.js")) assertTrue(n, MiniAppFiles.allowedName(n))
        for (n in listOf("../a.js", "/etc/passwd", "a/b.js", "x.sh", "x.kt", ".hidden.js", "", "A.JS")) assertFalse(n, MiniAppFiles.allowedName(n))
    }

    @Test
    fun ma5_problems_inPlainWords() {
        val p = MiniAppFiles.problems(mapOf("app.js" to "function f( { }", "index.html" to "<html><body><script src=\"https://cdn.example.com/x.js\"></script></body></html>",
            "manifest.json" to "not json", "data.json" to "{rows:"))
        assertTrue(p.toString(), p.any { it.startsWith("manifest.json isn't") })
        assertTrue(p.toString(), p.any { it.startsWith("data.json isn't valid") })
        assertTrue(p.toString(), p.any { it.contains("loads a script from the web") })
        assertTrue(p.toString(), p.any { it.startsWith("app.js:") })
        assertTrue(MiniAppFiles.problems(mapOf("index.html" to "<div></div>")).contains("manifest.json is missing"))
        // a manifest that allows the network may load from the web
        val net = MiniAppFiles.problems(mapOf("manifest.json" to "{\"name\":\"N\",\"network\":true}",
            "index.html" to "<html><body><script src=\"https://cdn.example.com/x.js\"></script></body></html>"))
        assertTrue(net.toString(), net.isEmpty())
        assertTrue(MiniAppFiles.problems(mapOf("manifest.json" to "{\"name\":\"N\"}", "index.html" to "<div></div>",
            "app.js" to "import x from './x.js'\nx()")).any { it.contains("import/export") })
    }

    @Test
    fun ma5_syntaxProblem_bracketsQuotesCommentsRegexTemplates() {
        assertNull(MiniAppFiles.syntaxProblem("""
            // a comment with ( and {
            /* a block ) comment */
            const re = /[)}\]]+/g, t = `a ${'$'}{b} )`, s = "}" + ')';
            function f(a) { return a.replace(/\/+/g, '/').split(/[{]/); }
            const half = 10 / 2 / 1;
            if (x) { y = (z[0] + 1) / 2; }
        """.trimIndent()))
        assertNotNull(MiniAppFiles.syntaxProblem("function f() { return 1;"))
        assertNotNull(MiniAppFiles.syntaxProblem("var a = (1 + 2];"))
        assertNotNull(MiniAppFiles.syntaxProblem("var s = 'never closed;\nvar t = 1;"))
        assertNotNull(MiniAppFiles.syntaxProblem("var x = 1; }"))
        assertTrue(MiniAppFiles.syntaxProblem("if (a) {\n  b();\n")!!.contains("line 1"))
    }

    @Test
    fun ma5_inlineScriptsAndScriptsToCheck() {
        val html = "<html><body><script src=\"app.js\"></script><script>var a = 1;</script><SCRIPT type=\"text/javascript\">b()</SCRIPT></body></html>"
        assertEquals(listOf("var a = 1;", "b()"), MiniAppFiles.inlineScripts(html))
        val s = MiniAppFiles.scriptsToCheck(mapOf("index.html" to html, "app.js" to "x()"))
        assertEquals(listOf("app.js", "index.html script 1", "index.html script 2"), s.map { it.first })
    }

    @Test
    fun ma5_format_roundTrips() {
        val files = linkedMapOf("manifest.json" to "{\"name\":\"A\"}\n", "index.html" to "<div>a</div>\n")
        assertEquals(files, MiniAppFiles.parse(MiniAppFiles.format(files)))
    }

    @Test
    fun ma1_manifest_lenient() {
        assertNull(MiniAppManifest.parse("{}"))
        assertNull(MiniAppManifest.parse("[1]"))
        val m = MiniAppManifest.parse("{\"id\":\"../../x\",\"name\":\"Petrol Log!\",\"share\":true,\"widget\":{\"lines\":[" +
            "{\"op\":\"weird\"},{\"op\":\"sum\",\"period\":\"decade\"},{},{},{},{}]}}")!!
        assertEquals("petrol-log", m.id) // (a bad id: the name's slug)
        assertEquals("image/*", m.share!!.accepts)
        assertEquals(WidgetSpec.MAX_LINES, m.widget!!.lines.size)
        assertEquals("count", m.widget!!.lines[0].op)
        assertEquals("all", m.widget!!.lines[1].period)
        assertEquals(m, MiniAppManifest.parse(m.toJson().toString()))
        assertEquals("mini-app", MiniAppManifest.slug("!!!"))
        assertTrue(MiniAppManifest.validId("expense-tracker-2"))
        assertFalse(MiniAppManifest.validId("../x"))
        assertFalse(MiniAppManifest.validId("-x"))
    }
}
