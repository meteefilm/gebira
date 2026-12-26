package io.github.meteefilm.gebira.processor;

import io.github.meteefilm.gebira.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.element.*;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;

/** Route all CRUD to ProjectionGenerator. Keep dedicated read-only attachment and child assemblers. */
final class MasterGenerator {
    private final ProcessingEnvironment env;

    MasterGenerator(ProcessingEnvironment env) {
        this.env = env;
    }

    String annotationValue(Element element, String annotation, String property) {
        for (var mirror : element.getAnnotationMirrors()) {
            if (!mirror.getAnnotationType().toString().equals("jakarta.persistence." + annotation)) continue;
            for (var entry : mirror.getElementValues().entrySet()) {
                if (entry.getKey().getSimpleName().contentEquals(property)) {
                    return entry.getValue().getValue().toString();
                }
            }
        }
        return "";
    }

    private String capitalize(String field) {
        return Character.toUpperCase(field.charAt(0)) + field.substring(1);
    }

    TypeElement classAttribute(TypeElement service, String name) {
        for (var annotation : service.getAnnotationMirrors()) {
            Class<?> owner = name.equals("service") ? GebiChildren.class : GebiService.class;
            if (!annotation.getAnnotationType().toString().equals(owner.getName())) continue;
            for (var entry : env.getElementUtils().getElementValuesWithDefaults(annotation).entrySet()) {
                if (entry.getKey().getSimpleName().contentEquals(name)) {
                    var mirror = (TypeMirror) entry.getValue().getValue();
                    if (env.getTypeUtils().asElement(mirror) instanceof TypeElement type) return type;
                }
            }
        }
        throw new IllegalArgumentException("Expected class for " + name);
    }

    private String route(TypeElement entity, GebiService api) {
        if (!api.name().isEmpty()) return api.name();
        String snake = entity.getSimpleName().toString()
                .replaceAll("([A-Z]+)([A-Z][a-z])", "$1_$2")
                .replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
        return snake.startsWith(api.module() + "_") ? snake : api.module() + "_" + snake;
    }

    static String daoInjection(TypeElement service, String entity, String dao) {
        boolean constructor = ElementFilter.constructorsIn(service.getEnclosedElements()).stream()
                .flatMap(c -> c.getParameters().stream())
                .anyMatch(p -> p.asType().toString().equals(dao) || p.asType().toString().endsWith("." + dao));
        if (constructor)
            return "    protected Generated" + entity + "Service(" + dao + " dao) { super(dao); }\n";
        return "    @org.springframework.beans.factory.annotation.Autowired\n"
                + "    final void injectDao(" + dao + " dao) { this.dao = dao; }\n";
    }

    String generate(TypeElement service, GebiService api, Set<String> handwritten) {
        try {
            TypeElement type = classAttribute(service, "entity");
            String consumer = Packages.base(env, service, type);
            ListOptions filters = new ListOptions(service, api);
            String route = route(type, api);
            if (!api.module().matches("[a-z][a-z0-9]*") || !route.matches(api.module() + "_[a-z0-9_]+")) {
                throw new IllegalArgumentException("Expected module-prefixed API name");
            }
            var operations = CrudOptions.operations(api);
            if (operations.isEmpty()) throw new IllegalArgumentException("Select at least one operation");
            TypeElement queries = classAttribute(service, "queries");
            TypeElement view = classAttribute(service, "view");
            boolean updates = operations.contains(GebiService.Operation.UPDATE);
            boolean assembledRead = operations.contains(GebiService.Operation.CHILDREN)
                    || service.getAnnotation(GebiChildren.class) != null
                    || ProjectionGenerator.specified(service, "extra")
                    || (!updates && service.getAnnotation(GebiFile.class) != null
                        && !ProjectionGenerator.specified(service, "view")
                        && !ProjectionGenerator.specified(service, "queries")
                        && ElementFilter.fieldsIn(type.getEnclosedElements()).stream().anyMatch(FileFields::explicitOutput));
            if (updates && assembledRead) throw new IllegalArgumentException("Child/extra assemblers require read-only operations");
            if (!updates && ElementFilter.methodsIn(service.getEnclosedElements()).stream()
                    .anyMatch(method -> method.getAnnotation(GebiMode.class) != null))
                throw new IllegalArgumentException("@GebiMode requires a generated UPDATE");
            if (!updates && (ProjectionGenerator.specified(service, "exclude") || api.required().length > 0
                    || !api.inactiveField().isEmpty() || !api.inactiveValue().isEmpty()))
                throw new IllegalArgumentException("Write options require a generated UPDATE");
            if (!assembledRead) {
                if (queries.getQualifiedName().contentEquals("java.lang.Void")) {
                    queries = env.getElementUtils().getTypeElement(consumer + ".backend.hb.dao."
                            + api.module() + "." + type.getSimpleName() + "DAO");
                    if (queries != null && !handwritten.contains(queries.getQualifiedName().toString())
                            && ElementFilter.fieldsIn(queries.getEnclosedElements()).stream()
                            .anyMatch(field -> field.getSimpleName().contentEquals("GEBI_GENERATED_PROJECTION_DAO"))) {
                        queries = null;
                    }
                }
                if (view.getQualifiedName().contentEquals("java.lang.Void")) view = type;
                if (view.equals(type) && (operations.contains(GebiService.Operation.FIND)
                        || operations.contains(GebiService.Operation.LIST))) {
                    validateEntityOutput(type, api.writeOnly());
                }
                return new ProjectionGenerator(env).generate(service, type, queries, view, api, route);
            }
            if (ProjectionGenerator.specified(service, "readRequest") || ProjectionGenerator.specified(service, "findRequest")
                    || ProjectionGenerator.specified(service, "listRequest") || ProjectionGenerator.specified(service, "exclude")
                    || api.required().length > 0 || ProjectionFilters.present(filters)
                    || !api.inactiveField().isEmpty() || !api.inactiveValue().isEmpty())
                throw new IllegalArgumentException("These options require a projection service");
            Map<String, String> vars = new HashMap<>();
            RouteHooks.placeholders(vars, service, "FIND");
            RouteHooks.placeholders(vars, service, "LIST");
            var fields = ElementFilter.fieldsIn(type.getEnclosedElements());
            var keys = fields.stream().filter(f -> f.getAnnotationMirrors().stream()
                    .anyMatch(a -> a.getAnnotationType().toString().equals("jakarta.persistence.Id"))).toList();
            if (keys.size() != 1 || !keys.getFirst().asType().toString().equals("java.lang.String")) {
                throw new IllegalArgumentException("Expected one String @Id");
            }
            var id = keys.getFirst();
            String entity = type.getSimpleName().toString();
            String key = id.getSimpleName().toString();
            String table = annotationValue(type, "Table", "name");
            String column = annotationValue(id, "Column", "name");
            if (!table.matches("[A-Za-z][A-Za-z0-9_]*") || !column.matches("[A-Za-z][A-Za-z0-9_]*"))
                throw new IllegalArgumentException("Expected simple table/column names");
            String root = consumer + ".";
            String dao = root + "backend.hb.dao." + api.module() + ".";
            String dto = root + "service.rest.bean.internal." + api.module() + ".";
            String servicePackage = env.getElementUtils().getPackageOf(service).getQualifiedName().toString();
            String base = servicePackage + ".Generated" + entity + "Service";
            vars.put("consumer", consumer);
            vars.put("entityType", type.getQualifiedName().toString());
            vars.put("servicePackage", servicePackage);
            String scope = route.substring(api.module().length() + 1);
            vars.put("module", api.module());
            vars.put("entity", entity);
            vars.put("route", route);
            vars.put("view", capitalize(scope) + "View");
            vars.put("key", key);
            vars.put("Key", capitalize(key));
            String regexp = annotationValue(id, "Pattern", "regexp");
            for (var annotation : id.getAnnotationMirrors()) {
                if (annotation.getAnnotationType().toString().equals("jakarta.validation.constraints.Pattern")) {
                    for (var entry : annotation.getElementValues().entrySet()) {
                        if (entry.getKey().getSimpleName().contentEquals("regexp")) regexp = entry.getValue().getValue().toString();
                    }
                }
            }
            String regex = regexp.isEmpty() ? "" : env.getElementUtils().getConstantExpression(regexp);
            vars.put("keySchemaPattern", regex.isEmpty() ? "" : "pattern = " + regex + ", ");
            vars.put("keyValidation", regex.isEmpty() ? "" : " || !code.matches(" + regex + ")");
            vars.put("daoInjection", daoInjection(service, entity, entity + "DAO"));
            boolean explicitDao = !queries.getQualifiedName().contentEquals("java.lang.Void");
            String daoType = dao + entity + "DAO";
            var existing = env.getElementUtils().getTypeElement(daoType);
            boolean customDao = explicitDao || handwritten.contains(daoType)
                    || existing != null && existing.getSuperclass().toString().equals(dao + "Generated" + entity + "DAO");
            if (explicitDao && !queries.getQualifiedName().contentEquals(dao + entity + "DAO")) {
                throw new IllegalArgumentException("Expected custom DAO " + dao + entity + "DAO");
            }
            String daoName = (customDao ? "Generated" : "") + entity + "DAO";
            vars.put("daoName", daoName);
            vars.put("daoDeclaration", customDao ? "public abstract class" : "@Repository\npublic class");
            var methods = new StringBuilder();
            boolean list = operations.contains(GebiService.Operation.LIST);
            boolean child = operations.contains(GebiService.Operation.CHILDREN);
            var relation = service.getAnnotation(GebiChildren.class);
            if (child) configureChild(api, filters, fields, vars);
            if (relation != null && !list && !operations.contains(GebiService.Operation.FIND)) {
                throw new IllegalArgumentException("@GebiChildren requires generated FIND or LIST");
            }
            if (!list && !child && filters.present()) {
                throw new IllegalArgumentException("eq, like and orderBy require a generated LIST");
            }
            var files = service.getAnnotation(GebiFile.class);
            if (files != null && !child && !list && !operations.contains(GebiService.Operation.FIND)) {
                throw new IllegalArgumentException("@GebiFile requires generated FIND or LIST");
            }
            if (child || list || operations.contains(GebiService.Operation.FIND)) {
                String extra = classAttribute(service, "extra").getQualifiedName().toString();
                vars.put("extra", extra);
                vars.put("fileInjection", "");
                vars.put("fileSetup", "");
                vars.put("fileValues", "");
                vars.put("keyValue", "row.get" + vars.get("Key") + "()");
                vars.put("parentMethods", "");
                vars.put("childArg", "");
                vars.put("findMapper", "this::toView");
                vars.put("listMapper", "dao.findMatching(request.getData()).stream().map(this::toView).toList()");
                if (relation != null) configureParent(service, relation, vars);
                new FileFields().configure(files, fields, vars);
                write(dto + vars.get("view"), service, render("FileView", vars));
                methods.append(render("Read", vars));
            }
            if (operations.contains(GebiService.Operation.FIND)) {
                write(dto + entity + "Req", service, render("Req", vars));
                write(dto + entity + "Res", service, render("Res", vars));
                methods.append(render("Find", vars));
            }
            vars.put("listDao", "");
            if (child) {
                vars.put("table", table);
                vars.put("idColumn", column);
                vars.put("listDao", render("ChildDAO", vars));
                methods.append(render("ChildService", vars));
            }
            if (list) {
                configureFilters(filters, fields, vars);
                vars.put("table", table);
                vars.put("listDao", render("ListDAO", vars));
                write(dto + entity + "ListReq", service, render("ListReq", vars));
                write(dto + entity + "ListRes", service, render("ListRes", vars));
                methods.append(render("List", vars));
            }
            vars.put("methods", methods.toString());
            write(dao + daoName, service, render("DAO", vars));
            write(base, service, render("Service", vars));
            return base;
        } catch (IOException | IllegalArgumentException ex) {
            env.getMessager().printMessage(Diagnostic.Kind.ERROR, ex.getMessage(), service);
            return null;
        }
    }

    private void validateEntityOutput(TypeElement entity, String[] writeOnly) {
        var members = env.getElementUtils().getAllMembers(entity);
        for (String property : writeOnly) {
            String getter = "get" + capitalize(property);
            String booleanGetter = "is" + capitalize(property);
            boolean excluded = members.stream().anyMatch(member ->
                    (member instanceof VariableElement field && field.getSimpleName().contentEquals(property)
                    || member instanceof ExecutableElement method && method.getParameters().isEmpty()
                        && (method.getSimpleName().contentEquals(getter)
                            || method.getSimpleName().contentEquals(booleanGetter)))
                    && outputExcluded(member));
            if (!excluded && !ignoredProperty(entity, property))
                throw new IllegalArgumentException("Direct entity output exposes writeOnly property " + property
                        + "; exclude it from JSON output or use a safe read projection");
        }
    }

    private boolean outputExcluded(Element member) {
        for (var annotation : member.getAnnotationMirrors()) {
            String type = annotation.getAnnotationType().toString();
            var values = env.getElementUtils().getElementValuesWithDefaults(annotation);
            for (var entry : values.entrySet()) {
                String name = entry.getKey().getSimpleName().toString();
                Object value = entry.getValue().getValue();
                if (type.equals("com.fasterxml.jackson.annotation.JsonIgnore") && name.equals("value")
                        && Boolean.TRUE.equals(value)) return true;
                if (type.equals("com.fasterxml.jackson.annotation.JsonProperty") && name.equals("access")
                        && value.toString().equals("WRITE_ONLY")) return true;
            }
        }
        return false;
    }

    private boolean ignoredProperty(TypeElement entity, String property) {
        for (var annotation : entity.getAnnotationMirrors()) {
            if (!annotation.getAnnotationType().toString().equals("com.fasterxml.jackson.annotation.JsonIgnoreProperties"))
                continue;
            boolean ignored = false;
            boolean allowGetters = false;
            for (var entry : env.getElementUtils().getElementValuesWithDefaults(annotation).entrySet()) {
                String name = entry.getKey().getSimpleName().toString();
                Object value = entry.getValue().getValue();
                if (name.equals("allowGetters")) allowGetters = Boolean.TRUE.equals(value);
                if (name.equals("value") && value instanceof java.util.List<?> properties)
                    ignored = properties.stream().anyMatch(item -> item instanceof AnnotationValue element
                            && property.equals(element.getValue()));
            }
            if (ignored && !allowGetters) return true;
        }
        return false;
    }

    private void registerFilter(Map<String, String> filters, String name, String method) {
        if (filters.putIfAbsent(name, method) != null) {
            throw new IllegalArgumentException("Duplicate LIST filter: " + name);
        }
    }

    private void configureParent(TypeElement service, GebiChildren relation, Map<String, String> vars)
            throws IOException {
        var child = classAttribute(service, "service");
        var api = child.getAnnotation(GebiService.class);
        var childFilters = api == null ? null : new ListOptions(child, api);
        if (api == null || !CrudOptions.operations(api).equals(Set.of(GebiService.Operation.CHILDREN))
                || childFilters.eq().length != 1 || !api.module().equals(vars.get("module"))) {
            throw new IllegalArgumentException("@GebiChildren requires a same-module CHILDREN service with one eq key");
        }
        if ((relation.parentKey().length > 0 && !java.util.Arrays.equals(relation.parentKey(), new String[]{vars.get("key")}))
                || (relation.foreignKey().length > 0 && !java.util.Arrays.equals(relation.foreignKey(), childFilters.eq()))) {
            throw new IllegalArgumentException("Expected parent @Id and child eq property for @GebiChildren");
        }
        String view = capitalize(route(classAttribute(child, "entity"), api).substring(api.module().length() + 1)) + "View";
        String type = "java.util.List<" + view + ">";
        vars.put("childType", type);
        vars.put("childTarget", relation.target());
        vars.put("childService", child.getQualifiedName().toString());
        vars.put("childArg", ", " + type + " children");
        vars.put("parentMethods", render("ParentService", vars));
        vars.put("findMapper", "row -> toViews(java.util.List.of(row)).getFirst()");
        vars.put("listMapper", "toViews(dao.findMatching(request.getData()))");
    }

    private void configureChild(GebiService api, ListOptions filters, java.util.List<VariableElement> fields, Map<String, String> vars) {
        if (api.generate().length != 1 || filters.eq().length != 1 || filters.like().length != 0) {
            throw new IllegalArgumentException("CHILDREN must be standalone with one eq foreign key");
        }
        String name = filters.eq()[0];
        var field = fields.stream().filter(f -> f.getSimpleName().contentEquals(name)
                && f.asType().toString().equals("java.lang.String") && !f.getModifiers().contains(Modifier.STATIC))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Expected String foreign key: " + name));
        String column = annotationValue(field, "Column", "name");
        if (!column.matches("[A-Za-z][A-Za-z0-9_]*")) {
            throw new IllegalArgumentException("Expected mapped foreign key column: " + name);
        }
        vars.put("foreignColumn", column);
        vars.put("ForeignKey", capitalize(name));
    }

    private void configureFilters(ListOptions options, java.util.List<VariableElement> fields, Map<String, String> vars) {
        var properties = new java.util.StringJoiner(", ");
        var predicates = new StringBuilder();
        var filters = new java.util.LinkedHashMap<String, String>();
        for (String name : options.eq()) registerFilter(filters, name, "eqIfPresent");
        for (String name : options.like()) registerFilter(filters, name, "containsIfPresent");
        for (var entry : filters.entrySet()) {
            String name = entry.getKey();
            var field = fields.stream().filter(f -> f.getSimpleName().contentEquals(name))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown LIST filter: " + name));
            String column = annotationValue(field, "Column", "name");
            if (!column.matches("[A-Za-z][A-Za-z0-9_]*") || field.getModifiers().contains(Modifier.STATIC)) {
                throw new IllegalArgumentException("LIST requires a mapped @Column: " + name);
            }
            var type = field.asType();
            String input = type.getKind().isPrimitive()
                    ? env.getTypeUtils().boxedClass((javax.lang.model.type.PrimitiveType) type).getQualifiedName().toString()
                    : type.toString();
            boolean like = entry.getValue().equals("containsIfPresent");
            if (like && !input.equals("java.lang.String")) {
                throw new IllegalArgumentException("LIKE requires a String field: " + name);
            }
            properties.add(input + " " + name);
            predicates.append("                .").append(entry.getValue())
                    .append("(\"t.").append(column).append("\", filter.").append(name).append("())\n");
        }
        if (!options.orderBy().isEmpty()) {
            var field = fields.stream().filter(f -> f.getSimpleName().contentEquals(options.orderBy()))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown LIST orderBy: " + options.orderBy()));
            String column = annotationValue(field, "Column", "name");
            if (!column.matches("[A-Za-z][A-Za-z0-9_]*") || field.getModifiers().contains(Modifier.STATIC))
                throw new IllegalArgumentException("LIST orderBy requires a mapped @Column");
            predicates.append("                .orderBy(\"t.").append(column).append("\")\n");
        }
        vars.put("querySchema", filters.isEmpty() ? "@Schema(example = \"{\\\"data\\\":{}}\")\n" : "");
        vars.put("filterSchema", filters.isEmpty() ? ", types = {\"object\"}, example = \"{}\"" : "");
        vars.put("fields", properties.toString());
        vars.put("predicates", predicates.toString());
    }

    private String render(String template, Map<String, String> vars) throws IOException {
        try (var stream = getClass().getResourceAsStream("/META-INF/gebira/templates/" + template + ".java.tpl")) {
            if (stream == null) throw new IOException("Missing template " + template);
            String text = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            for (var entry : vars.entrySet()) {
                text = text.replace("{{" + entry.getKey() + "}}", entry.getValue());
            }
            return text;
        }
    }

    private void write(String name, Element origin, String source) throws IOException {
        try (var out = env.getFiler().createSourceFile(name, origin).openWriter()) {
            out.write(source);
        }
    }
}
