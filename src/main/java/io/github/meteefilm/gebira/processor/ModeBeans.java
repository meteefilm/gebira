package io.github.meteefilm.gebira.processor;

import io.github.meteefilm.gebira.annotation.*;

import java.util.*;
import javax.lang.model.element.*;

/** Generate a closed set of data types selected by the operation's enum, never by a client class name. */
final class ModeBeans {
    private final String prefix;
    private final Map<String, String> vars;
    private final ModeDocumentation documentation;
    private final Set<String> types = new LinkedHashSet<>();
    private final StringBuilder cases = new StringBuilder();
    private final StringBuilder dispatch = new StringBuilder();

    ModeBeans(String prefix, Map<String, String> vars, ModeDocumentation documentation) {
        this.prefix = prefix;
        this.vars = vars;
        this.documentation = documentation;
    }

    void add(ExecutableElement method, TypeElement bean, boolean rowMode, Map<String, VariableElement> keys,
             Map<String, String> descriptions, StringBuilder hooks, ModeResults results, String result, WriteHooks.Calls calls) {
        String name = method.getSimpleName().toString();
        String code = method.getAnnotation(GebiMode.class).value();
        String type = bean.getQualifiedName().toString();
        var inputs = new LinkedHashMap<String, String>();
        bean.getRecordComponents().forEach(c -> inputs.put(c.getSimpleName().toString(), c.asType().toString()));
        var required = new ArrayList<>(ModeFields.rules(code, method, bean.getRecordComponents()));
        if (rowMode) {
            keys.forEach((key, field) -> {
                if (!ModeFields.javaType(field).equals(inputs.get(key)))
                    throw new IllegalArgumentException("Custom record needs matching lookup key: " + key);
                if (!required.contains(key)) required.add(key);
            });
        }
        documentation.add(code, type, required, inputs.keySet(), method.getAnnotation(GebiMode.class).example());
        types.add(type + ".class");
        cases.append("                case ").append(code).append(" -> ").append(type).append(".class;\n");
        descriptions.computeIfPresent(code, (k, label) -> label + " [" + bean.getSimpleName() + "]");
        dispatch.append("        if (request.mode().name().equals(\"").append(code).append("\")) {\n")
                .append("            if (!(request.data() instanceof ").append(type)
                .append(" d)) throw new RestBadRequestException();\n")
                .append(ModeFields.checks(code, required, inputs, "d", "request.mode().name()", descriptions).indent(4));
        if (rowMode) dispatch.append(vars.get("keyPatterns"));
        if (!calls.beforeData().isEmpty()) dispatch.append("            ").append(calls.beforeData()).append("\n");
        if (rowMode) {
            hooks.append("    protected abstract ").append(result).append(" ").append(name).append("(").append(vars.get("entity"))
                    .append(" row, ").append(type).append(" d);\n");
            dispatch.append("            var row = findEntityById(").append(vars.get("key"))
                    .append(").orElse(null);\n            if (row == null) throw new io.github.meteefilm.gebira.web.WriteFailureException();\n")
                    .append(calls.beforeRow().isEmpty() ? "" : "            " + calls.beforeRow() + "\n")
                    .append("            ").append(results.call(result, name + "(row, d)", "var value")).append("\n")
                    .append(code.equals("D") ? "" : vars.get("updateAudit").indent(4))
                    .append(code.equals("D") ? "" : "            update(row);\n");
        } else {
            boolean actor = method.getParameters().size() == 2;
            hooks.append("    protected abstract ").append(result).append(" ").append(name).append("(")
                    .append(type).append(" d").append(actor ? ", String actor" : "").append(");\n");
            dispatch.append("            ").append(results.call(result, name + (actor ? "(d, actor)" : "(d)"), "var value")).append("\n");
        }
        if (!calls.after().isEmpty()) dispatch.append("            ").append(calls.after()).append("\n");
        dispatch.append(result.equals("void") ? "            return success(null);\n" : "            return success(value);\n");
        dispatch.append("        }\n");
    }

    void finish() {
        String required = "@Schema(requiredMode = Schema.RequiredMode.REQUIRED)";
        if (types.isEmpty()) {
            vars.put("beanDispatch", "        var d = request.data();\n");
            vars.put("changeDto", "public record " + prefix + "Change(" + required + " " + prefix
                    + "Mode mode, " + required + " " + prefix + "Data data) {}");
            return;
        }
        vars.put("beanDispatch", dispatch + "        if (!(request.data() instanceof " + prefix
                + "Data d)) throw new RestBadRequestException();\n");
        vars.put("changeDto", """
                @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using = %1$sChangeReader.class)
                    public record %1$sChange(
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) %1$sMode mode,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, anyOf = {%1$sData.class, %2$s}) Object data) {
                        @Override public String toString() { return "[redacted]"; }
                    }

                """.formatted(prefix, String.join(", ", types)) + reader(prefix + "Change", prefix + "Mode", prefix + "Data"));
    }

    private String reader(String request, String mode, String data) {
        return """
                    public static final class %1$sReader extends com.fasterxml.jackson.databind.JsonDeserializer<%1$s> {
                        @Override public %1$s deserialize(com.fasterxml.jackson.core.JsonParser p,
                                com.fasterxml.jackson.databind.DeserializationContext context) throws java.io.IOException {
                            var body = context.readTree(p);
                            if (!body.path("mode").isTextual() || !body.path("data").isObject())
                                return context.reportInputMismatch(%1$s.class, "Expected mode and data");
                            var mode = context.readTreeAsValue(body.get("mode"), %2$s.class);
                            if (mode == null) return context.reportInputMismatch(%1$s.class, "Unknown mode");
                            Class<?> type = switch (mode) {
                %4$s                default -> %3$s.class;
                            };
                            return new %1$s(mode, context.readTreeAsValue(body.get("data"), type));
                        }
                    }
                """.formatted(request, mode, data, cases);
    }
}
