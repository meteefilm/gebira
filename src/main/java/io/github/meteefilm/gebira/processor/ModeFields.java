package io.github.meteefilm.gebira.processor;

import io.github.meteefilm.gebira.annotation.*;

import java.util.*;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.*;
import javax.lang.model.util.ElementFilter;

/** Select one source of requirements. Key validation belongs to the lookup, not this rule. */
final class ModeFields {
    private static final Set<String> PRIMITIVES = Set.of(
            "boolean", "byte", "short", "int", "long", "char", "float", "double");

    private ModeFields() {}

    // TYPE_USE annotations such as @Pattern are part of TypeMirror.toString().
    static String javaType(VariableElement field) {
        if (field.asType() instanceof javax.lang.model.type.DeclaredType type && type.getTypeArguments().isEmpty())
            return ((TypeElement) type.asElement()).getQualifiedName().toString();
        return field.asType().toString();
    }

    static String descriptions(Map<String, String> modes) {
        var labels = new StringJoiner(", ");
        modes.forEach((code, text) -> labels.add((code + " " + text.strip()).stripTrailing()));
        return labels.toString();
    }

    static boolean overrides(ExecutableElement method) {
        return method != null && method.getAnnotationMirrors().stream()
                .filter(a -> a.getAnnotationType().toString().equals(GebiMode.class.getName()))
                .flatMap(a -> a.getElementValues().keySet().stream())
                .anyMatch(n -> n.getSimpleName().contentEquals("required"));
    }

    static List<String> rules(String code, ExecutableElement method, Collection<? extends Element> fields) {
        if (overrides(method)) return List.of(method.getAnnotation(GebiMode.class).required());
        var names = new ArrayList<String>();
        if (code.equals("D") || code.equals("R")) return names;
        for (var field : fields) {
            var rule = field.getAnnotation(GebiRequired.class);
            if (rule == null) continue;
            if (rule.value().length == 0 || Arrays.stream(rule.value()).anyMatch(mode ->
                    mode.name().equals(code) || mode == GebiService.Mode.ALL && Set.of("I", "U").contains(code)))
                names.add(field.getSimpleName().toString());
        }
        return names;
    }

    static String checks(String code, List<String> required, Map<String, String> inputs,
                         String receiver, String modeExpression, Map<String, String> descriptions) {
        var names = new HashSet<String>();
        var conditions = new StringJoiner(" || ");
        for (String name : required) {
            String type = inputs.get(name);
            if (type == null) throw new IllegalArgumentException("Unknown @GebiMode input field: " + name);
            if (!names.add(name)) throw new IllegalArgumentException("Duplicate @GebiMode input field: " + name);
            if (PRIMITIVES.contains(type))
                throw new IllegalArgumentException("@GebiMode required input must use a boxed type: " + name);
            String value = receiver + "." + name + "()";
            conditions.add(value + " == null");
            if (type.equals("java.lang.String")) conditions.add(value + ".isBlank()");
        }
        if (names.isEmpty()) return "";
        descriptions.computeIfPresent(code, (key, text) -> text + " (required: " + String.join(", ", required) + ")");
        return "        if (" + modeExpression + ".equals(\"" + code + "\") && (" + conditions
                + ")) throw new RestBadRequestException();\n";
    }

    static String softDelete(ProcessingEnvironment env, TypeElement type, String receiver) {
        var setters = new StringBuilder();
        for (var field : ElementFilter.fieldsIn(type.getEnclosedElements())) {
            var rule = field.getAnnotation(GebiSoftDelete.class);
            if (rule == null) continue;
            String name = field.getSimpleName().toString();
            var column = field.getAnnotationMirrors().stream()
                    .filter(a -> a.getAnnotationType().toString().equals("jakarta.persistence.Column")).findFirst();
            if (column.isEmpty() || field.getModifiers().contains(Modifier.STATIC)
                    || field.getModifiers().contains(Modifier.FINAL)
                    || field.getAnnotationMirrors().stream().anyMatch(a -> Set.of("jakarta.persistence.Id",
                        "jakarta.persistence.EmbeddedId", "jakarta.persistence.Transient", "jakarta.persistence.Version")
                        .contains(a.getAnnotationType().toString()))
                    || column.get().getElementValues().entrySet().stream().anyMatch(e ->
                        e.getKey().getSimpleName().contentEquals("updatable") && Boolean.FALSE.equals(e.getValue().getValue())))
                throw new IllegalArgumentException("@GebiSoftDelete needs an updatable non-key column: " + name);
            String value = rule.value();
            try {
                String literal = switch (ModeFields.javaType(field)) {
                    case "java.lang.String" -> env.getElementUtils().getConstantExpression(value);
                    case "java.lang.Integer", "int" -> Integer.toString(Integer.parseInt(value));
                    case "java.lang.Long", "long" -> Long.parseLong(value) + "L";
                    case "java.lang.Boolean", "boolean" -> {
                        if (!value.equals("true") && !value.equals("false")) throw new IllegalArgumentException();
                        yield value;
                    }
                    default -> throw new IllegalArgumentException();
                };
                setters.append(receiver).append(".set").append(Character.toUpperCase(name.charAt(0)))
                        .append(name.substring(1)).append("(").append(literal).append("); ");
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Invalid @GebiSoftDelete constant or type for " + name);
            }
        }
        return setters.toString().strip();
    }
}
