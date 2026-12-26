package io.github.meteefilm.gebira.processor;

import io.github.meteefilm.gebira.annotation.*;

import java.util.*;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.VariableElement;

/** Generates only declared output columns, never request inputs. */
final class FileFields {
    private static final String URI = "@io.swagger.v3.oas.annotations.media.Schema(format = \"uri\", "
            + "accessMode = io.swagger.v3.oas.annotations.media.Schema.AccessMode.READ_ONLY) String ";
    private final Set<String> names = new HashSet<>();
    private final StringBuilder fields = new StringBuilder();
    private final StringBuilder values = new StringBuilder();
    private final StringBuilder setup = new StringBuilder();
    private final StringBuilder copies = new StringBuilder();

    private void add(String name, String type, String expression) {
        if (!SourceVersion.isIdentifier(name) || SourceVersion.isKeyword(name)
                || Set.of("clone", "finalize", "getClass", "hashCode", "notify", "notifyAll",
                          "toString", "wait").contains(name) || !names.add(name)) {
            throw new IllegalArgumentException("Invalid or duplicate @GebiFile output: " + name);
        }
        fields.append(",\n        ").append(type).append(name);
        values.append(", ").append(expression);
        copies.append(", ").append(name);
    }

    static boolean explicitOutput(VariableElement field) {
        return field.getAnnotationMirrors().stream().anyMatch(a -> a.getAnnotationType().toString()
                .equals("com.fasterxml.jackson.annotation.JsonProperty") && a.getElementValues().isEmpty());
    }

    void configure(GebiFile api, List<VariableElement> columns, Map<String, String> vars) {
        String key = vars.get("key");
        names.add(key);
        // Explicitly expose extra JSON properties, never infer display text from column order.
        for (var field : columns) {
            String name = field.getSimpleName().toString();
            if (name.equals(key) || field.getModifiers().contains(Modifier.STATIC)) continue;
            if (explicitOutput(field)) {
                add(name, field.asType() + " ", "row.get" + Character.toUpperCase(name.charAt(0)) + name.substring(1) + "()");
            }
        }
        boolean extra = !"java.lang.Void".equals(vars.get("extra"));
        if (extra) names.add("extra");
        String[] sources = api == null ? new String[0] : api.source();
        String[] aliases = api == null ? new String[0] : api.url();
        if ((api != null && sources.length == 0) || (aliases.length != 0 && aliases.length != sources.length)) {
            throw new IllegalArgumentException("@GebiFile requires sources and matching url count");
        }
        var used = new HashSet<String>();
        for (int i = 0; i < sources.length; i++) {
            String source = sources[i];
            if (!used.add(source) || columns.stream().noneMatch(f -> f.getSimpleName().contentEquals(source)
                    && !f.getModifiers().contains(Modifier.STATIC) && f.asType().toString().equals("java.lang.String"))) {
                throw new IllegalArgumentException("Expected unique String @GebiFile source: " + source);
            }
            String alias = aliases.length == 0 ? "" : aliases[i];
            boolean single = sources.length == 1 && alias.isEmpty();
            String url = single ? "urlFile" : alias.isEmpty() ? source + "Url" : alias;
            String getter = "row.get" + Character.toUpperCase(source.charAt(0)) + source.substring(1) + "()";
            String file = "file" + i;
            setup.append("        var ").append(file).append(" = attachmentUrls.output(").append(getter).append(");\n");
            if (source.equals(key)) vars.put("keyValue", file + ".name()");
            else add(source, "String ", file + ".name()");
            add(url, URI, file + ".url()");
            if (api.thumbnail()) add(single ? "urlThumbnail" : url + "Thumbnail", URI, file + ".thumbnail()");
        }
        if (vars.containsKey("childTarget")) {
            add(vars.get("childTarget"), vars.get("childType") + " ", "children");
        }
        vars.put("fileFields", fields.toString());
        vars.put("fileSetup", setup.toString());
        vars.put("fileValues", values.toString() + (extra ? ", null" : ""));
        vars.put("fileInjection", api == null ? "" : "    @org.springframework.beans.factory.annotation.Autowired\n"
                + "    private io.github.meteefilm.gebira.attachment.FileUrlResolver attachmentUrls;\n\n");
        vars.put("extraField", extra ? ", " + vars.get("extra") + " extra" : "");
        vars.put("extraMethod", extra ? "\n    public " + vars.get("view") + " withExtra(" + vars.get("extra")
                + " value) {\n        return new " + vars.get("view") + "(" + key + copies
                + ", value);\n    }\n" : "");
    }
}
