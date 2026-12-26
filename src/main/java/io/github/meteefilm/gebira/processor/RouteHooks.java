package io.github.meteefilm.gebira.processor;

import io.github.meteefilm.gebira.annotation.*;

import java.io.IOException;
import java.util.*;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.*;
import javax.lang.model.type.*;
import javax.lang.model.util.ElementFilter;

/** Bind read and custom routes after javac has resolved generated DTOs. */
final class RouteHooks {
    private static final String BASE = "io.github.meteefilm.gebira.web.";
    private static final String BAD = "throw new io.github.meteefilm.gebira.web.RestBadRequestException();";
    record Target(Set<String> methods, Set<String> modes) {
        boolean wildcard() { return methods.isEmpty() && modes.isEmpty(); }
        boolean writes() { return wildcard() || methods.contains("UPDATE") || !modes.isEmpty(); }
        boolean selects(String route) { return wildcard() || methods.contains(route); }
    }

    static Target target(ExecutableElement method) {
        var b = method.getAnnotation(GebiBefore.class);
        var a = method.getAnnotation(GebiAfter.class);
        if (a == null && b == null) return null;
        if (a != null && b != null) throw new IllegalArgumentException("Choose Before or After on " + method);
        return b != null ? new Target(Set.of(b.method()), Set.of(b.mode()))
                : new Target(Set.of(a.method()), Set.of(a.mode()));
    }

    static boolean hasModeData(TypeElement service, String input) {
        return ElementFilter.methodsIn(service.getEnclosedElements()).stream()
                .filter(m -> m.getAnnotation(GebiMode.class) != null)
                .anyMatch(m -> m.getParameters().stream().anyMatch(p -> p.asType().toString().equals(input)));
    }

    static void validateSelectors(TypeElement service, GebiService api) {
        var ops = CrudOptions.operations(api);
        var names = new HashSet<String>();
        ops.forEach(op -> names.add(op.name()));
        var methods = ElementFilter.methodsIn(service.getEnclosedElements());
        for (var method : methods) {
            var route = method.getAnnotation(GebiApi.class);
            if (route != null) names.add(route.name());
        }
        for (var method : methods) {
            var t = target(method);
            if (t == null) continue;
            if (!method.getModifiers().contains(Modifier.PROTECTED) || method.getModifiers().contains(Modifier.STATIC)
                    || method.getModifiers().contains(Modifier.FINAL) || !method.getTypeParameters().isEmpty()
                    || method.getAnnotation(GebiApi.class) != null || method.getAnnotation(GebiMode.class) != null)
                throw new IllegalArgumentException("Expected protected instance hook: " + method);
            for (var name : t.methods)
                if (!names.contains(name) || name.equals("CHILDREN"))
                    throw new IllegalArgumentException("Unknown hook method " + name + " on " + method);
            if (!t.modes.isEmpty() && !ops.contains(GebiService.Operation.UPDATE))
                throw new IllegalArgumentException("Hook mode requires generated UPDATE: " + method);
        }
    }

    static String bridge(TypeElement service) { return service.getQualifiedName() + "ApiHooks"; }

    static boolean active(TypeElement service, String name) {
        for (var method : ElementFilter.methodsIn(service.getEnclosedElements())) {
            var t = target(method);
            if (t != null && t.selects(name)) return true;
        }
        return false;
    }

    // Hooks are protected. A package-local call site also works for services without a generated base.
    static void placeholders(Map<String,String> vars, TypeElement service, String operation) {
        String key = operation.equals("FIND") ? "Find" : "List";
        boolean on = active(service, operation);
        String self = "(" + service.getQualifiedName() + ") this";
        vars.put("before" + key, on ? "        " + bridge(service) + ".before" + key + "(" + self + ", request);\n" : "");
        vars.put("open" + key, on ? bridge(service) + ".after" + key + "(" + self + ", " : "");
        vars.put("close" + key, on ? ")" : "");
    }

    private final TypeElement service;
    private final ProcessingEnvironment env;
    private final StringBuilder source = new StringBuilder();

    RouteHooks(TypeElement service, ProcessingEnvironment env) {
        this.service = service;
        this.env = env;
    }

    private static String raw(TypeMirror type) {
        return type instanceof DeclaredType d ? ((TypeElement)d.asElement()).getQualifiedName().toString() : "";
    }

    private static TypeMirror field(TypeMirror type, String name) {
        if (!(type instanceof DeclaredType d)) return null;
        for (var f : ElementFilter.fieldsIn(d.asElement().getEnclosedElements()))
            if (f.getSimpleName().contentEquals(name)) return f.asType();
        return null;
    }

    private static boolean same(TypeMirror type, TypeMirror other) {
        return type != null && other != null && type.toString().equals(other.toString());
    }

    void add(String route, ExecutableElement api, boolean generated) {
        if (!active(service, route)) return;
        var request = api.getParameters().getFirst().asType();
        if (!(request instanceof DeclaredType) || !(api.getReturnType() instanceof DeclaredType result))
            throw new IllegalArgumentException("Hook requires declared request and response types: " + api);
        TypeMirror inner = field(request, "data");
        String accessor = ((DeclaredType)request).asElement().getKind() == ElementKind.RECORD ? ".data()" : ".getData()";
        String type = raw(result);
        boolean rawList = type.equals("java.util.List");
        boolean wrappedList = type.equals(BASE + "ListRes");
        boolean wrappedFind = type.equals(BASE + "FindRes");
        boolean list = rawList || wrappedList || generated && route.equals("LIST");
        boolean find = wrappedFind || generated && route.equals("FIND");
        TypeMirror row = result;
        if (rawList || wrappedList || wrappedFind) {
            if (result.getTypeArguments().size() != 1)
                throw new IllegalArgumentException("Hook requires an explicit response item type: " + api);
            row = result.getTypeArguments().getFirst();
        }
        else if (list) row = ((DeclaredType)field(result, "dataList")).getTypeArguments().getFirst();
        else if (find) row = field(result, "data");
        String owner = service.getQualifiedName().toString();
        var before = new StringBuilder();
        var after = new StringBuilder();
        for (var hook : ElementFilter.methodsIn(service.getEnclosedElements())) {
            var t = target(hook);
            if (t == null || !t.selects(route)) continue;
            boolean pre = hook.getAnnotation(GebiBefore.class) != null;
            var params = hook.getParameters();
            boolean empty = params.isEmpty();
            TypeMirror arg = empty ? null : params.getFirst().asType();
            boolean batch = list && arg instanceof DeclaredType d && raw(d).equals("java.util.List")
                    && d.getTypeArguments().size() == 1 && same(d.getTypeArguments().getFirst(), row);
            var ret = hook.getReturnType();
            boolean returns = ret.getKind() != TypeKind.VOID;
            boolean valid = params.size() <= 1 && (pre
                    ? !returns && (empty || same(arg, request) || same(arg, inner))
                    : (empty || batch || same(arg, row)) && (!returns || same(ret, arg)));
            if (!valid) {
                if (t.wildcard()) continue;
                throw new IllegalArgumentException("Incompatible hook " + hook + " for " + route);
            }
            String call = "service." + hook.getSimpleName();
            if (empty) {
                (pre ? before : after).append("        ").append(call).append("();\n");
            } else if (pre) {
                String data = same(arg, request) ? "request" : "request" + accessor;
                before.append("        if (").append(data).append(" == null) ").append(BAD).append("\n")
                        .append("        ").append(call).append("(").append(data).append(");\n");
            } else if (list && !batch) {
                after.append(returns ? "        rows.replaceAll(item -> java.util.Objects.requireNonNull(" + call + "(item)));\n"
                        : "        rows.forEach(service::" + hook.getSimpleName() + ");\n");
            } else {
                String variable = list ? "rows" : "value";
                String invocation = call + "(" + variable + ")";
                if (returns) invocation = variable + " = " + (list ? "new java.util.ArrayList<>(" : "java.util.Objects.requireNonNull(") + invocation + ")";
                after.append("        ").append(invocation).append(";\n");
            }
        }
        if (!generated) {
            source.append("    public static ").append(result).append(" invoke_").append(route)
                    .append("(").append(owner).append(" service, ").append(request).append(" request) {\n")
                    .append("        io.github.meteefilm.gebira.security.AuthContext.requireAccess(\"").append(route).append("\");\n")
                    .append("        before_").append(route).append("(service, request);\n")
                    .append("        return after_").append(route).append("(service, service.")
                    .append(api.getSimpleName()).append("(request));\n    }\n");
        }
        String suffix = generated ? (find ? "Find" : "List") : "_" + route;
        String visibility = generated ? "    static " : "    public static ";
        source.append(visibility).append("void before").append(suffix).append("(").append(owner).append(" service, ")
                .append(request).append(" request) {\n        if (request == null) ").append(BAD).append("\n").append(before).append("    }\n");
        source.append(visibility).append(result).append(" after").append(suffix).append("(").append(owner)
                .append(" service, ").append(result).append(" response) {\n");
        if (!after.isEmpty()) {
            source.append("        if (response == null) return null;\n");
            if (list && !rawList || find)
                source.append("        if (!Integer.valueOf(0).equals(response.getErrorcode())) return response;\n");
            if (list) {
                source.append("        var rows = new java.util.ArrayList<>(").append(rawList ? "response" : "response.getDataList()").append(");\n")
                        .append(after);
                if (rawList) source.append("        return rows;\n");
                else if (wrappedList) source.append("        return new ").append(result)
                        .append("(rows, response.getTotalCount() == response.getDataList().size() ? rows.size() : response.getTotalCount());\n");
                else source.append("        return new ").append(result).append("(rows);\n");
            } else {
                source.append("        var value = ").append(find ? "response.getData()" : "response")
                        .append(";\n        if (value == null) return response;\n").append(after);
                if (wrappedFind) source.append("        return new ").append(result).append("(value, response.getTotalCount());\n");
                else if (find) source.append("        response.setData(value);\n        return response;\n");
                else source.append("        return value;\n");
            }
        } else source.append("        return response;\n");
        source.append("    }\n");
    }

    void emit() throws IOException {
        if (source.isEmpty()) return;
        var file = env.getFiler().createSourceFile(bridge(service), service);
        try (var writer = file.openWriter()) {
            writer.write("package " + env.getElementUtils().getPackageOf(service).getQualifiedName() + ";\n\npublic final class "
                    + service.getSimpleName() + "ApiHooks {\n" + source + "}\n");
        }
    }
}
