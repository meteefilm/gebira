package io.github.meteefilm.gebira.processor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;
import javax.annotation.processing.ProcessingEnvironment;

/** Emits the runtime contract from the same selection used to generate input validation. */
final class ModeDocumentation {
    private static final String PACKAGE = "io.github.meteefilm.gebira.openapi.";
    private final ProcessingEnvironment env;
    private final List<String> modes = new ArrayList<>();

    ModeDocumentation(ProcessingEnvironment env) { this.env = env; }

    void add(String code, String dataType, Collection<String> required, Collection<String> fields, String example) {
        modes.add("@" + PACKAGE + "ModeSpec(code = " + literal(code) + ", dataType = " + dataType + ".class"
                + ", required = " + array(required) + ", fields = " + array(fields)
                + (example.isBlank() ? "" : ", example = " + literal(example)) + ")");
    }

    String annotation() {
        return "@" + PACKAGE + "ModeContract({" + String.join(",\n        ", modes) + "})";
    }

    private String literal(String value) {
        return env.getElementUtils().getConstantExpression(value);
    }

    private String array(Collection<String> values) {
        return values.stream().map(this::literal).collect(Collectors.joining(", ", "{", "}"));
    }
}
