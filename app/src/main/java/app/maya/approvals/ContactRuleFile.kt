package app.maya.approvals

import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * The user's contact choices (AP-6), kept in one small text file in Maya's own storage: one rule a line,
 * `v1 <tab> kind <tab> choice <tab> app <tab> name <tab> time`, each field URL-encoded. Plain text on purpose (no JSON
 * library needed, so it runs in JVM tests); not encrypted, the file is private to the app.
 */
class ContactRuleFile(private val file: File) : RuleStore {
    private var cache: MutableList<ContactRule>? = null

    @Synchronized
    override fun all(): List<ContactRule> = load().toList()

    @Synchronized
    override fun put(rule: ContactRule) {
        val rules = load()
        val merged = rule.mergedWith(rules)
        rules.removeAll { it.sameSlot(rule) }
        rules.add(0, merged)
        save(rules)
    }

    @Synchronized
    override fun remove(rule: ContactRule): Boolean {
        val rules = load()
        val gone = rules.remove(rule)
        if (gone) save(rules)
        return gone
    }

    private fun load(): MutableList<ContactRule> {
        cache?.let { return it }
        val out = mutableListOf<ContactRule>()
        if (file.exists()) {
            runCatching { file.readLines(Charsets.UTF_8) }.getOrDefault(emptyList()).forEach { line ->
                parse(line)?.let { out.add(it) }
            }
        }
        cache = out
        return out
    }

    private fun save(rules: List<ContactRule>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(rules.joinToString("") { line(it) + "\n" }, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun dec(s: String) = URLDecoder.decode(s, "UTF-8")

        /** v1 without a number (as before), v2 with the contact's number as a seventh field (phone test 12). */
        fun line(r: ContactRule): String {
            val f = mutableListOf(if (r.number == null) "v1" else "v2", r.kind.name, r.choice.name, enc(r.app ?: ""), enc(r.name), r.createdAt.toString())
            if (r.number != null) f += enc(r.number)
            return f.joinToString("\t")
        }

        /** A line back to a rule; null for a broken line or one from a newer version (it is dropped, not guessed). */
        fun parse(line: String): ContactRule? {
            val f = line.trimEnd('\n', '\r').split('\t')
            if (!(f.size == 6 && f[0] == "v1") && !(f.size == 7 && f[0] == "v2")) return null
            return runCatching {
                val app = dec(f[3])
                val name = dec(f[4])
                val number = if (f.size == 7) dec(f[6]).ifEmpty { null } else null
                if (name.isBlank()) null
                else ContactRule(ActionKind.valueOf(f[1]), Choice.valueOf(f[2]), app.ifEmpty { null }, name, f[5].toLong(), number)
            }.getOrNull()
        }
    }
}
