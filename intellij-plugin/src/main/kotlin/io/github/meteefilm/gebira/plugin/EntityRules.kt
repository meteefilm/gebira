package io.github.meteefilm.gebira.plugin

data class Rule(val required: String = "", val excluded: Boolean = false, val soft: String? = null)
data class RuleSite(val field: Field, val start: Int, val indent: String, val initial: Rule,
                    val ranges: Map<String, IntRange>, val softAllowed: Boolean, val locked: Boolean)

object EntityRules {
    fun edits(site: RuleSite, next: Rule): List<TextEdit> {
        val old = site.initial
        if (next == old) return emptyList()
        val f = site.field
        require(!site.locked) { "Edit ${f.name} directly to preserve its annotations." }
        require(!next.excluded || (!f.key && next.required.isEmpty())) { "Cannot exclude a key or required field." }
        require(next.required.isEmpty() || f.type !in listOf("boolean","int","long","short","byte","char","float","double")) {
            "Required needs a boxed field: ${f.name}"
        }
        val changes = mutableListOf<TextEdit>()
        val additions = mutableListOf<String>()
        fun change(key: String, text: String?) {
            val range = site.ranges[key]
            if (range == null) {
                if (text != null) additions.add(text)
            } else changes.add(TextEdit(range.first, range.last + 1, text.orEmpty()))
        }
        if (old.required != next.required) {
            val suffix = when (next.required) {
                "", "Default" -> ""
                "I", "U", "I + U" -> next.required.split(" + ").joinToString(", ", "({", "})") { "$SERVICE_ANNOTATION.Mode.$it" }
                else -> error("Unsupported mode")
            }
            change("Required", if (next.required.isEmpty()) null else "@$ANNOTATION_PACKAGE.GebiRequired$suffix")
        }
        if (old.excluded != next.excluded)
            change("Exclude", if (next.excluded) "@$ANNOTATION_PACKAGE.GebiExclude" else null)
        if (old.soft != next.soft) {
            val value = next.soft
            if (value != null) {
                require(site.softAllowed && value.none { it.isISOControl() } && when (f.type) {
                    "java.lang.String" -> true
                    "java.lang.Boolean", "boolean" -> value in listOf("true","false")
                    "java.lang.Integer", "int" -> value.toIntOrNull() != null
                    "java.lang.Long", "long" -> value.toLongOrNull() != null
                    else -> false
                }) { "Invalid soft delete value for ${f.name} (${f.type})." }
            }
            change("SoftDelete", value?.let { "@$ANNOTATION_PACKAGE.GebiSoftDelete(" + Generator.quote(it) + ")" })
        }
        if (additions.isNotEmpty()) {
            val sep = "\n" + site.indent
            changes.add(TextEdit(site.start, site.start, additions.joinToString(sep, postfix = sep)))
        }
        return changes.sortedByDescending { it.end }
    }
}
