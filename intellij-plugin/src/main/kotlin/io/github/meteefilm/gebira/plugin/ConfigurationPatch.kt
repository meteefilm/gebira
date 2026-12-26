package io.github.meteefilm.gebira.plugin

data class TextEdit(val start: Int, val end: Int, val replacement: String)

data class Attribute(val key: String, val start: Int, val end: Int, val hasComment: Boolean)

data class AnnotationLocation(
    val end: Int,
    val hasParentheses: Boolean,
    val attributes: List<Attribute>,
    val insertion: Int
)

data class ExistingService(
    val original: String,
    val service: AnnotationLocation,
    val list: AnnotationLocation?,
    val classOffset: Int,
    val initial: Options
)

object ConfigurationPatch {
    fun edits(existing: ExistingService, target: Options, schema: Schema): List<TextEdit> {
        val oldService = Generator.serviceValues(existing.initial, schema)
        val newService = Generator.serviceValues(target, schema)
        val oldList = Generator.listValues(existing.initial, schema)
        val newList = Generator.listValues(target, schema)
        val edits = mutableListOf<TextEdit>()
        fun change(location: AnnotationLocation, previous: Map<String, String>, current: Map<String, String>) {
            val changed = current.filter { (key, value) -> previous[key] != value }
            val additions = linkedMapOf<String, String>()
            for ((key, value) in changed) {
                val attribute = location.attributes.find { it.key == key }
                if (attribute == null) additions[key] = value
                else {
                    require(!attribute.hasComment) { "Attribute $key contains a comment. Edit it directly to preserve the comment." }
                    edits += TextEdit(attribute.start, attribute.end, value)
                }
            }
            if (additions.isNotEmpty()) {
                val text = additions.entries.joinToString(",\n        ") { (key,value) -> "$key = $value" }
                val prefix = if (location.attributes.isEmpty()) "\n        " else ",\n        "
                val insertion = if (location.hasParentheses) prefix + text else "(\n        $text\n)"
                edits += TextEdit(location.insertion, location.insertion, insertion)
            }
        }
        change(existing.service, oldService, newService)
        if (existing.list != null) change(existing.list, oldList, newList)
        else if (oldList != newList) {
            val changed = newList.filter { (key,value) -> oldList[key] != value }
            edits += TextEdit(existing.service.end, existing.service.end, "\n" + Generator.annotation(LIST_ANNOTATION, changed))
        }
        return edits.sortedByDescending { it.start }
    }

    fun apply(original: String, edits: List<TextEdit>): String =
        edits.sortedByDescending { it.start }.fold(original) { text, edit ->
            text.replaceRange(edit.start, edit.end, edit.replacement)
        }
}
