package io.github.meteefilm.gebira.plugin

import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.*
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.AppExecutorUtil
import java.nio.file.Path

private fun PsiModifierListOwner.mark(name: String) = getAnnotation("jakarta.persistence.$name")
private fun PsiAnnotation.valueOf(name: String) =
    (findAttributeValue(name) as? PsiLiteralExpression)?.value?.toString()

data class Source(
    val entity: Entity,
    val root: Path,
    val file: VirtualFile,
    val snapshot: String,
    val schema: Schema,
    val existing: ExistingService?,
    val sites: List<RuleSite> = emptyList(),
    val readOnlyAssembly: Boolean = false
)

abstract class GebiraAction(private val configure: Boolean, private val rules: Boolean = false) : AnAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val project = e.project
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
        val requested = if (configure) "GebiService" else "Entity"
        e.presentation.isEnabledAndVisible = project != null && file?.extension == "java" &&
            file.isInLocalFileSystem && !file.isDirectory &&
            (PsiManager.getInstance(project).findFile(file) as? PsiJavaFile)?.classes?.any { cls ->
                cls.modifierList?.annotations?.any { it.nameReferenceElement?.referenceName == requested } == true
            } == true
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        ReadAction.nonBlocking<Pair<Source?, String?>> {
            try { read(project, file) to null }
            catch (ex: IllegalArgumentException) { null to ex.message }
        }.inSmartMode(project).withDocumentsCommitted(project).expireWith(project)
            .finishOnUiThread(ModalityState.defaultModalityState()) { (input, error) ->
                if (input == null) Messages.showErrorDialog(project, error ?: "Invalid source", "Gebira")
                else if (rules) EntityDialog(project, input).show()
                else GebiraDialog(project, input).show()
            }.submit(AppExecutorUtil.getAppExecutorService())
    }

    private fun read(project: Project, file: VirtualFile): Source {
        val psi = PsiManager.getInstance(project).findFile(file) as? PsiJavaFile
            ?: throw IllegalArgumentException("Choose a Java source file.")
        val root = ProjectFileIndex.getInstance(project).getSourceRootForFile(file)
            ?: throw IllegalArgumentException("Choose a file in a Java source root.")
        require(file.parent == root.findFileByRelativePath(psi.packageName.replace('.', '/'))) { "Package and source folder differ." }
        val serviceClass = if (configure) psi.classes.singleOrNull { it.getAnnotation(SERVICE_ANNOTATION) != null } else null
        val serviceAnnotation = serviceClass?.getAnnotation(SERVICE_ANNOTATION)
        val cls = if (configure) {
            require(serviceAnnotation != null) { "Expected a class annotated with @GebiService." }
            val literal = serviceAnnotation.findAttributeValue("entity") as? PsiClassObjectAccessExpression
            val entity = (literal?.operand?.type as? PsiClassType)?.resolve()
            require(entity?.mark("Entity") != null) { "The service must reference a Jakarta @Entity class." }
            entity
        } else {
            psi.classes.singleOrNull { it.mark("Entity") != null }
                ?: throw IllegalArgumentException("Expected one Jakarta @Entity class.")
        }
        val entity = readEntity(cls)
        val schema = SchemaReader.read(cls)
        val existing = if (serviceAnnotation != null) {
            val list = serviceClass.getAnnotation(LIST_ANNOTATION)
            val values = SchemaReader.actual(serviceAnnotation, schema.service)
            val filters = SchemaReader.actual(list, schema.list)
            fun scalar(key: String) = values[key].orEmpty().singleOrNull().orEmpty()
            val writable = if (serviceAnnotation.findDeclaredAttributeValue("writable") != null) {
                values["writable"].orEmpty()
            } else {
                val omitted = values["exclude"].orEmpty() + values["inputs"].orEmpty() + values["writeOnly"].orEmpty()
                entity.fields.filter { it.writable && !it.audit && !it.sensitive && it.name !in omitted }.map { it.name }
            }
            val initial = Options(values["generate"].orEmpty(), values["modes"].orEmpty(), scalar("name"),
                writable, values["inputs"].orEmpty(), values["writeOnly"].orEmpty(),
                scalar("queries").removeSuffix(".class").let { if (it == "java.lang.Void" || it == "Void") "" else it },
                filters.filterKeys { it in listFilters }, filters["orderBy"].orEmpty().singleOrNull().orEmpty(), false)
            ExistingService(psi.text, location(serviceAnnotation), list?.let(::location), serviceClass.textRange.startOffset, initial)
        } else null
        return Source(entity, root.toNioPath(), file, psi.text, schema, existing,
            if (rules) ruleSites(cls, entity, psi.text) else emptyList(),
            serviceClass?.getAnnotation("$ANNOTATION_PACKAGE.GebiChildren") != null ||
                serviceAnnotation?.findDeclaredAttributeValue("extra") != null)
    }

    private fun location(annotation: PsiAnnotation): AnnotationLocation {
        val params = annotation.parameterList
        val attributes = params.attributes.map { pair ->
            val value = requireNotNull(pair.value)
            Attribute(pair.name ?: "value", value.textRange.startOffset, value.textRange.endOffset,
                PsiTreeUtil.findChildOfType(value, PsiComment::class.java) != null)
        }
        val close = params.text.lastIndexOf(')')
        return AnnotationLocation(annotation.textRange.endOffset, close >= 0, attributes,
            if (close >= 0) params.textRange.startOffset + close else annotation.textRange.endOffset)
    }

}

internal fun readEntity(cls: PsiClass): Entity {
    val table = cls.mark("Table")?.valueOf("name")
        ?: throw IllegalArgumentException("An explicit @Table(name = ...) is required.")
    val id = cls.fields.singleOrNull { it.mark("Id") != null || it.mark("EmbeddedId") != null }
        ?: throw IllegalArgumentException("Expected one @Id or @EmbeddedId field.")
    val fields = mutableListOf<Field>()
    fun add(f: PsiField, key: Boolean) {
        val col = f.mark("Column")
        if (col == null && !key) return
        require(col?.valueOf("name")?.matches(Regex("[A-Za-z][A-Za-z0-9_]*")) == true) { "Explicit column name needed: ${f.name}." }
        val write = !key && !f.hasModifierProperty(PsiModifier.FINAL) && f.mark("Version") == null &&
            f.mark("GeneratedValue") == null && f.getAnnotation("com.fasterxml.jackson.annotation.JsonIgnore") == null &&
            f.getAnnotation("$ANNOTATION_PACKAGE.GebiExclude") == null &&
            f.getAnnotation("$ANNOTATION_PACKAGE.GebiSoftDelete") == null &&
            col.valueOf("insertable") != "false" && col.valueOf("updatable") != "false"
        fields += Field(f.name, f.type.canonicalText, key, write)
    }
    fun persistent(f: PsiField) = !f.hasModifierProperty(PsiModifier.STATIC) &&
        !f.hasModifierProperty(PsiModifier.TRANSIENT) && f.mark("Transient") == null
    if (id.mark("EmbeddedId") != null) {
        val pk = (id.type as? PsiClassType)?.resolve()
            ?: throw IllegalArgumentException("Cannot resolve @EmbeddedId.")
        pk.fields.filter(::persistent).forEach { add(it, true) }
    } else add(id, true)
    cls.fields.filter { it != id && persistent(it) }.forEach { add(it, false) }
    require(id.type !is PsiPrimitiveType) { "Use a boxed ID type." }
    val pkg = cls.qualifiedName?.substringBeforeLast('.').orEmpty()
    return Entity(requireNotNull(cls.name), pkg, table, fields, id.type.canonicalText)
}

class GenerateServiceAction : GebiraAction(false)
class ConfigureServiceAction : GebiraAction(true)

class ConfigureEntityAction : GebiraAction(false, true)

private fun ruleSites(cls: PsiClass, entity: Entity, text: String): List<RuleSite> =
    cls.fields.mapNotNull { f ->
        val field = entity.fields.find { it.name == f.name } ?: return@mapNotNull null
        val marks = listOf("Required", "Exclude", "SoftDelete").mapNotNull { key ->
            f.getAnnotation("$ANNOTATION_PACKAGE.Gebi$key")?.let { key to it }
        }.toMap()
        val modes = marks["Required"]?.findDeclaredAttributeValue("value")?.let(SchemaReader::values).orEmpty()
        val required = when {
            "Required" !in marks -> ""
            modes.isEmpty() -> "Default"
            modes.toSet() == setOf("I","U") || modes == listOf("ALL") -> "I + U"
            else -> modes.joinToString(" + ")
        }
        val soft = marks["SoftDelete"]?.findAttributeValue("value")?.let(SchemaReader::values)?.singleOrNull()
        val start = f.modifierList?.textRange?.startOffset ?: return@mapNotNull null
        val indent = text.substring(text.lastIndexOf('\n', start - 1) + 1, start).takeWhile { it.isWhitespace() }
        val locked = marks.values.any { PsiTreeUtil.findChildOfType(it, PsiComment::class.java) != null } ||
            required !in listOf("", "Default", "I", "U", "I + U") || f.typeElement == null ||
            f.nextSibling?.text == "," || f.mark("EmbeddedId") != null
        val softAllowed = !field.key && !f.hasModifierProperty(PsiModifier.FINAL) && f.mark("Version") == null &&
            f.mark("Column")?.valueOf("updatable") != "false" &&
            field.type in listOf("java.lang.String","java.lang.Boolean","boolean","java.lang.Integer","int","java.lang.Long","long")
        RuleSite(field, start, indent, Rule(required, "Exclude" in marks, soft),
            marks.mapValues { (_, a) -> a.textRange.startOffset until a.textRange.endOffset }, softAllowed, locked)
    }