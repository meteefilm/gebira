package io.github.meteefilm.gebira.processor;

import io.github.meteefilm.gebira.annotation.*;

import java.util.*;
import javax.lang.model.element.*;
import javax.lang.model.type.TypeKind;
import javax.lang.model.util.ElementFilter;

/** Resolve write hooks during compilation; generated code calls typed methods directly. */
final class WriteHooks {
    record Calls(String beforeData, String beforeRow, String after) {}
    private record Hook(String name, boolean after, boolean row, String data, Set<String> modes,
                        boolean allStandard, boolean wildcard, String call) {}

    private final List<Hook> hooks = new ArrayList<>();
    private final Set<String> matched = new HashSet<>();
    private final Set<String> standard = new LinkedHashSet<>();
    private final String dataName;
    private final String dataType;
    private final String entityType;

    WriteHooks(TypeElement service, GebiService api, Map<String, String> vars, StringBuilder declarations) {
        dataName = vars.get("prefix") + "Data";
        dataType = vars.get("dtoPackage") + "." + vars.get("prefix") + "Crud." + dataName;
        entityType = vars.get("entityType");
        CrudOptions.modes(api).forEach(m -> standard.add(m.name()));
        var names = new HashSet<String>();
        for (var method : ElementFilter.methodsIn(service.getEnclosedElements())) {
            var before = method.getAnnotation(GebiBefore.class);
            var after = method.getAnnotation(GebiAfter.class);
            if (before == null && after == null) continue;
            var target = RouteHooks.target(method);
            if (!target.writes()) continue;
            String name = method.getSimpleName().toString();
            var params = method.getParameters();
            if (target.wildcard() && method.getReturnType().getKind() != TypeKind.VOID) continue;
            if (before != null && after != null || method.getAnnotation(GebiMode.class) != null
                    || method.getAnnotation(GebiApi.class) != null || !names.add(name)
                    || !method.getModifiers().contains(Modifier.PROTECTED)
                    || method.getModifiers().contains(Modifier.STATIC) || method.getReturnType().getKind() != TypeKind.VOID
                    || params.size() > 2 || !method.getTypeParameters().isEmpty()
                    || Set.of("beforeInsert", "afterMapping", "validateInput", "validateMapping", "deactivate").contains(name))
                throw new IllegalArgumentException("Expected a unique protected void write hook: " + name);
            var selected = Set.of(before != null ? before.mode() : after.mode());
            boolean all = selected.contains("ALL");
            if (all && selected.size() != 1) throw new IllegalArgumentException("Use ALL on its own: " + name);
            if (all) selected = Set.of();
            boolean row = !params.isEmpty() && ModeFields.javaType(params.getFirst()).equals(entityType);
            if (params.size() == 2 && !row) throw new IllegalArgumentException("Expected (entity, data): " + name);
            String input = null;
            if (params.size() > (row ? 1 : 0)) {
                var parameter = params.getLast();
                input = parameter.asType().getKind() == TypeKind.ERROR
                        ? parameter.asType().toString() : ModeFields.javaType(parameter);
                if (input.equals(dataName) || input.equals(vars.get("prefix") + "Crud." + dataName)) input = dataType;
            }
            if (target.wildcard() && input != null && !input.equals(dataType)
                    && !RouteHooks.hasModeData(service, input)) continue;
            String args = row ? "row" : "";
            String signature = row ? entityType + " row" : "";
            if (input != null) {
                args += row ? ", d" : "d";
                signature += (row ? ", " : "") + (input.equals(dataType) ? dataName : input) + " d";
            }
            declarations.append("    protected abstract void ").append(name).append("(").append(signature).append(");\n");
            hooks.add(new Hook(name, after != null, row, input, selected, all, target.wildcard(), name + "(" + args + "); "));
        }
    }

    Calls bind(String code, boolean hasRow, String beanType) {
        String input = beanType == null ? dataType : beanType;
        var data = new StringBuilder();
        var row = new StringBuilder();
        var after = new StringBuilder();
        for (var hook : hooks) {
            boolean explicit = hook.modes.contains(code) || hook.allStandard && standard.contains(code);
            if (!explicit && (hook.allStandard || !hook.modes.isEmpty())) continue;
            if (hook.row && !hasRow || hook.data != null && !hook.data.equals(input)) {
                if (explicit) throw new IllegalArgumentException("Incompatible hook " + hook.name + " for mode " + code);
                continue;
            }
            matched.add(hook.name);
            (hook.after ? after : hook.row ? row : data).append(hook.call);
        }
        return new Calls(data.toString().strip(), row.toString().strip(), after.toString().strip());
    }

    void validate(Set<String> modes) {
        for (var hook : hooks) {
            for (var code : hook.modes) if (!modes.contains(code))
                throw new IllegalArgumentException("Unknown hook mode " + code + ": " + hook.name);
            if (!hook.wildcard && !matched.contains(hook.name)) throw new IllegalArgumentException("No compatible mode for hook " + hook.name);
        }
    }
}
