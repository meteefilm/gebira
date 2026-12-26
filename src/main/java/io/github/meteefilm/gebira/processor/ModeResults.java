package io.github.meteefilm.gebira.processor;

import io.github.meteefilm.gebira.annotation.*;

import java.util.*;
import javax.lang.model.element.*;
import javax.lang.model.type.*;

/** Compile-time response mapping shared by both UPDATE templates. */
final class ModeResults {
    private final String entity;
    private final String key;
    private final Set<String> custom = new LinkedHashSet<>();
    private final StringJoiner description = new StringJoiner(", ");

    ModeResults(String entity, String key, Collection<String> modes) {
        this.entity = entity;
        this.key = key;
        for (String mode : modes)
            description.add(mode + " â†’ " + (Set.of("D", "R").contains(mode) ? "null" : "PK"));
    }

    String register(ExecutableElement method) {
        var result = method.getReturnType();
        String type = result.toString();
        String label;
        if (result.getKind() == TypeKind.VOID) label = "null";
        else if (type.equals(entity)) label = "PK";
        else if (result instanceof DeclaredType declared && declared.getTypeArguments().isEmpty()
                && declared.asElement() instanceof TypeElement dto
                && (dto.getKind() == ElementKind.RECORD || dto.getKind() == ElementKind.CLASS)
                && !type.equals("java.lang.Object") && dto.getAnnotationMirrors().stream()
                    .noneMatch(a -> a.getAnnotationType().toString().equals("jakarta.persistence.Entity"))) {
            custom.add(type);
            label = dto.getSimpleName().toString();
        } else throw new IllegalArgumentException("Expected void, mapped entity or concrete DTO: " + method.getSimpleName());
        description.add(method.getAnnotation(GebiMode.class).value() + " â†’ " + label);
        return type;
    }

    String call(String type, String call, String target) {
        String assign = target + " = ";
        if (type.equals("void")) return call + ";";
        return assign + (type.equals(entity) ? "resultKey(" + call + ")" : call) + ";";
    }

    String dataType() { return custom.isEmpty() ? key : "Object"; }

    String data() {
        var types = new StringJoiner(", ");
        types.add(key + ".class");
        custom.forEach(type -> types.add(type + ".class"));
        types.add("io.github.meteefilm.gebira.web.NullResult.class");
        // A concrete component here makes springdoc add a sibling $ref that disallows null.
        return "@Schema(description = \"" + description + "\", anyOf = {" + types + "}) Object data";
    }
}