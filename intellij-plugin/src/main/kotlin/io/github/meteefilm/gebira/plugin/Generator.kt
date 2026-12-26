package io.github.meteefilm.gebira.plugin

const val ANNOTATION_PACKAGE = "io.github.meteefilm.gebira.annotation"
const val SERVICE_ANNOTATION = "$ANNOTATION_PACKAGE.GebiService"
const val LIST_ANNOTATION = "$ANNOTATION_PACKAGE.GebiList"
const val BASE_DAO = "io.github.meteefilm.gebira.dao.BaseDAO"

val listFilters = listOf("eq", "like", "gt", "ge", "lt", "le", "between", "in", "isNull")
val serviceOptions = listOf("generate", "modes", "name", "writable", "inputs", "writeOnly", "queries")

data class Field(val name: String, val type: String, val key: Boolean, val writable: Boolean) {
    val string get() = type == "java.lang.String" || type == "String"
    val audit get() = name in setOf("createDt", "createBy", "updateDt", "updateBy")
    val sensitive get() = Regex("password|passwd|secret|token|otp|privatekey", RegexOption.IGNORE_CASE).containsMatchIn(name)
}

data class Entity(val name: String, val pkg: String, val table: String, val fields: List<Field>, val idType: String) {
    val module = pkg.substringAfterLast('.')
    val root = pkg.substringBeforeLast(".entity.")
    val dao = "$root.dao.$module"
    val service = "$root.service.$module"
    val qualifiedName = "$pkg.$name"
    fun path(kind: String) = (if (kind == "DAO") dao else service).replace('.', '/') + "/$name$kind.java"

    fun validate() {
        require(pkg.matches(Regex("""(?:[A-Za-z_$][A-Za-z0-9_$]*\.)+backend\.hb\.entity\.[A-Za-z_$][A-Za-z0-9_$]*"""))) {
            "Expected a package ending in backend.hb.entity.<module>."
        }
        require(fields.any { it.key }) { "Missing @Id or @EmbeddedId." }
    }
}

data class AnnotationSchema(
    val name: String,
    val defaults: Map<String, List<String>?>,
    val enums: Map<String, EnumSpec>
) {
    fun values(key: String) = defaults[key].orEmpty()
    fun scalar(key: String) = values(key).singleOrNull().orEmpty()
}

data class EnumSpec(val type: String, val values: List<String>)

data class Schema(val service: AnnotationSchema, val list: AnnotationSchema) {
    val operations get() = requireNotNull(service.enums["generate"])
    val modes get() = requireNotNull(service.enums["modes"])
}

data class Options(
    val operations: List<String>,
    val modes: List<String>,
    val name: String,
    val writable: List<String>,
    val inputs: List<String>,
    val writeOnly: List<String>,
    val queries: String,
    val filters: Map<String, List<String>>,
    val orderBy: String,
    val dao: Boolean
) {
    val findOrList get() = operations.any { it in listOf("CRUD", "FIND", "LIST") }
    val list get() = operations.any { it in listOf("CRUD", "LIST") }
    val update get() = operations.any { it in listOf("CRUD", "UPDATE") }
    val permanentDeletion get() = update && modes.any { it in listOf("R", "ALL") }
}

object Generator {
    private fun quote(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    private fun strings(values: List<String>) = values.joinToString(", ", "{", "}") { quote(it) }
    private fun enums(values: List<String>, spec: EnumSpec) = values.joinToString(", ", "{", "}") { "${spec.type}.$it" }

    fun validate(e: Entity, o: Options, s: Schema, existing: Boolean = false) {
        e.validate()
        require(o.operations.isNotEmpty() || existing) { "Select an operation for the new service." }
        require(s.operations.values.containsAll(o.operations)) { "Unsupported operation." }
        require("CRUD" !in o.operations || o.operations.size == 1) { "CRUD already includes FIND, LIST and UPDATE." }
        require(existing || "CHILDREN" !in o.operations) { "CHILDREN requires a separate foreign-key mapping." }
        require(s.modes.values.containsAll(o.modes)) { "Unsupported update mode." }
        require(!o.update || o.modes.isNotEmpty()) { "Choose one or more update modes." }
        require("ALL" !in o.modes || o.modes.size == 1) { "ALL already includes every standard mode." }
        require(existing || o.name.isEmpty() || o.name.matches(Regex("[A-Za-z][A-Za-z0-9_]*"))) { "API name must be an identifier." }
        require(o.queries.isEmpty() || o.queries.removeSuffix(".class").matches(Regex("""[A-Za-z_$][A-Za-z0-9_$]*(\.[A-Za-z_$][A-Za-z0-9_$]*)*"""))) {
            "Queries must be a Java class name."
        }
        if (!existing) {
            require((o.writable + o.inputs).distinct().size == o.writable.size + o.inputs.size) { "Writable and extra inputs must be unique." }
            require(o.writeOnly.distinct().size == o.writeOnly.size && o.inputs.containsAll(o.writeOnly)) { "Write-only properties must be extra inputs." }
            require(o.writable.all { f -> e.fields.any { it.name == f && it.writable && !it.audit && !it.sensitive } }) { "Invalid writable field." }
            require(!o.findOrList || e.fields.none { it.sensitive }) { "Review sensitive entity properties before exposing read operations." }
            require(!o.queries.isNotEmpty() || !o.dao) { "Use a custom DAO when supplying a queries class." }
        }
        require(o.filters.keys.all { it in listFilters && it in s.list.defaults }) { "Unsupported list filter." }
        if (!existing) {
            require(o.filters.values.flatten().all { f -> e.fields.any { it.name == f && !it.sensitive } }) { "Invalid filter field." }
            require(o.filters["like"].orEmpty().all { f -> e.fields.any { it.name == f && it.string } }) { "LIKE requires String fields." }
            require(o.orderBy.isEmpty() || e.fields.any { it.name == o.orderBy }) { "Unknown order field." }
        }
    }

    fun serviceValues(o: Options, s: Schema): Map<String, String> = linkedMapOf(
        "generate" to enums(o.operations, s.operations),
        "modes" to enums(o.modes, s.modes),
        "name" to quote(o.name),
        "writable" to strings(o.writable),
        "inputs" to strings(o.inputs),
        "writeOnly" to strings(o.writeOnly),
        "queries" to (o.queries.ifEmpty { "java.lang.Void" }.removeSuffix(".class") + ".class")
    ).filterKeys { it in s.service.defaults }

    fun listValues(o: Options, s: Schema): Map<String, String> =
        (listFilters.associateWith { strings(o.filters[it].orEmpty()) } + ("orderBy" to quote(o.orderBy)))
            .filterKeys { it in s.list.defaults }

    fun annotation(name: String, values: Map<String, String>) =
        "@$name(" + values.entries.joinToString(",\n        ", "\n        ", "\n") { (key,value) -> "$key = $value" } + ")"

    fun render(e: Entity, o: Options, s: Schema): Map<String, String> {
        validate(e, o, s)
        val values = linkedMapOf("module" to quote(e.module), "entity" to "${e.name}.class")
        val common = serviceValues(o, s)
        values["generate"] = requireNotNull(common["generate"])
        for ((key,value) in common) {
            if (key == "generate" || key == "modes" && !o.update) continue
            if (key == "modes" || key == "writable" && o.update || value !in listOf("\"\"", "{}", "java.lang.Void.class")) values[key] = value
        }
        val required = s.service.defaults.filterValues { it == null }.keys - values.keys
        require(required.isEmpty()) { "Missing annotation attributes: $required" }
        val configuredList = if (o.list) listValues(o, s).filterValues { it !in listOf("{}", "\"\"") } else emptyMap()
        val needsList = configuredList.isNotEmpty()
        val serviceCode = buildString {
            appendLine("package ${e.service};")
            appendLine()
            appendLine("import ${e.pkg}.${e.name};")
            appendLine("import $SERVICE_ANNOTATION;")
            if (needsList) appendLine("import $LIST_ANNOTATION;")
            appendLine()
            appendLine(annotation("GebiService", values))
            if (needsList) appendLine(annotation("GebiList", configuredList))
            appendLine("public class ${e.name}Service extends Generated${e.name}Service {}")
        }
        val result = linkedMapOf(e.path("Service") to serviceCode)
        if (o.dao) {
            // A list/finder projection uses the processor's generated DAO. For other
            // operations BaseDAO is sufficient, and the developer owns any custom queries.
            val generated = o.findOrList
            val daoCode = buildString {
                appendLine("package ${e.dao};")
                appendLine()
                appendLine("import org.springframework.stereotype.Repository;")
                if (!generated) {
                    appendLine("import $BASE_DAO;")
                    appendLine("import ${e.qualifiedName};")
                }
                appendLine()
                appendLine("@Repository")
                if (generated) appendLine("public class ${e.name}DAO extends Generated${e.name}DAO {}")
                else {
                    appendLine("public class ${e.name}DAO extends BaseDAO<${e.name}, ${e.idType}> {")
                    appendLine("    public ${e.name}DAO() { super(${e.name}.class); }")
                    appendLine("}")
                }
            }
            result[e.path("DAO")] = daoCode
        }
        return result
    }
}
