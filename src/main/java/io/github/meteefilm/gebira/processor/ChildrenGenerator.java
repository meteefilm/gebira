package io.github.meteefilm.gebira.processor;

import io.github.meteefilm.gebira.annotation.*;

import java.io.IOException;
import java.util.*;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.*;
import javax.lang.model.type.*;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;

/** Compile @GebiChildren DAO methods into a breadth-first, typed loader. */
final class ChildrenGenerator {
    private final ProcessingEnvironment env;
    private record Edge(TypeElement parent, TypeElement child, String method, String target,
                        String parentKey, String foreignKey, String fileMapping) {}

    ChildrenGenerator(ProcessingEnvironment env) { this.env = env; }

    private String cap(String s) { return Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    private VariableElement field(TypeElement type, String name) {
        return ElementFilter.fieldsIn(type.getEnclosedElements()).stream()
                .filter(f -> f.getSimpleName().contentEquals(name) && !f.getModifiers().contains(Modifier.STATIC))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown field " + type + "." + name));
    }

    private String getter(String[] names) {
        var args = new StringJoiner(", ", "row -> BatchKey.of(", ")");
        for (String name : names) args.add("row.get" + cap(name) + "()");
        return args.toString();
    }

    private String property(TypeElement type, String name) {
        if (!field(type, name).asType().toString().equals("java.lang.String"))
            throw new IllegalArgumentException("Expected String property: " + name);
        return cap(name);
    }

    String fileMapping(TypeElement type, GebiFile config, boolean normalizeSource) {
        if (config == null) return "";
        if (config.source().length != 1 || config.url().length > 1)
            throw new IllegalArgumentException("A projection requires one filename per row");
        String source = property(type, config.source()[0]);
        String url = config.url().length == 0 ? "" : config.url()[0];
        String docType = config.docType().isEmpty() ? "null" : "row.get" + property(type, config.docType()) + "()";
        String target = property(type, url.isEmpty() ? "urlFile" : url);
        String thumb = url.isEmpty() ? "urlThumbnail" : url + "Thumbnail";
        String code = "            var links = urls.resolve(row.get" + source + "(), " + docType + ").orElse(null);\n";
        if (normalizeSource) code += "            row.set" + source + "(links == null ? null : row.get" + source + "().substring(row.get"
                + source + "().lastIndexOf('/') + 1));\n";
        code += "            row.set" + target + "(links == null ? null : links.urlbaseFile());\n";
        if (config.thumbnail()) code += "            row.set" + property(type, thumb)
                + "(links == null ? null : links.urlbaseFileThumbnail());\n";
        if (!config.path().isEmpty()) code += "            row.set" + property(type, config.path())
                + "(links == null ? null : links.urlPathFile());\n";
        return code;
    }

    private Edge edge(ExecutableElement method) {
        var a = method.getAnnotation(GebiChildren.class);
        TypeElement parent;
        try {
            a.parent();
            throw new IllegalArgumentException("Expected parent type");
        } catch (MirroredTypeException e) {
            parent = (TypeElement) env.getTypeUtils().asElement(e.getTypeMirror());
        }
        if (parent == null || parent.getQualifiedName().contentEquals("java.lang.Void")
                || method.getParameters().size() != 1
                || !method.getParameters().getFirst().asType().toString().equals(
                        "java.util.List<io.github.meteefilm.gebira.dao.BatchKey>")
                || !(method.getReturnType() instanceof DeclaredType list)
                || !list.asElement().toString().equals("java.util.List") || list.getTypeArguments().size() != 1
                || !(list.getTypeArguments().getFirst() instanceof DeclaredType item)
                || !env.getTypeUtils().isSameType(field(parent, a.target()).asType(), list)) {
            throw new IllegalArgumentException("Expected parent, List<BatchKey> input and matching List<T> target: " + method);
        }
        var child = (TypeElement) item.asElement();
        String[] pk = a.parentKey(), fk = a.foreignKey().length == 0 ? pk : a.foreignKey();
        if (pk.length == 0 || pk.length != fk.length || Set.of(pk).size() != pk.length || Set.of(fk).size() != fk.length)
            throw new IllegalArgumentException("Invalid @GebiChildren key lengths");
        for (int i = 0; i < pk.length; i++) {
            if (!env.getTypeUtils().isSameType(field(parent, pk[i]).asType(), field(child, fk[i]).asType()))
                throw new IllegalArgumentException("Key type mismatch: " + pk[i] + " and " + fk[i]);
        }
        return new Edge(parent, child, method.getSimpleName().toString(), a.target(), getter(pk), getter(fk),
                fileMapping(child, method.getAnnotation(GebiFile.class), true));
    }

    void generate(TypeElement dao) {
        try {
            var edges = ElementFilter.methodsIn(dao.getEnclosedElements()).stream()
                    .filter(m -> m.getAnnotation(GebiChildren.class) != null).map(this::edge).toList();
            var roots = new LinkedHashSet<TypeElement>();
            var children = new HashSet<TypeElement>();
            for (var e : edges) {
                roots.add(e.parent);
                if (!children.add(e.child)) throw new IllegalArgumentException("Repeated child type: " + e.child);
            }
            roots.removeAll(children);
            if (roots.size() != 1) throw new IllegalArgumentException("Expected one root in @GebiChildren tree");
            var root = roots.iterator().next();
            var levels = new ArrayList<TypeElement>(roots);
            var body = new StringBuilder();
            for (int i = 0; i < levels.size(); i++) {
                for (var e : edges) {
                    if (!levels.get(i).equals(e.parent)) continue;
                    String result = !e.fileMapping.isEmpty() || edges.stream().anyMatch(next -> next.parent.equals(e.child))
                            ? "var rows" + levels.size() + " = " : "";
                    body.append("        ").append(result).append("ChildBatch.attach(rows")
                            .append(i).append(", ").append(e.parentKey).append(", dao::").append(e.method)
                            .append(",\n                ").append(e.foreignKey).append(", ").append(e.parent)
                            .append("::set").append(cap(e.target)).append(");\n");
                    if (!e.fileMapping.isEmpty()) {
                        body.append("        for (var row : rows").append(levels.size()).append(") {\n")
                                .append(e.fileMapping).append("        }\n");
                    }
                    levels.add(e.child);
                }
            }
            if (levels.size() != edges.size() + 1) throw new IllegalArgumentException("Disconnected cycle in @GebiChildren");
            String pkg = env.getElementUtils().getPackageOf(dao).getQualifiedName().toString()
                    .replace(".backend.hb.dao.", ".backend.hb.service.");
            String name = dao.getSimpleName().toString().replaceFirst("DAO$", "") + "Children";
            String urls = edges.stream().anyMatch(e -> !e.fileMapping.isEmpty())
                    ? ", io.github.meteefilm.gebira.attachment.FileUrlResolver urls" : "";
            try (var out = env.getFiler().createSourceFile(pkg + "." + name, dao).openWriter()) {
                out.write("""
                        package %s;

                        import io.github.meteefilm.gebira.dao.BatchKey;
                        import io.github.meteefilm.gebira.service.ChildBatch;

                        public final class %s {
                            private %s() {}
                            public static void attach(%s dao, java.util.List<%s> rows0%s) {
                        %s    }
                        }
                        """.formatted(pkg, name, name, dao, root, urls, body));
            }
        } catch (IOException | IllegalArgumentException e) {
            env.getMessager().printMessage(Diagnostic.Kind.ERROR, e.getMessage(), dao);
        }
    }
}
