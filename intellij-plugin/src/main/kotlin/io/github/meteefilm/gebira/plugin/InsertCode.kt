package io.github.meteefilm.gebira.plugin

import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.ui.*
import com.intellij.psi.*
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import javax.swing.*
import javax.swing.event.*
import javax.lang.model.SourceVersion

fun insertModule(action: String, entityModule: String?, classModule: String): String =
    if (action == "CRUD Service" || action == "Hybrid Service") entityModule ?: classModule else classModule

data class Context(
    val text: String, val name: String, val pkg: String, val module: String,
    val top: Int, val afterName: Int?, val end: Int, val importAt: Int,
    val imports: Map<String,String>, val used: Set<String>, val annotations: Set<String>,
    val operations: List<String>, val modes: List<String>, val routes: Set<String>,
    val entities: List<Entity>, val current: String?, val childMethods: Map<String,Int>
) {
    val service get() = "GebiService" in annotations
    val actions get() = buildList {
        if (!service && "Entity" !in annotations && "Repository" !in annotations) {
            add("Custom Service")
            if (afterName != null) addAll(listOf("CRUD Service","Hybrid Service","DAO Extension","Custom DAO"))
        }
        add("Nested Record")
        if (service) {
            add("Custom API")
            if ("UPDATE" in operations || "CRUD" in operations) add("Custom Mode")
            addAll(listOf("Before Hook","After Hook"))
            if ("GebiList" !in annotations && operations.any { it in listOf("LIST","CRUD") }) add("List Filters")
            if (operations.any { it in listOf("LIST","FIND","CRUD") }) {
                if ("GebiChildren" !in annotations && operations.none { it == "CRUD" || it == "UPDATE" })
                    add("Children Mapping")
                if ("GebiFile" !in annotations) add("File Mapping")
            }
        }
        if ("Repository" in annotations || name.endsWith("DAO")) add("Children Query")
        if (childMethods.isNotEmpty()) add("Child File Mapping")
    }
}

class InsertCodeAction : AnAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.getData(CommonDataKeys.EDITOR) != null &&
            e.getData(CommonDataKeys.PSI_FILE) is PsiJavaFile
    }
    override fun actionPerformed(e: AnActionEvent) {
        val file = e.getData(CommonDataKeys.PSI_FILE) as? PsiJavaFile ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val offset = editor.caretModel.offset
        val p = file.project
        ReadAction.nonBlocking<Result<Context>> {
            try { Result.success(context(file, offset)) }
            catch (ex: IllegalArgumentException) { Result.failure(ex) }
        }.withDocumentsCommitted(p).inSmartMode(p).expireWith(p)
            .finishOnUiThread(ModalityState.defaultModalityState()) { r ->
                r.fold({ if (!editor.isDisposed) InsertDialog(editor, it).show() },
                    { Messages.showErrorDialog(p, it.message.orEmpty(), "Gebira") })
            }.submit(AppExecutorUtil.getAppExecutorService())
    }

    private fun context(file: PsiJavaFile, offset: Int): Context {
        val c = file.classes.singleOrNull { offset in it.textRange.startOffset..it.textRange.endOffset }
            ?: file.classes.singleOrNull() ?: throw IllegalArgumentException("Place the caret inside one top-level class.")
        require(!c.isInterface && !c.isEnum && !c.isRecord && c.rBrace != null && c.nameIdentifier != null &&
            file.isWritable && !file.virtualFile.path.contains("/generated-sources/")) { "Choose a writable Java source class." }
        require(PsiTreeUtil.findChildOfType(c, PsiErrorElement::class.java) == null) { "Fix syntax errors before inserting code." }
        SchemaReader.read(c)
        val service = c.getAnnotation(SERVICE_ANNOTATION)
        fun PsiAnnotation?.values(key: String) = this?.findAttributeValue(key)?.let(SchemaReader::values).orEmpty()
        val pkg = file.packageName
        val module = service.values("module").firstOrNull() ?: pkg.substringAfterLast('.')
        val current = (service?.findAttributeValue("entity") as? PsiClassObjectAccessExpression)?.operand?.type?.canonicalText
        val facade = JavaPsiFacade.getInstance(file.project)
        val candidates = mutableListOf<PsiClass>()
        current?.let { facade.findClass(it,c.resolveScope)?.let(candidates::add) }
        if (".hb." in pkg) {
            val base = pkg.substringBefore(".hb.") + ".hb.entity"
            facade.findPackage(base)?.getSubPackages(c.resolveScope)?.forEach {
                candidates.addAll(it.getClasses(c.resolveScope))
            }
        }
        val entities = candidates.distinctBy { it.qualifiedName }.filter { it.getAnnotation("jakarta.persistence.Entity") != null }
            .mapNotNull { try { readEntity(it) } catch (_: IllegalArgumentException) { null } }
            .sortedBy { it.name }.sortedBy { it.module != module }
        val methods = c.methods.toList()
        val imports = file.importList?.importStatements.orEmpty().mapNotNull { it.qualifiedName }
            .associateBy { it.substringAfterLast('.') }
        val children = methods.filter { it.getAnnotation("$ANNOTATION_PACKAGE.GebiChildren") != null &&
            it.getAnnotation("$ANNOTATION_PACKAGE.GebiFile") == null }.groupBy { it.name }
            .filterValues { it.size == 1 }.mapValues { it.value.first().modifierList.textRange.startOffset }
        return Context(file.text, c.name!!, pkg, module, c.modifierList!!.textRange.startOffset,
            if (c.extendsListTypes.isEmpty() && c.typeParameters.isEmpty()) c.nameIdentifier!!.textRange.endOffset else null,
            c.rBrace!!.textRange.startOffset, file.importList?.importStatements?.lastOrNull()?.textRange?.endOffset
                ?: file.packageStatement?.textRange?.endOffset ?: 0,
            imports, (methods.map { it.name } + c.innerClasses.mapNotNull { it.name } + c.fields.map { it.name }).toSet(),
            c.modifierList!!.annotations.mapNotNull { it.nameReferenceElement?.referenceName }.toSet(),
            service.values("generate"), service.values("modes") + methods.flatMap { it.getAnnotation("$ANNOTATION_PACKAGE.GebiMode").values("value") },
            methods.flatMap { it.getAnnotation("$ANNOTATION_PACKAGE.GebiApi").values("name") }.toSet(), entities, current, children)
    }
}

class InsertDialog(val editor: Editor, val c: Context) : DialogWrapper(editor.project) {
    private val kind = JComboBox(c.actions.toTypedArray())
    private val form = JPanel()
    private val preview = JBTextArea().apply { isEditable = false; border = JBUI.Borders.empty(10) }
    private val status = JBLabel()
    private val fields = mutableMapOf<String,() -> String>()
    private var grid: FieldGrid? = null
    private var plan = emptyList<TextEdit>()
    private val entity = JComboBox(c.entities.map { it.qualifiedName }.toTypedArray()).apply {
        selectedIndex = c.entities.indexOfFirst { it.qualifiedName == c.current || c.name == it.name+"Service" || c.name == it.name+"DAO" }
            .let { if (it < 0 && itemCount > 0) 0 else it }
    }
    private val action get() = kind.selectedItem.toString()
    private val model get() = c.entities.getOrNull(entity.selectedIndex)
    private val listener = object: DocumentListener {
        override fun insertUpdate(e: DocumentEvent) = refresh()
        override fun removeUpdate(e: DocumentEvent) = refresh()
        override fun changedUpdate(e: DocumentEvent) = refresh()
    }
    init {
        title = "Gebira · Insert Code"
        setOKButtonText("Insert Code")
        init()
        kind.addActionListener { rebuild() }
        entity.addActionListener { rebuild() }
        rebuild()
    }
    override fun createCenterPanel() = JPanel(BorderLayout(0,12)).apply {
        preferredSize = JBUI.size(1390,710)
        add(JBLabel("<html><b>${c.name}.java</b> &nbsp; · &nbsp; Current class only &nbsp; / &nbsp; No new files</html>"), BorderLayout.NORTH)
        form.layout = BoxLayout(form, BoxLayout.Y_AXIS)
        add(JSplitPane(JSplitPane.HORIZONTAL_SPLIT, JBScrollPane(form), JBScrollPane(preview)).apply {
            dividerLocation = JBUI.scale(660)
        }, BorderLayout.CENTER)
        add(status, BorderLayout.SOUTH)
    }
    private fun row(label: String, input: JComponent, h: Int = 44) {
        form.add(JPanel(BorderLayout(8,0)).apply {
            border = JBUI.Borders.empty(5,10)
            maximumSize = JBUI.size(4000,h)
            preferredSize = JBUI.size(600,h)
            if (label.isNotEmpty()) add(JBLabel(label).apply { preferredSize = JBUI.size(118,25) }, BorderLayout.WEST)
            add(input, BorderLayout.CENTER)
        })
    }
    private fun input(key: String, value: String = "") {
        val field = JBTextField(value)
        fields[key] = { field.text.trim() }
        field.document.addDocumentListener(listener)
        row(key,field)
    }
    private fun select(key: String, options: List<String>) {
        val combo = JComboBox(options.toTypedArray())
        fields[key] = { combo.selectedItem?.toString().orEmpty() }
        combo.addActionListener { refresh() }
        row(key,combo)
    }
    private fun checks(key: String, options: String, on: String = "") {
        val panel = JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT,2,0))
        val boxes = options.split(",").map { JCheckBox(it,it in on.split(",")).apply { addActionListener { refresh() }; panel.add(this) } }
        fields[key] = { boxes.filter { it.isSelected }.joinToString(",") { it.text } }
        row(key,panel)
    }
    private fun rebuild() {
        form.removeAll(); fields.clear(); grid = null
        row("Insert",kind)
        val a = action
        val e = model
        if (a in listOf("CRUD Service","Hybrid Service","DAO Extension","Custom DAO","Children Query","Nested Record","List Filters")) {
            entity.isEnabled = a != "List Filters"
            if (a == "List Filters" && model?.qualifiedName != c.current) {
                status.text = "Cannot resolve the service entity."
                preview.text = ""
                plan = emptyList()
                setOKActionEnabled(false)
                form.revalidate(); form.repaint()
                return
            }
            row("Entity",entity)
        }
        val defaultModule = insertModule(a, e?.module, c.module)
        val type = if (c.service) c.current?.takeUnless { it == "java.lang.Void" } ?: "String" else e?.qualifiedName ?: "String"
        when(a) {
            "CRUD Service","Hybrid Service" -> {
                input("Module", defaultModule)
                checks("Operations","FIND,LIST,UPDATE",if(a=="CRUD Service") "FIND,LIST,UPDATE" else "FIND,UPDATE")
                checks("Modes","I,U,D,R","I,U")
                checks("Confirm","Allow permanent deletion (R)")
                input("DTO prefix"); input("View"); input("Read request"); input("Find request"); input("List request"); input("Extra class"); input("Queries")
            }
            "Custom Service" -> { input("Module",c.module); input("DAO type"); checks("Include","Custom API","Custom API") }
            "Nested Record" -> { input("Name","Request"); input("Extra fields"); row("",JBLabel("Extra fields: Type name, Type name")) }
            "Custom Mode" -> { input("Method","activate"); input("Mode","A"); input("Description"); input("Data type",type)
                checks("Parameters","Actor"); input("Required"); input("Example") }
            "Before Hook","After Hook" -> {
                input("Method",if(a=="Before Hook") "beforeFind" else "afterFind")
                input("Target method",c.routes.firstOrNull() ?: "FIND")
                if(a=="Before Hook") input("Target mode")
                select("Parameter",if(a=="Before Hook") listOf("None","Data","Entity + Data") else listOf("Row","List"))
                input("Row type",type); if(a=="Before Hook") input("Data type")
            }
            "Children Query","Children Mapping" -> {
                if(a=="Children Query") { input("Method","details"); input("Row type"); input("Foreign key") } else { input("Child service"); input("Foreign key") }
                input("Target","details"); input("Parent key",e?.fields?.firstOrNull { it.key }?.name.orEmpty())
            }
            "File Mapping","Child File Mapping" -> {
                if(a=="Child File Mapping") select("Child method",c.childMethods.keys.toList())
                input("Source"); input("URL"); input("Path"); input("Doc type")
                checks("Options","Thumbnail","Thumbnail")
            }
            "List Filters" -> select("Order by",listOf("") + e?.fields.orEmpty().map { it.name })
        }
        if (a in listOf("Custom API","Hybrid Service","Custom Service")) {
            input("API method","search")
            input("API name",defaultModule+"_"+c.name.removeSuffix("Service").lowercase()+"_search")
            input("Summary"); input("Request type","Request"); input("Response type","String"); select("Wrap response",listOf("None","List","ListRes","FindRes"))
            checks("Create","Request record","Request record")
        }
        if (e != null && a in listOf("CRUD Service","Hybrid Service","Nested Record","List Filters")) {
            val cols = when(a) { "List Filters" -> listFilters; "Nested Record" -> listOf("Include"); else -> listOf("Writable") }
            val defaults = e.fields.filter { it.writable && !it.audit && !it.sensitive }.map { it.name }
            grid = FieldGrid(e.fields,cols,mapOf("Writable" to defaults),{ f,k ->
                !f.sensitive && (k!="Writable" || f.name in defaults) && (k!="like" || f.string)
            },::refresh)
            row("",grid!!.pane(),230)
        }
        form.revalidate(); form.repaint(); refresh()
    }

    private fun refresh() {
        plan = emptyList()
        setOKActionEnabled(false)
        try {
            plan = insertion(c,action,model,fields.mapValues { it.value() },grid)
            val result = ConfigurationPatch.apply(c.text,plan)
            preview.text = result
            preview.caretPosition = result.indexOf("// TODO", c.end.coerceAtMost(result.length)).coerceAtLeast(0)
            status.text = "Review the Java preview and verify project types before inserting."
            setOKActionEnabled(true)
        } catch(ex: IllegalArgumentException) {
            status.text = ex.message.orEmpty()
            preview.text = ""
        }
    }
    override fun doOKAction() {
        val project = editor.project ?: return
        val doc = editor.document
        if (plan.isEmpty() || editor.isDisposed || !doc.isWritable || doc.text != c.text) {
            setErrorText("Source changed or read only. Reopen Gebira.")
            return
        }
        val result = ConfigurationPatch.apply(c.text,plan)
        val parsed = PsiFileFactory.getInstance(project).createFileFromText(c.name+".java",com.intellij.lang.java.JavaLanguage.INSTANCE,result)
        val error = PsiTreeUtil.findChildOfType(parsed,PsiErrorElement::class.java)
        if (error != null) { setErrorText(error.errorDescription); return }
        WriteCommandAction.runWriteCommandAction(project) {
            for (edit in plan) doc.insertString(edit.start,edit.replacement)
            val pos = result.indexOf("// TODO",c.end).takeIf { it >= 0 } ?: c.top
            editor.caretModel.moveToOffset(pos)
            editor.scrollingModel.scrollToCaret(com.intellij.openapi.editor.ScrollType.CENTER)
        }
        super.doOKAction()
    }
}

fun insertion(c: Context, a: String, entity: Entity?, fields: Map<String,String>, grid: FieldGrid?): List<TextEdit> {
    val edits = mutableListOf<TextEdit>()
    val imports = linkedSetOf<String>()
    fun v(key: String) = fields[key].orEmpty()
    fun id(s: String): String {
        require(SourceVersion.isIdentifier(s) && !SourceVersion.isKeyword(s)) { "Enter a Java identifier: $s" }
        return s
    }
    fun fresh(s: String): String {
        require(id(s) !in c.used && s != c.name) { "$s already exists. Choose a different name." }
        return s
    }
    fun type(s: String): String {
        if(s in listOf("int","long","double","short","char","boolean","byte","float")) return s
        require(SourceVersion.isName(s)) { "Enter a Java type or qualified class name: $s" }
        val simple = s.substringAfterLast('.')
        if (simple == s || s.substringBeforeLast('.') == "java.lang" && simple !in c.imports || s.substringBeforeLast('.') == c.pkg || c.imports[simple] == s) return simple
        if (simple in c.imports || simple == c.name || simple in c.used || imports.any { it.endsWith(".$simple") && it != s }) return s
        imports.add(s)
        return simple
    }
    fun ann(name: String) = "@" + type("$ANNOTATION_PACKAGE.Gebi$name")
    fun insert(pos: Int, text: String) { edits.add(TextEdit(pos,pos,text)) }
    fun member(code: String) = insert(c.end,"\n" + code.prependIndent("    ") + "\n")
    fun base(name: String) = insert(requireNotNull(c.afterName)," extends $name")
    fun q(s: String) = Generator.quote(s)
    fun array(names: List<String>) = names.joinToString(", ","{","}") { q(id(it)) }
    fun names(key: String) = v(key).split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    fun attr(key: String, name: String) = if(v(key).isEmpty()) "" else ", $name = "+q(v(key))
    fun arr(key: String, name: String) = if(names(key).isEmpty()) "" else ", $name = "+array(names(key))
    val module = fields["Module"] ?: c.module
    require(a in c.actions) { "Unsupported action in this class." }
    require(fields.values.none { value -> value.any { it.isISOControl() } }) { "Use single-line values." }
    val todo = "// TODO Implement business logic\n    throw new UnsupportedOperationException();"
    fun api() {
        val route = v("API name")
        require(route.matches(Regex("[a-z][a-z0-9]*_[a-z0-9_]+")) && route.startsWith(module+"_") && route !in c.routes) { "Use a unique API name starting with ${module}_." }
        val request = v("Request type")
        val record = if(v("Create").isNotBlank()) "public record ${fresh(request)}() {}\n\n" else ""
        val method = fresh(v("API method"))
        val response = type(v("Response type"))
        val output = when(v("Wrap response")) {
            "List" -> type("java.util.List")+"<$response>"
            "ListRes", "FindRes" -> type("io.gebira.web."+v("Wrap response"))+"<$response>"
            else -> response
        }
        member(record+ann("Api")+"(name = "+q(route)+attr("Summary","summary")+")\npublic "+
            output+" $method("+type(request)+" request) {\n    $todo\n}")
    }
    fun model() = requireNotNull(entity) { "Select a mapped JPA entity in the backend.hb.entity package." }
    when(a) {
        "Custom Service","CRUD Service","Hybrid Service" -> {
            require(module.matches(Regex("[a-z][a-z0-9]*"))) { "Enter a lowercase module." }
            var args = "module = "+q(module)
            if(a!="Custom Service") {
                val e = model()
                val ops = names("Operations")
                require("R" !in names("Modes") || "UPDATE" !in ops || v("Confirm") != "") { "Confirm permanent deletion before enabling R." }
                require("UPDATE" !in ops || v("Extra class").isBlank()) { "Extra class requires read-only operations." }
                require(ops.isNotEmpty()) { "Select at least one operation." }
                val service = type(SERVICE_ANNOTATION)
                args += ",\n    entity = "+type(e.qualifiedName)+".class,\n    generate = "+
                    (if(ops.size==3) listOf("CRUD") else ops).joinToString(", ","{","}") { "$service.Operation.$it" }
                if("UPDATE" in ops) {
                    require(names("Modes").isNotEmpty()) { "Choose update modes." }
                    args += ",\n    modes = "+names("Modes").joinToString(", ","{","}") { "$service.Mode.$it" }
                    args += ",\n    writable = "+array(grid?.values("Writable").orEmpty())
                }
                if(v("DTO prefix").isNotBlank()) args += ", dtoPrefix = "+q(id(v("DTO prefix")))
                for ((key,attr) in mapOf("View" to "view","Read request" to "readRequest","List request" to "listRequest","Find request" to "findRequest","Extra class" to "extra","Queries" to "queries"))
                    if(v(key).isNotEmpty()) args += ",\n    $attr = "+type(v(key))+".class"
                base("Generated${e.name}Service")
            } else if(v("DAO type").isNotEmpty()) {
                val dao = type(v("DAO type"))
                fresh("dao")
                require(c.name !in c.used) { "Existing constructor. Add DAO injection manually." }
                member("private final $dao dao;\n\npublic ${c.name}($dao dao) {\n    this.dao = dao;\n}")
            }
            insert(c.top,ann("Service")+"($args)\n")
            if(a=="Hybrid Service" || v("Include").isNotEmpty()) api()
        }
        "DAO Extension","Custom DAO" -> {
            val e = model()
            if("Repository" !in c.annotations) insert(c.top,"@"+type("org.springframework.stereotype.Repository")+"\n")
            if(a=="DAO Extension") base("Generated${e.name}DAO") else {
                require(c.name !in c.used) { "Existing constructor. Review DAO initialization." }
                val t = type(e.qualifiedName)
                base(type(BASE_DAO)+"<$t, "+type(e.idType)+">")
                member("public ${c.name}() { super($t.class); }")
            }
        }
        "Nested Record" -> {
            val props = entity?.fields.orEmpty().filter { it.name in grid?.values("Include").orEmpty() }.map { it.type to it.name } +
                names("Extra fields").map { it.substringBeforeLast(' ') to it.substringAfterLast(' ') }
            require(props.distinctBy { it.second }.size == props.size) { "Duplicate record component." }
            member("public record "+fresh(v("Name"))+props.joinToString(", ","(",") {}") { type(it.first)+" "+id(it.second) })
        }
        "Custom API" -> api()
        "Custom Mode" -> {
            val code = id(v("Mode"))
            require(code !in c.modes && !("ALL" in c.modes && code in listOf("I","U","D","R"))) { "Mode already registered." }
            val params = type(v("Data type"))+" data"+if(v("Parameters").isEmpty()) "" else ", String actor"
            member(ann("Mode")+"(value = "+q(code)+attr("Description","description")+arr("Required","required")+attr("Example","example")+
                ")\nprotected void "+fresh(v("Method"))+"($params) {\n    $todo\n}")
        }
        "Before Hook","After Hook" -> {
            val targets = listOf("Target method","Target mode").filter { names(it).isNotEmpty() }
            require(targets.isNotEmpty()) { "Select a target method or mode." }
            val args = targets.joinToString(", ") { it.substringAfter(' ')+" = "+array(names(it)) }
            val row by lazy { type(v("Row type")) }
            val parameter = when(v("Parameter")) {
                "None" -> ""
                "Data" -> type(v("Data type"))+" data"
                "Entity + Data" -> "$row row, "+type(v("Data type"))+" data"
                "List" -> type("java.util.List")+"<$row> rows"
                else -> "$row row"
            }
            val result = if(v("Parameter")=="Row") row else "void"
            val body = if(result=="void") "// TODO Implement hook" else "// TODO Transform row\n    return row;"
            member(ann(a.substringBefore(' '))+"($args)\nprotected $result "+fresh(v("Method"))+"($parameter) {\n    $body\n}")
        }
        "Children Query","Children Mapping" -> {
            require(a != "Children Query" || names("Parent key").isNotEmpty()) { "Choose a parent key." }
            val args = "target = "+q(id(v("Target")))+arr("Parent key","parentKey")
            if(a=="Children Query") {
                val list = type("java.util.List")
                member(ann("Children")+"(parent = "+type(model().qualifiedName)+".class, $args"+arr("Foreign key","foreignKey")+")\npublic $list<"+type(v("Row type"))+"> "+
                    fresh(v("Method"))+"($list<"+type("io.gebira.dao.BatchKey")+"> keys) {\n    $todo\n}")
            } else insert(c.top,ann("Children")+"(service = "+type(v("Child service"))+".class, $args"+arr("Foreign key","foreignKey")+")\n")
        }
        "File Mapping","Child File Mapping" -> {
            require(names("Source").isNotEmpty()) { "Choose at least one source property." }
            val pos = c.childMethods[v("Child method")] ?: c.top
            insert(pos,ann("File")+"(source = "+array(names("Source"))+arr("URL","url")+attr("Doc type","docType")+attr("Path","path")+
                (if(v("Options").isEmpty()) ", thumbnail = false" else "")+")\n"+if(pos==c.top) "" else "    ")
        }
        "List Filters" -> {
            val args = listFilters.mapNotNull { k -> grid?.values(k)?.takeIf { it.isNotEmpty() }?.let { "$k = "+array(it) } }.toMutableList()
            if(v("Order by").isNotBlank()) args.add("orderBy = "+q(v("Order by")))
            insert(c.top,ann("List")+args.joinToString(", ","(",")\n"))
        }
    }
    if(imports.isNotEmpty()) insert(c.importAt,imports.sorted().joinToString("\n","\n","\n") { "import $it;" })
    return edits.sortedByDescending { it.start }
}
