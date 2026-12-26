package io.github.meteefilm.gebira.processor;

import io.github.meteefilm.gebira.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
import javax.lang.model.util.ElementFilter;

/** CRUD over a handwritten query and a read-only projection. No table or module-specific cases. */
final class ProjectionGenerator {
    private final ProcessingEnvironment env;
    private final Map<String, String> vars = new LinkedHashMap<>();

    ProjectionGenerator(ProcessingEnvironment env) { this.env = env; }

    private static String cap(String name) {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static boolean has(Element field, String annotation) {
        return field.getAnnotationMirrors().stream()
                .anyMatch(a -> a.getAnnotationType().toString().equals("jakarta.persistence." + annotation));
    }

    private static Map<String, VariableElement> fields(TypeElement type) {
        var result = new LinkedHashMap<String, VariableElement>();
        for (var f : ElementFilter.fieldsIn(type.getEnclosedElements())) {
            if (!f.getModifiers().contains(Modifier.STATIC) && !has(f, "Transient"))
                result.put(f.getSimpleName().toString(), f);
        }
        return result;
    }

    private static String type(Map<String, VariableElement> fields, String name) {
        var field = fields.get(name);
        if (field == null) throw new IllegalArgumentException("Unknown persistent property " + name);
        return ModeFields.javaType(field);
    }

    private String render(String name) throws IOException {
        try (var stream = getClass().getResourceAsStream("/META-INF/gebira/templates/" + name + ".java.tpl")) {
            if (stream == null) throw new IOException("Missing template " + name);
            String value = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            for (var e : vars.entrySet()) value = value.replace("{{" + e.getKey() + "}}", e.getValue());
            return value;
        }
    }

    private void write(String name, String source, TypeElement service, TypeElement entity) throws IOException {
        try (var out = env.getFiler().createSourceFile(name, service, entity).openWriter()) {
            out.write(source);
        }
    }

    String generate(TypeElement service, TypeElement entity, TypeElement dao, TypeElement view, GebiService api, String route)
            throws IOException {
        String prefix = api.dtoPrefix();
        if (prefix.isEmpty()) {
            prefix = entity.getSimpleName().toString();
            if (prefix.startsWith(cap(api.module())) && prefix.length() > api.module().length()
                    && Character.isUpperCase(prefix.charAt(api.module().length())))
                prefix = prefix.substring(api.module().length());
        }
        if (!SourceVersion.isIdentifier(prefix) || SourceVersion.isKeyword(prefix))
            throw new IllegalArgumentException("A projection requires a valid dtoPrefix");
        var ops = CrudOptions.operations(api);
        RouteHooks.placeholders(vars, service, "FIND");
        RouteHooks.placeholders(vars, service, "LIST");
        if (ops.contains(GebiService.Operation.CHILDREN)
                || service.getAnnotation(GebiChildren.class) != null)
            throw new IllegalArgumentException("Use custom filters and child loaders on the projection DAO");
        String servicePackage = env.getElementUtils().getPackageOf(service).getQualifiedName().toString();
        String consumer = Packages.base(env, service, entity);
        ListOptions filters = new ListOptions(service, api);
        String dto = consumer + ".service.rest.bean.internal." + api.module();
        var props = fields(entity);
        var ids = props.values().stream().filter(f -> has(f, "Id") || has(f, "EmbeddedId")).toList();
        if (ids.size() != 1) throw new IllegalArgumentException("Expected one @Id or @EmbeddedId");
        var id = ids.getFirst();
        vars.put("dtoPackage", dto);
        vars.put("servicePackage", servicePackage);
        vars.put("prefix", prefix);
        vars.put("module", api.module());
        vars.put("route", route);
        vars.put("idType", ModeFields.javaType(id));
        vars.put("entity", entity.getSimpleName().toString());
        vars.put("entityType", entity.getQualifiedName().toString());
        String daoPackage = dao == null ? consumer + ".backend.hb.dao." + api.module()
                : env.getElementUtils().getPackageOf(dao).getQualifiedName().toString();
        String daoName = dao == null ? entity.getSimpleName() + "DAO" : dao.getSimpleName().toString();
        String daoType = daoPackage + "." + daoName;
        vars.put("dao", daoName);
        vars.put("daoType", daoType);
        vars.put("daoPackage", daoPackage);
        vars.put("daoName", dao == null ? daoName : "Generated" + entity.getSimpleName() + "DAO");
        vars.put("daoDeclaration", dao == null ? "@org.springframework.stereotype.Repository\npublic class" : "public abstract class");
        vars.put("constructorAccess", dao == null ? "public" : "protected");
        vars.put("view", view.getQualifiedName().toString());
        vars.put("daoInjection", MasterGenerator.daoInjection(service, vars.get("entity"), vars.get("dao")));
        var files = service.getAnnotation(GebiFile.class);
        boolean reading = ops.contains(GebiService.Operation.FIND) || ops.contains(GebiService.Operation.LIST);
        if (files != null && !reading) throw new IllegalArgumentException("@GebiFile requires FIND or LIST");
        vars.put("fileInjection", files == null ? "" : """
                    @org.springframework.beans.factory.annotation.Autowired
                    private io.github.meteefilm.gebira.attachment.FileUrlResolver urls;

                """);
        String fileMapping = files == null ? "" : new ChildrenGenerator(env).fileMapping(view, files, false);
        vars.put("fileMapping", files == null ? "" : "        for (var row : result.getDataList()) {\n"
                + fileMapping + "        }\n");
        vars.put("findFileMapping", fileMapping);
        String queryOwner = daoType;
        var keys = has(id, "EmbeddedId") ? fields((TypeElement) env.getTypeUtils().asElement(id.asType()))
                : Map.of(id.getSimpleName().toString(), id);
        // A handwritten DAO can still inherit its SQL from the generated base, even without filters.
        String generatedBase = "Generated" + entity.getSimpleName() + "DAO";
        boolean inheritsSearch = dao != null && (dao.getSuperclass().toString().equals(generatedBase)
                || dao.getSuperclass().toString().equals(daoPackage + "." + generatedBase));
        boolean generatedSearch = filters.present() || (dao == null || inheritsSearch) && reading;
        if (generatedSearch) {
            if (!reading || !view.equals(entity)) throw new IllegalArgumentException("Generated search requires entity results");
            if (has(id, "EmbeddedId") && (has(id, "AttributeOverride") || has(id, "AttributeOverrides")
                    || has(entity, "AttributeOverride") || has(entity, "AttributeOverrides")))
                throw new IllegalArgumentException("Use a custom search for @EmbeddedId with @AttributeOverride(s)");
            queryOwner = generateSearch(service, entity, api, filters, keys);
        } else if (dao == null) {
            write(daoType, render("ProjectionWriteDAO"), service, entity);
        }

        boolean customRows = ElementFilter.methodsIn(service.getEnclosedElements()).stream()
                .anyMatch(m -> m.getSimpleName().contentEquals("queryRows") && m.getParameters().size() == 2);
        // Explicit request adapters and custom joins retain their own scope and read mapping.
        boolean directFind = ops.contains(GebiService.Operation.FIND) && generatedSearch && !customRows
                && !specified(service, "findRequest") && !specified(service, "readRequest");
        boolean queryFind = ops.contains(GebiService.Operation.FIND) && !directFind;
        boolean needsQuery = queryFind || ops.contains(GebiService.Operation.LIST);
        vars.put("queryImport", needsQuery ? "import " + queryOwner + "." + prefix + "Query;\n" : "");
        if (needsQuery) vars.put("queryRows", queryRows(customRows, keys, queryFind));
        vars.put("findDto", "");
        var reads = new StringBuilder();
        if (needsQuery) reads.append(render("ProjectionRead"));
        var attributes = new MasterGenerator(env);
        var shared = attributes.classAttribute(service, "readRequest");
        if (!reading && specified(service, "readRequest")) throw new IllegalArgumentException("readRequest requires FIND or LIST");
        for (var op : List.of(GebiService.Operation.FIND, GebiService.Operation.LIST)) {
            String method = op.name().toLowerCase(Locale.ROOT);
            var adapter = attributes.classAttribute(service, method + "Request");
            boolean custom = !adapter.getQualifiedName().contentEquals("java.lang.Void");
            if (!ops.contains(op)) {
                if (custom) throw new IllegalArgumentException(method + "Request requires " + op);
                continue;
            }
            if (!custom && !shared.getQualifiedName().contentEquals("java.lang.Void")) {
                adapter = shared;
                custom = true;
            }
            boolean find = op == GebiService.Operation.FIND;
            // Custom DAOs may adapt the generated PK into their scoped query without exposing LIST fields.
            boolean adaptKey = find && !custom && !directFind && ElementFilter.methodsIn(service.getEnclosedElements())
                    .stream().anyMatch(m -> m.getSimpleName().contentEquals("findQuery") && m.getParameters().size() == 1);
            if (find && (directFind || adaptKey)) {
                reads.append(primaryKeyFind(keys, has(id, "EmbeddedId"), adaptKey));
                continue;
            }
            String hook = find ? "Find" : "List";
            reads.append("""
                        @GebiApi(module = "%s", name = "%s_%s", summary = "%s")
                        public %s<%s> %s(%s request) {
                            io.github.meteefilm.gebira.security.AuthContext.requireAccess("%s_%s");
                            if (request == null) throw new RestBadRequestException();
                %s            return %sreadRows(%s, %s)%s%s;
                        }

                    """.formatted(api.module(), route, method, find ? "Find one" : "List results",
                            find ? "FindRes" : "ListRes", view, method, custom ? adapter : prefix + "Query", route, method,
                            vars.get("before" + hook), vars.get("open" + hook),
                            custom ? "request.query()" : "request", find, find ? ".first()" : "", vars.get("close" + hook)));
        }
        vars.put("reads", reads.toString());
        vars.put("writes", "");
        vars.put("writeDto", "");
        if (ops.contains(GebiService.Operation.UPDATE)) {
            configureWrites(service, props, id, api);
            vars.put("writes", render("ProjectionUpdate"));
        }
        String base = servicePackage + ".Generated" + entity.getSimpleName() + "Service";
        write(dto + "." + prefix + "Crud", render("ProjectionDto"), service, entity);
        write(base, render("ProjectionService"), service, entity);
        return base;
    }

    /** Reuse simple Jakarta String constraints for generated JSON input, before DAO access. */
    private String pattern(VariableElement field) {
        for (var annotation : field.getAnnotationMirrors()) {
            if (!annotation.getAnnotationType().toString().equals("jakarta.validation.constraints.Pattern")) continue;
            if (!ModeFields.javaType(field).equals("java.lang.String"))
                throw new IllegalArgumentException("@Pattern requires String: " + field.getSimpleName());
            String regex = null;
            for (var entry : annotation.getElementValues().entrySet()) {
                var name = entry.getKey().getSimpleName().toString();
                if (name.equals("regexp")) regex = (String) entry.getValue().getValue();
                if (name.equals("flags") || name.equals("groups"))
                    throw new IllegalArgumentException("Generated input requires an ungrouped @Pattern without flags");
            }
            java.util.regex.Pattern.compile(regex);
            return env.getElementUtils().getConstantExpression(regex);
        }
        return null;
    }

    private String primaryKeyFind(Map<String, VariableElement> keys, boolean embedded, boolean adaptKey) throws IOException {
        String prefix = vars.get("prefix");
        var data = new StringJoiner(",\n            ");
        var checks = new StringJoiner(" || ");
        var values = new StringJoiner(", ");
        if (keys.isEmpty()) throw new IllegalArgumentException("FIND requires a primary key");
        keys.forEach((name, field) -> {
            String type = ModeFields.javaType(field);
            if (field.asType().getKind().isPrimitive())
                throw new IllegalArgumentException("FIND requires nullable request key types");
            String regex = pattern(field);
            data.add("@Schema(requiredMode = Schema.RequiredMode.REQUIRED"
                    + (regex == null ? "" : ", pattern = " + regex) + ") " + type + " " + name);
            checks.add(missing("f", name, type));
            if (regex != null) checks.add("!f." + name + "().matches(" + regex + ")");
            values.add("f." + name + "()");
        });
        vars.put("findDto", """
                    public record %1$sFindReq(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) %1$sFindData data) {}
                    public record %1$sFindData(
                            %2$s) {}
                """.formatted(prefix, data));
        vars.put("missingFindKey", checks.toString());
        vars.put("findKey", embedded ? "new " + vars.get("idType") + "(" + values + ")" : values.toString());
        vars.put("resolveFind", adaptKey ? "        return " + vars.get("openFind") + "readRows(findQuery(f), true).first()" + vars.get("closeFind") + ";"
                : "        var match = findEntityById(" + vars.get("findKey") + ");\n"
                + "        if (match.isEmpty()) return new FindRes<>(null, 0);\n"
                + "        var row = match.get();\n" + vars.get("findFileMapping")
                + "        return " + vars.get("openFind") + "new FindRes<>(row, 1)" + vars.get("closeFind") + ";");
        String hook = adaptKey ? "    protected abstract " + prefix + "Query findQuery(" + prefix + "FindData key);\n\n" : "";
        return hook + render("ProjectionFind");
    }

    private static String missing(String receiver, String name, String type) {
        String access = receiver + "." + name + "()";
        return access + " == null" + (type.equals("java.lang.String")
                ? " || " + access + ".isBlank()" : "");
    }

    private String queryRows(boolean customRows, Map<String, VariableElement> keys, boolean find) {
        String signature = "ListRes<" + vars.get("view") + "> queryRows(" + vars.get("prefix")
                + "Query request, boolean one)";
        if (customRows)
            return "    protected abstract " + signature + ";";
        var checks = new StringJoiner(" || ");
        keys.forEach((name, field) -> checks.add(missing("f", name, ModeFields.javaType(field))));
        return "    protected " + signature + " {\n        var f = request.data();\n"
                + (find ? "        if (one && (" + checks + ")) throw new RestBadRequestException();\n" : "")
                + "        return new ListRes<>(dao.search(f, one));\n    }";
    }

    private static String sqlName(String name) {
        if (!name.matches("[A-Za-z][A-Za-z0-9_]*")) throw new IllegalArgumentException("Expected explicit SQL name: " + name);
        return name;
    }

    private String generateSearch(TypeElement service, TypeElement entity, GebiService api, ListOptions options,
                                  Map<String, VariableElement> keys) throws IOException {
        var attributes = new MasterGenerator(env);
        if (!attributes.annotationValue(entity, "Table", "schema").isEmpty()
                || !attributes.annotationValue(entity, "Table", "catalog").isEmpty())
            throw new IllegalArgumentException("Use a custom search for qualified tables");
        var props = new LinkedHashMap<>(keys);
        fields(entity).forEach((name, field) -> {
            if (has(field, "Column")) props.put(name, field);
        });
        var exact = Set.of(options.eq());
        var like = Set.of(options.like());
        if (!Collections.disjoint(exact, like))
            throw new IllegalArgumentException("Search requires disjoint eq/like fields");
        var filters = new StringJoiner(", ");
        var conditions = new StringBuilder();
        for (var entry : props.entrySet()) {
            String name = entry.getKey();
            if (!exact.contains(name) && !like.contains(name)) continue;
            var field = entry.getValue();
            String type = ModeFields.javaType(field);
            if (field.asType().getKind().isPrimitive() || ignored(field) || Set.of(api.writeOnly()).contains(name)
                    || (like.contains(name) && !type.equals("java.lang.String")))
                throw new IllegalArgumentException("Unsupported projection filter " + name);
            filters.add(type + " " + name);
            String column = sqlName(attributes.annotationValue(field, "Column", "name"));
            conditions.append("                .").append(like.contains(name) ? "containsIgnoreCaseIfPresent" : "eqIfPresent")
                    .append("(\"x.").append(column).append("\", f.").append(name).append("())\n");
        }
        ProjectionFilters.append(options, api, exact, props, filters, conditions, attributes);
        String orderBy = options.orderBy();
        if (!props.keySet().containsAll(exact) || !props.keySet().containsAll(like) || (!orderBy.isEmpty() && !props.containsKey(orderBy)))
            throw new IllegalArgumentException("Expected mapped filters and orderBy property");
        String owner = vars.get("daoPackage") + "." + vars.get("daoName");
        vars.put("filters", filters.toString());
        vars.put("querySchema", filters.length() == 0
                ? "    @io.swagger.v3.oas.annotations.media.Schema(example = \"{\\\"data\\\":{}}\")\n" : "");
        vars.put("filterSchema", filters.length() == 0
                ? "    @io.swagger.v3.oas.annotations.media.Schema(types = {\"object\"}, example = \"{}\")\n" : "");
        vars.put("table", sqlName(attributes.annotationValue(entity, "Table", "name")));
        if (!orderBy.isEmpty()) {
            String column = sqlName(attributes.annotationValue(props.get(orderBy), "Column", "name"));
            conditions.append("                .orderBy(\"x.").append(column).append("\")\n");
        }
        vars.put("conditions", conditions.toString());
        write(owner, render("ProjectionDAO"), service, entity);
        return owner;
    }

    private static final Set<String> AUDIT = Set.of("createBy", "createDt", "updateBy", "updateDt");

    // An explicit writable = {} disables auto-mapping even though its value equals the default.
    static boolean specified(TypeElement service, String property) {
        return service.getAnnotationMirrors().stream()
                .filter(a -> a.getAnnotationType().toString().equals(GebiService.class.getName()))
                .flatMap(a -> a.getElementValues().keySet().stream())
                .anyMatch(p -> p.getSimpleName().contentEquals(property));
    }

    private static boolean ignored(VariableElement field) {
        return field.getAnnotationMirrors().stream().anyMatch(a ->
                a.getAnnotationType().toString().equals("com.fasterxml.jackson.annotation.JsonIgnore"));
    }

    private static boolean writableColumn(VariableElement field) {
        if (field.getModifiers().contains(Modifier.FINAL) || field.getModifiers().contains(Modifier.TRANSIENT)
                || field.getAnnotation(io.github.meteefilm.gebira.annotation.GebiSoftDelete.class) != null || has(field, "Version") || has(field, "GeneratedValue") || ignored(field)) return false;
        for (var annotation : field.getAnnotationMirrors()) {
            if (!annotation.getAnnotationType().toString().equals("jakarta.persistence.Column")) continue;
            for (var entry : annotation.getElementValues().entrySet()) {
                var name = entry.getKey().getSimpleName().toString();
                if ((name.equals("insertable") || name.equals("updatable"))
                        && Boolean.FALSE.equals(entry.getValue().getValue())) return false;
            }
            return true;
        }
        return false;
    }

    private static List<String> mappingFields(TypeElement service, Map<String, VariableElement> props,
                                              VariableElement id, GebiService api) {
        boolean explicit = specified(service, "writable");
        if (explicit && specified(service, "exclude"))
            throw new IllegalArgumentException("Choose either writable or exclude");
        var excluded = new LinkedHashSet<>(Set.of(api.exclude()));
        props.forEach((name, field) -> {
            if (CrudOptions.excluded(field)) excluded.add(name);
        });
        var manual = Set.of(api.inputs());
        var hidden = Set.of(api.writeOnly());
        for (String name : excluded) {
            type(props, name);
            if (manual.contains(name) || hidden.contains(name) || List.of(api.writable()).contains(name)
                    || id.getSimpleName().contentEquals(name))
                throw new IllegalArgumentException("Cannot exclude key or explicit input: " + name);
        }
        if (explicit) return List.of(api.writable());
        return props.entrySet().stream()
                .filter(e -> !e.getValue().equals(id) && !AUDIT.contains(e.getKey()))
                .filter(e -> !manual.contains(e.getKey()) && !hidden.contains(e.getKey()))
                .filter(e -> !excluded.contains(e.getKey()) && writableColumn(e.getValue()))
                .map(Map.Entry::getKey).toList();
    }

    private void configureWrites(TypeElement service, Map<String, VariableElement> props, VariableElement id, GebiService api) {
        String prefix = vars.get("prefix");
        String keyName = id.getSimpleName().toString();
        boolean embedded = has(id, "EmbeddedId");
        if (id.asType().getKind().isPrimitive())
            throw new IllegalArgumentException("Projection ID must use a boxed type");
        var keys = embedded ? fields((TypeElement) env.getTypeUtils().asElement(id.asType())) : Map.of(keyName, id);
        if (keys.isEmpty() || keys.values().stream().anyMatch(k -> k.asType().getKind().isPrimitive()))
            throw new IllegalArgumentException("Expected nonempty boxed key fields");
        if (keys.values().stream().anyMatch(CrudOptions::excluded))
            throw new IllegalArgumentException("Cannot use @GebiExclude on a primary key component");
        var inputs = new LinkedHashMap<>(keys);
        var writable = mappingFields(service, props, id, api);
        var hidden = Set.of(api.writeOnly());
        for (String name : writable) {
            type(props, name);
            if (ignored(props.get(name)) || hidden.contains(name) || AUDIT.contains(name))
                throw new IllegalArgumentException("Protected property cannot be auto-mapped: " + name);
        }
        var requested = new ArrayList<>(writable);
        requested.addAll(List.of(api.inputs()));
        for (String name : requested) {
            type(props, name);
            if (inputs.putIfAbsent(name, props.get(name)) != null)
                throw new IllegalArgumentException("Duplicate or key input: " + name);
        }
        if (!inputs.keySet().containsAll(hidden)) throw new IllegalArgumentException("Unknown writeOnly property");
        for (String name : api.required()) type(inputs, name);
        var entityType = env.getElementUtils().getTypeElement(vars.get("entityType"));
        String soft = ModeFields.softDelete(env, entityType, "row");
        if (api.deleteOnD() || !api.inactiveField().isEmpty() || !api.inactiveValue().isEmpty())
            throw new IllegalArgumentException("Use @GebiSoftDelete for standard mode D, or mode R for physical deletion");
        vars.put("softDelete", soft);
        var checks = new StringJoiner(" || ");
        var keyArgs = new StringJoiner(", ");
        for (String name : keys.keySet()) {
            String value = "d." + name + "()";
            checks.add(value + " == null");
            if (type(keys, name).equals("java.lang.String")) checks.add(value + ".isBlank()");
            keyArgs.add(value);
        }
        vars.put("invalidKey", checks.toString());
        vars.put("key", embedded ? "new " + id.asType() + "(" + keyArgs + ")" : keyArgs.toString());
        vars.put("defaultId", embedded ? "key(d)" : "d." + keyName + "()");
        vars.put("insertKey", "        row.set" + cap(keyName) + "(insertId);\n");
        var data = new StringJoiner(",\n            ");
        var assignments = new StringBuilder();
        var constraints = new StringBuilder();
        var keyPatterns = new StringBuilder();
        for (String name : inputs.keySet()) {
            String t = type(inputs, name);
            boolean date = t.equals("java.util.Date");
            String annotations = hidden.contains(name) ? "@com.fasterxml.jackson.annotation.JsonProperty(access = "
                    + "com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY) "
                    + "@Schema(accessMode = Schema.AccessMode.WRITE_ONLY) " : "";
            String regex = pattern(inputs.get(name));
            if (regex != null) {
                annotations = hidden.contains(name)
                        ? annotations.replace("@Schema(", "@Schema(pattern = " + regex + ", ")
                        : "@Schema(pattern = " + regex + ") ";
                String input = "d." + name + "()";
                if (keys.containsKey(name))
                    keyPatterns.append("            if (!").append(input).append(".matches(").append(regex)
                            .append(")) throw new RestBadRequestException();\n");
                String condition = keys.containsKey(name) ? "" : "(mode.name().equals(\"I\") || mode.name().equals(\"U\")) && ";
                constraints.append("        if (").append(condition).append(input).append(" != null && !")
                        .append(input).append(".matches(").append(regex).append(")) throw new RestBadRequestException();\n");
            }
            data.add(annotations + (date ? "String" : t) + " " + name);
            if (writable.contains(name)) {
                String expr = "d." + name + "()";
                assignments.append("        row.set").append(cap(name)).append("(")
                        .append(date ? "timestamp(" + expr + ")" : expr).append(");\n");
            }
        }
        vars.put("assignments", assignments.toString());
        vars.put("constraints", constraints.toString());
        vars.put("keyPatterns", keyPatterns.toString());
        vars.put("insertAudit", audit(props, props.containsKey("createBy") ? "create" : "update"));
        vars.put("updateAudit", audit(props, "update"));
        if (hidden.contains(keyName) || id.getAnnotationMirrors().stream()
                .anyMatch(a -> a.getAnnotationType().toString().equals("com.fasterxml.jackson.annotation.JsonIgnore")))
            throw new IllegalArgumentException("Cannot return protected key: " + keyName);
        String keyType = embedded ? vars.get("idType") : prefix + "SavedKey";
        String keyRecord = embedded ? "" : "public record " + keyType + "(" + vars.get("idType") + " " + keyName + ") {}";
        vars.put("resultType", keyType);
        String getter = "row.get" + cap(keyName) + "()";
        vars.put("resultKey", embedded ? getter : "new " + keyType + "(" + getter + ")");
        var results = new ModeResults(vars.get("entityType"), keyType,
                CrudOptions.modes(api).stream().map(Enum::name).toList());
        var modes = configureModes(service, api, inputs, keys, results);
        vars.put("resultDataType", results.dataType());
        String example = api.updateExample().isBlank() ? "" : "@Schema(example = "
                + env.getElementUtils().getConstantExpression(api.updateExample()) + ")";
        vars.put("writeDto", """
                    @Schema(description = %s)
                    public enum %sMode { %s }

                    %s
                    %s
                    %s

                    public record %sData(
                            %s) {
                        @Override public String toString() { return "[redacted]"; }
                    }

                    %s
                    public record %sSaved(int errorcode, String errormessage, %s) {}
                """.formatted(env.getElementUtils().getConstantExpression(ModeFields.descriptions(modes)), prefix,
                String.join(", ", modes.keySet()), example, vars.get("modeContract"), vars.get("changeDto"), prefix, data, keyRecord, prefix, results.data()));
    }

    private static String audit(Map<String, VariableElement> props, String prefix) {
        String setter = "        row.set" + cap(prefix);
        return (props.containsKey(prefix + "By") ? setter + "By(actor);\n" : "")
                + (props.containsKey(prefix + "Dt") ? setter + "Dt(new java.util.Date());\n" : "");
    }

    private static void guarded(StringBuilder out, String mode, String call) {
        if (!call.isEmpty()) out.append("        if (mode.name().equals(\"").append(mode)
                .append("\")) { ").append(call).append(" }\n");
    }

    private void directDelete(StringBuilder direct, WriteHooks.Calls calls, ModeResults results, String result, String invocation) {
        direct.append("            case D -> {\n")
                .append("                var row = findEntityById(key(d)).orElse(null);\n")
                .append("                if (row == null) throw new io.github.meteefilm.gebira.web.WriteFailureException();\n")
                .append("                ").append(calls.beforeRow()).append("\n")
                .append("                ").append(results.call(result, invocation, "var value")).append("\n")
                .append("                ").append(calls.after()).append("\n")
                .append(result.equals("void") ? "                return success(null);\n" : "                return success(value);\n")
                .append("            }\n");
    }

    private Map<String, String> configureModes(TypeElement service, GebiService api, Map<String, VariableElement> inputs, Map<String, VariableElement> keys, ModeResults results) {
        String prefix = vars.get("prefix"), entity = vars.get("entity");
        var modes = new LinkedHashMap<String, String>();
        var direct = new StringBuilder();
        var existing = new StringBuilder();
        var hooks = new StringBuilder();
        var modeRequired = new StringBuilder();
        var inputTypes = new LinkedHashMap<String, String>();
        inputs.forEach((name, field) -> inputTypes.put(name, ModeFields.javaType(field).equals("java.util.Date")
                ? "java.lang.String" : ModeFields.javaType(field)));
        var lifecycle = new WriteHooks(service, api, vars, hooks);
        var beforeData = new StringBuilder();
        var beforeRow = new StringBuilder();
        var afterUpdate = new StringBuilder();
        var documentation = new ModeDocumentation(env);
        var beanModes = new ModeBeans(prefix, vars, documentation);
        for (var mode : CrudOptions.modes(api)) {
            if (modes.put(mode.name(), mode.description) != null) throw new IllegalArgumentException("Duplicate mode");
            var rules = new LinkedHashSet<>(ModeFields.rules(mode.name(), null, inputs.values()));
            if (mode == GebiService.Mode.I || mode == GebiService.Mode.U) rules.addAll(List.of(api.required()));
            boolean usesCompositeInsertKey = "key(d)".equals(vars.get("defaultId"))
                    && ElementFilter.methodsIn(service.getEnclosedElements()).stream().noneMatch(method ->
                            method.getSimpleName().contentEquals("insertId") && method.getParameters().size() == 1);
            if (mode != GebiService.Mode.I || usesCompositeInsertKey) rules.addAll(keys.keySet());
            modeRequired.append(ModeFields.checks(mode.name(), List.copyOf(rules), inputTypes, "d", "mode.name()", modes));
            String code = mode.name();
            documentation.add(code, prefix + "Data", rules, Set.of("D", "R").contains(code) ? rules : inputTypes.keySet(), "");
            var calls = lifecycle.bind(code, true, null);
            guarded(beforeData, code, calls.beforeData());
            if (mode == GebiService.Mode.R) {
                direct.append("            case " + code + " -> {\n")
                        .append("                var row = findEntityById(key(d)).orElse(null); if (row == null) throw new io.github.meteefilm.gebira.web.WriteFailureException();\n")
                        .append("                " + calls.beforeRow() + " delete(row); " + calls.after() + "\n")
                        .append("                return success(null);\n            }\n");
                continue;
            }
            if (mode != GebiService.Mode.I) guarded(afterUpdate, code, calls.after());
            switch (mode) {
                case I -> direct.append("            case I -> {\n")
                        .append("                var created = createRow(d, actor, row -> { " + calls.beforeRow() + " });\n")
                        .append("                var row = created;\n")
                        .append(calls.after().isEmpty() ? "" : "                " + calls.after() + "\n")
                        .append("                return success(resultKey(row));\n            }\n");
                case U -> existing.append("            case U -> { mapFields(row, d); " + calls.beforeRow() + " result = resultKey(row); }\n");
                case D -> {
                    guarded(beforeRow, code, calls.beforeRow());
                    if (!vars.get("softDelete").isEmpty()) {
                        existing.append("            case D -> { ").append(vars.get("softDelete")).append(" }\n");
                        break;
                    }
                    throw new IllegalArgumentException("Standard mode D requires @GebiSoftDelete");
                }
            }
        }
        for (var method : ElementFilter.methodsIn(service.getEnclosedElements())) {
            var custom = method.getAnnotation(GebiMode.class);
            if (custom == null) continue;
            String mode = custom.value(), name = method.getSimpleName().toString();
            if (!mode.matches("[A-Z][A-Z0-9_]*") || modes.put(mode, custom.description().strip()) != null
                    || Set.of("I", "U", "R").contains(mode) || !method.getModifiers().contains(Modifier.PROTECTED)
                    || method.getModifiers().contains(Modifier.STATIC) || method.getParameters().isEmpty() || method.getParameters().size() > 2)
                throw new IllegalArgumentException("Invalid @GebiMode: " + name);
            var params = method.getParameters();
            boolean rowMode = params.getFirst().asType().toString().equals(vars.get("entityType"));
            String result = results.register(method);
            if (rowMode && params.size() == 1) {
                var calls = lifecycle.bind(mode, true, null);
                guarded(beforeData, mode, calls.beforeData());
                if (!mode.equals("D")) {
                    guarded(beforeRow, mode, calls.beforeRow());
                    guarded(afterUpdate, mode, calls.after());
                }
                var required = new ArrayList<>(List.of(custom.required()));
                for (String key : keys.keySet()) if (!required.contains(key)) required.add(key);
                modeRequired.append(ModeFields.checks(mode, required, inputTypes, "d", "mode.name()", modes));
                documentation.add(mode, prefix + "Data", required, required, custom.example());
                hooks.append("    protected abstract " + result + " " + name + "(" + entity + " row);\n");
                if (mode.equals("D")) {
                    directDelete(direct, calls, results, result, name + "(row)");
                } else {
                    existing.append("            case " + mode + " -> { " + results.call(result, name + "(row)", "result") + " }\n");
                }
                continue;
            }
            if (!rowMode && params.size() == 2 && !params.getLast().asType().toString().equals("java.lang.String"))
                throw new IllegalArgumentException("Expected String actor as second parameter of " + name);
            var arg = params.get(rowMode ? 1 : 0).asType();
            if (arg.getKind() == javax.lang.model.type.TypeKind.DECLARED
                    && env.getTypeUtils().asElement(arg) instanceof TypeElement bean && bean.getKind() == ElementKind.RECORD
                    && !bean.getQualifiedName().contentEquals(vars.get("dtoPackage") + "." + prefix + "Crud." + prefix + "Data")) {
                beanModes.add(method, bean, rowMode, keys, modes, hooks, results, result,
                        lifecycle.bind(mode, rowMode, bean.getQualifiedName().toString()));
                continue;
            }

            var calls = lifecycle.bind(mode, rowMode, null);
            guarded(beforeData, mode, calls.beforeData());
            if (rowMode) {
                if (!mode.equals("D")) {
                    guarded(beforeRow, mode, calls.beforeRow());
                    guarded(afterUpdate, mode, calls.after());
                }
            }
            var rules = ModeFields.rules(mode, method, inputs.values());
            if (!ModeFields.overrides(method)) {
                var inherited = new LinkedHashSet<>(rules);
                inherited.addAll(List.of(api.required()));
                rules = List.copyOf(inherited);
            }
            if (rowMode) {
                var lookup = new ArrayList<>(rules);
                for (String key : keys.keySet()) if (!lookup.contains(key)) lookup.add(key);
                rules = List.copyOf(lookup);
            }
            modeRequired.append(ModeFields.checks(mode, rules, inputTypes, "d", "mode.name()", modes));
            documentation.add(mode, prefix + "Data", rules, inputTypes.keySet(), custom.example());
            if (rowMode) {
                hooks.append("    protected abstract " + result + " " + name + "(" + entity + " row, " + prefix + "Data d);\n");
                if (mode.equals("D")) {
                    directDelete(direct, calls, results, result, name + "(row, d)");
                } else {
                    existing.append("            case " + mode + " -> { " + results.call(result, name + "(row, d)", "result") + " }\n");
                }
            } else {
                boolean actor = params.size() == 2;
                hooks.append("    protected abstract " + result + " " + name + "(" + prefix + "Data d"
                        + (actor ? ", String actor" : "") + ");\n");
                direct.append("            case " + mode + " -> { " + results.call(result,
                        name + (actor ? "(d, actor)" : "(d)"), "var value")
                        + " " + calls.after() + (result.equals("void") ? " return success(null); }\n" : " return success(value); }\n"));
            }
        }
        if (modes.isEmpty()) throw new IllegalArgumentException("UPDATE requires modes");
        lifecycle.validate(modes.keySet());
        vars.put("beforeData", beforeData.toString());
        vars.put("beforeRow", beforeRow.toString());
        beanModes.finish();
        vars.put("modeContract", documentation.annotation());
        vars.put("requiredChecks", modeRequired.toString());
        vars.put("hooks", hooks.toString());
        vars.put("direct", direct.toString());
        vars.put("existing", existing.toString());
        // When every mode returns directly (e.g. I or R only), the default below always throws.
        vars.put("existingDispatch", existing.isEmpty() ? "        throw new IllegalStateException(\"Unsupported mode \" + mode);\n"
                : "        var row = findEntityById(key(d)).orElse(null);\n"
                + "        if (row == null) throw new io.github.meteefilm.gebira.web.WriteFailureException();\n"
                + beforeRow
                + "        " + results.dataType() + " result = null;\n"
                + "        switch (mode) {\n" + existing
                + "            default -> throw new IllegalStateException(\"Unsupported mode \" + mode);\n"
                + "        }\n" + vars.get("updateAudit") + "        update(row);\n" + afterUpdate
                + "        return success(result);\n");
        return modes;
    }
}
