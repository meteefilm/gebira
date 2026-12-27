import io.github.meteefilm.gebira.plugin.*
import java.io.File
fun main() {
    val root = File("verify/src/main/java")
    val pkg = "org.example.backend.hb"
    val service = "$pkg.service.lab"
    val dao = "$pkg.dao.lab"
    val ep = "$pkg.entity.lab"
    val cases = linkedSetOf<String>()
    fun save(p:String,n:String,text:String) {
        val file = File(root,p.replace('.','/')+"/$n.java")
        file.parentFile.mkdirs()
        file.writeText(text)
    }
    fun entity(n:String):Entity {
        save(ep,n,"""package $ep;
import jakarta.persistence.*;
@lombok.Getter @lombok.Setter @Entity @Table(name="T_${n.uppercase()}")
public class $n {
    @Id @Column(name="ID") private String id;
    @Column(name="TITLE") private String title;
    @Column(name="PARENT_ID") private String parentId;
    @Transient private java.util.List<Line> details;
    @Transient private String urlFile;
    @Transient private String urlThumbnail;
}
""")
        return Entity(n,ep,"T_"+n.uppercase(),listOf(Field("id","java.lang.String",true,false), Field("title","java.lang.String",false,true)),"java.lang.String")
    }
    entity("Line")
    val book = entity("Book")
    val specs = mapOf("Module" to "lab","Method" to "activate","API name" to "lab_extra",
        "Request type" to "Request","Create" to "Request record","API method" to "search","Response type" to "String",
        "Name" to "Filter","Operations" to "FIND,LIST,UPDATE","Modes" to "I,U",
        "Mode" to "A","Data type" to book.qualifiedName,"Target method" to "FIND","Target" to "details",
        "Parent key" to "id","Row type" to book.qualifiedName,"Source" to "title","Child method" to "details","Child service" to "LineService")
    fun run(n:String, e:Entity, a:String, p:String=service, original:String="package $p;\npublic class $n {\n    // keep\n}", changes:Map<String,String> = emptyMap(),ops:List<String> = listOf("CRUD")):String {
        val ctx = Context(original,n,p,"lab",original.indexOf("public class"),original.indexOf("class $n")+6+n.length,original.lastIndexOf('}'),original.indexOf(';')+1,
            Regex("import ([a-zA-Z0-9.]+);").findAll(original).map{ it.groupValues[1] }.associateBy{it.substringAfterLast('.')},emptySet(),
            if("GebiService(" in original) setOf("GebiService") else emptySet(),ops,listOf("I","U"),emptySet(),listOf(e),e.qualifiedName,
            if(a=="Child File Mapping")mapOf("details" to original.indexOf("@GebiChildren")) else emptyMap())
        val grid = FieldGrid(e.fields,listOf("Writable","Include","eq"),mapOf("Writable" to listOf("title"),"Include" to listOf("title"),"eq" to listOf("id")),{_,_->true},{})
        val text = ConfigurationPatch.apply(original,insertion(ctx,a,e,specs+changes,grid))
        check("// keep" in text)
        save(p,n,text)
        cases.add(a)
        return text
    }
    val b="BookService"
    var code=run(b,book,"CRUD Service")
    for((a,args) in listOf("Nested Record" to emptyMap(),"Custom API" to emptyMap(),"Custom Mode" to emptyMap(),
        "Before Hook" to mapOf("Method" to "beforeFind","Parameter" to "None"),
        "After Hook" to mapOf("Method" to "afterFind","Parameter" to "Row"),"List Filters" to emptyMap()))
        code=run(b,book,a,original=code,changes=args)
    run("BookDAO",book,"DAO Extension",dao)
    run("ManualService",book,"Custom Service",changes=mapOf("Include" to "Custom API","API name" to "lab_manual"))
    run("MixedService",entity("Mixed"),"Hybrid Service",changes=mapOf("API name" to "lab_mixed_search","Operations" to "FIND,UPDATE"))
    val parent=entity("Parent")
    val base=run("ParentService",parent,"CRUD Service",changes=mapOf("Operations" to "FIND"))
    save(service,"LineService","""package $service;
@io.gebira.annotation.GebiService(module="lab",entity=$ep.Line.class,generate=io.gebira.annotation.GebiService.Operation.CHILDREN,eq="parentId")
public class LineService extends GeneratedLineService {}""")
    run("ParentService",parent,"Children Mapping",original=base,changes=mapOf("Foreign key" to "parentId"),ops=listOf("FIND"))
    val doc=entity("Doc")
    val docBase=run("DocService",doc,"CRUD Service",changes=mapOf("Operations" to "FIND"))
    run("DocService",doc,"File Mapping",original=docBase,ops=listOf("FIND"))
    val batch=entity("Batch")
    val bd=run("BatchDAO",batch,"Custom DAO",dao)
    val details=run("BatchDAO",batch,"Children Query",dao,bd,mapOf("Foreign key" to "parentId","Method" to "details","Row type" to "$ep.Line"))
    run("BatchDAO",batch,"Child File Mapping",dao,details)
    check(cases.size==15)
    println(cases)
}
