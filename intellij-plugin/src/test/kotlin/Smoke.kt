import com.intellij.openapi.util.Disposer
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.search.GlobalSearchScope
import io.github.meteefilm.gebira.plugin.*
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.cli.jvm.config.addJavaSourceRoot
import org.jetbrains.kotlin.cli.jvm.config.addJvmClasspathRoot
import org.jetbrains.kotlin.config.CompilerConfiguration
import java.io.File
import java.nio.file.Files

fun readSchema(root: File, library: File? = null): Schema {
    val lifetime = Disposer.newDisposable()
    try {
        val config = CompilerConfiguration().apply {
            addJavaSourceRoot(root)
            if (library != null) addJvmClasspathRoot(library)
        }
        val env = KotlinCoreEnvironment.createForProduction(lifetime, config, EnvironmentConfigFiles.JVM_CONFIG_FILES)
        val project = env.project
        com.intellij.psi.PsiElementFinder.EP.getPoint(project)
            .unregisterExtension(org.jetbrains.kotlin.asJava.finder.JavaElementFinder::class.java)
        val entity = requireNotNull(JavaPsiFacade.getInstance(project).findClass("Probe", GlobalSearchScope.allScope(project)))
        return SchemaReader.read(entity)
    } finally {
        Disposer.dispose(lifetime)
    }
}

fun main(args: Array<String>) {
    check(insertModule("Hybrid Service", "files", "service") == "files")
    check(insertModule("Hybrid Service", null, "service") == "service")
    check(insertModule("Custom API", "files", "service") == "service")
    val root = File(args[0])
    val annotations = File(args[1])
    val jar = File(args[2])
    val source = File(root, "source").apply { mkdirs() }
    val binary = File(root, "binary").apply { mkdirs() }
    for (fixture in listOf(source, binary)) File(fixture, "Probe.java").writeText("public class Probe {}")
    for (name in listOf("GebiService", "GebiList")) {
        val relative = ANNOTATION_PACKAGE.replace('.', '/') + "/$name.java"
        File(source, relative).apply { parentFile.mkdirs(); writeText(File(annotations, relative).readText()) }
    }
    val schema = readSchema(source)
    val fromJar = readSchema(binary, jar)
    fun normalized(a: AnnotationSchema) = a.defaults.mapValues { (_,v) -> v?.map { it.removePrefix("java.lang.") } }
    check(normalized(schema.service) == normalized(fromJar.service))
    check(normalized(schema.list) == normalized(fromJar.list))
    check(schema.operations == fromJar.operations)
    check(schema.modes == fromJar.modes)
    check("CRUD" in schema.operations.values && "ALL" in schema.modes.values)
    check(schema.service.values("generate").isEmpty())
    check(schema.list.defaults.keys.containsAll(listFilters + "orderBy"))
    check(runCatching { readSchema(binary) }.isFailure)
    println("PSI source, dependency JAR and missing-dependency checks passed")

    val entity = Entity("Book", "org.example.backend.hb.entity.catalog", "BOOK",
        listOf(Field("id","java.lang.Long",true,false),Field("title","java.lang.String",false,true)),
        "java.lang.Long")
    val sample = "package test;\npublic class BookService {\n    // keep me\n    void existing() {}\n}"
    val ctx = Context(sample,"BookService","test","catalog",sample.indexOf("public"),sample.indexOf(" {"),
        sample.lastIndexOf('}'),sample.indexOf(';')+1,emptyMap(),setOf("existing"),emptySet(),emptyList(),
        emptyList(),emptySet(),listOf(entity),null,emptyMap())
    val svc = ctx.copy(annotations=setOf("GebiService"),operations=listOf("CRUD"),modes=listOf("I","U"))
    val dao = ctx.copy(annotations=setOf("Repository"),childMethods=mapOf("existing" to sample.indexOf("void")))
    val values = mapOf("Module" to "catalog","Method" to "process","API name" to "catalog_search",
        "Request type" to "Request","Create" to "Request record","API method" to "search","Response type" to "String",
        "Wrap response" to "ListRes","Name" to "Filter","Operations" to "FIND,UPDATE","Modes" to "I,U",
        "Mode" to "A","Data type" to "String","Target method" to "FIND","Parent key" to "id","Target" to "details",
        "Row type" to "String","Source" to "title","Child method" to "existing","Child service" to "ItemService")
    val compiler = javax.tools.ToolProvider.getSystemJavaCompiler()
    val tested = mutableSetOf<String>()
    check("Children Mapping" !in svc.actions)
    check("Children Mapping" !in svc.copy(operations=listOf("FIND","UPDATE")).actions)
    check(runCatching { insertion(ctx,"CRUD Service",entity,values + ("Extra class" to "Extra"),null) }.isFailure)
    for (context in listOf(ctx,svc,dao,svc.copy(operations=listOf("FIND")))) for (action in context.actions) {
        val code = ConfigurationPatch.apply(sample,insertion(context, action, entity, values, null))
        check("// keep me" in code && "void existing() {}" in code)
        val unit = object: javax.tools.SimpleJavaFileObject(java.net.URI.create("string:///BookService.java"),javax.tools.JavaFileObject.Kind.SOURCE) {
            override fun getCharContent(ignoreEncodingErrors: Boolean) = code
        }
        val errors = javax.tools.DiagnosticCollector<javax.tools.JavaFileObject>()
        (compiler.getTask(null,null,errors,listOf("-proc:none"),null,listOf(unit)) as com.sun.source.util.JavacTask).parse()
        check(errors.diagnostics.none { it.kind == javax.tools.Diagnostic.Kind.ERROR }) { "$action $code" }
        tested.add(action)
    }
    check(runCatching { insertion(svc,"Custom Mode",entity,values + ("Mode" to "U"),null) }.isFailure)
    check(runCatching { insertion(svc,"Custom API",entity,values + ("API method" to "existing"),null) }.isFailure)
    check(tested.size == 15)
    println("Parsed ${tested.size} insertion templates and checked collisions")
    val title = entity.fields.last()
    val site = RuleSite(title, 0, "", Rule(), emptyMap(), true, false)
    val added = EntityRules.edits(site, Rule("I + U", soft = "N"))
    val annotated = ConfigurationPatch.apply("String title;", added)
    check(annotated.contains("GebiRequired") && annotated.contains("Mode.I") && annotated.contains("Mode.U"))
    check(annotated.contains("GebiSoftDelete(\"N\")"))
    check(EntityRules.edits(site, Rule()).isEmpty())
    check(runCatching { EntityRules.edits(site, Rule("I", true)) }.isFailure)
    check(runCatching { EntityRules.edits(site.copy(field = entity.fields.first()), Rule(excluded = true)) }.isFailure)
    check(runCatching { EntityRules.edits(site.copy(field = title.copy(type = "int")), Rule(soft = "abc")) }.isFailure)
    val marked = site.copy(initial = Rule(excluded = true), ranges = mapOf("Exclude" to (0..11)))
    check(ConfigurationPatch.apply("@GebiExclude String title;", EntityRules.edits(marked, Rule("I")))
        .startsWith("@io.gebira.annotation.GebiRequired"))
    val grid = FieldGrid(entity.fields, listOf("eq", "like"), mapOf("eq" to listOf("id")),
        { f, k -> k != "like" || f.string }, {})
    check(!grid.isCellEditable(0, 2))
    grid.setValueAt(true, 1, 1)
    grid.setValueAt(true, 1, 2)
    check(grid.values("eq") == listOf("id", "title") && grid.values("like") == listOf("title"))
    grid.setValueAt(false, 1, 1)
    check(grid.values("eq") == listOf("id"))
    println("Field selection and entity rule checks passed")
    val options = Options(listOf("CRUD"), listOf("I","U"), "", listOf("title"), emptyList(), emptyList(), "",
        mapOf("eq" to listOf("id"), "like" to listOf("title")), "id", true)
    val readOnly = options.copy(operations = listOf("LIST"), modes = listOf("I", "U", "D", "R"))
    check(!readOnly.permanentDeletion)
    check(readOnly.copy(operations = listOf("CRUD")).permanentDeletion)
    check(readOnly.copy(operations = listOf("UPDATE"), modes = listOf("ALL")).permanentDeletion)
    check(!options.permanentDeletion)
    val generated = Generator.render(entity, options, schema)
    check(generated.size == 2)
    val service = generated.getValue(entity.path("Service"))
    check("@GebiService(" in service && "@GebiList(" in service && "import $SERVICE_ANNOTATION;" in service)
    check("extends GeneratedBookService" in service)
    check("extends GeneratedBookDAO" in generated.getValue(entity.path("DAO")))
    check(service.indexOf("eq =") > service.indexOf("@GebiList"))
    check(Generator.render(entity, options.copy(dao = false), schema).size == 1)
    check(Generator.render(entity, options.copy(operations = listOf("UPDATE")), schema).getValue(entity.path("DAO")).contains(BASE_DAO))
    check(Generator.render(entity, options.copy(operations = listOf("FIND"), filters = emptyMap()), schema)
        .getValue(entity.path("DAO")).contains("GeneratedBookDAO"))
    check(runCatching { Generator.render(entity, options.copy(operations = listOf("CRUD","FIND")), schema) }.isFailure)
    val output = File(root, "generated").apply { mkdirs() }.toPath()
    OutputFiles.create(output, generated)
    check(runCatching { OutputFiles.create(output, generated) }.isFailure)
    check(runCatching { OutputFiles.create(output, mapOf("../escape.java" to "")) }.isFailure)
    check(Files.readString(output.resolve(entity.path("Service"))) == service)

    val original = """
        @GebiService(module = "catalog", name = "old", generate = {FIND}, custom = X.class)
        // Keep business comments
        class BookService {
            void customMethod() { System.out.println("keep"); }
        }
    """.trimIndent()
    val name = original.indexOf("\"old\"")
    val generate = original.indexOf("{FIND}")
    val close = original.indexOf(')')
    val existingOptions = options.copy(name = "old", operations = listOf("FIND"), filters = emptyMap(), orderBy = "", dao = false)
    val existing = ExistingService(original, AnnotationLocation(close + 1, true,
        listOf(Attribute("name", name, name + 5, false), Attribute("generate", generate, generate + 6, false)), close),
        null, original.indexOf("class"), existingOptions)
    val target = existingOptions.copy(name = "new", operations = listOf("LIST"), filters = mapOf("like" to listOf("title")))
    val edits = ConfigurationPatch.edits(existing, target, schema)
    val preview = ConfigurationPatch.apply(original, edits)
    check("name = \"new\"" in preview && "custom = X.class" in preview && "@$LIST_ANNOTATION(" in preview)
    check(preview.substringAfter("// Keep business comments") == original.substringAfter("// Keep business comments"))
    check(ConfigurationPatch.edits(existing, existingOptions, schema).isEmpty())
    val commented = existing.copy(service = existing.service.copy(attributes = listOf(Attribute("name", name, name+5, true))))
    check(runCatching { ConfigurationPatch.edits(commented, target, schema) }.isFailure)
    println("Generation, file collision, preview/edit and comment-preservation checks passed")
}
