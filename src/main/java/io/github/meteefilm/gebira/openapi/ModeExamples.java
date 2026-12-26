package io.github.meteefilm.gebira.openapi;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Builds illustrative input values using the actual schema and explicit developer examples. */
final class ModeExamples {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern TOKEN = Pattern.compile("(\\\\d|\\\\w|\\[[^]]+]|[A-Za-z0-9_-])(?:\\{(\\d+)(?:,\\d*)?}|([+*?]))?");
    private ModeExamples() {}

    static Map<String, Map<String, Object>> build(ModeSpec mode, ObjectSchema data, Map<String, Schema> schemas) {
        var override = override(mode);
        Map<String, Schema> properties = data.getProperties() == null ? Map.of() : data.getProperties();
        if (!properties.keySet().containsAll(override.keySet()))
            throw new IllegalArgumentException("Example for mode " + mode.code() + " contains unknown data fields");
        var minimal = new LinkedHashMap<String, Object>();
        var full = new LinkedHashMap<String, Object>();
        properties.forEach((name, property) -> {
            Object value = override.containsKey(name) ? override.get(name) : sample(property, schemas, 0);
            full.put(name, value);
            if (mode.required().length > 0 && List.of(mode.required()).contains(name)) minimal.put(name, value);
        });
        var output = new LinkedHashMap<String, Map<String, Object>>();
        output.put("Minimal", envelope(mode.code(), minimal));
        if (!full.equals(minimal)) output.put("Full", envelope(mode.code(), full));
        return output;
    }

    private static Map<String, Object> override(ModeSpec mode) {
        if (mode.example().isBlank()) return Map.of();
        try {
            Map<String, Object> result = JSON.readValue(mode.example(), new TypeReference<>() {});
            if (result == null) throw new IllegalArgumentException("Expected a JSON object");
            return result;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Expected a JSON data object in @GebiMode.example for " + mode.code(), ex);
        }
    }

    private static Map<String, Object> envelope(String code, Map<String, Object> data) {
        var request = new LinkedHashMap<String, Object>();
        request.put("mode", code);
        request.put("data", data);
        return request;
    }

    private static Object sample(Schema<?> input, Map<String, Schema> schemas, int depth) {
        if (depth > 5 || input == null) return null;
        if (input.getExample() != null) return input.getExample();
        var property = ModeOpenApiCustomizer.resolve(input, schemas);
        if (property == null) return null;
        if (property.getExample() != null) return property.getExample();
        if (property.getEnum() != null && !property.getEnum().isEmpty()) return property.getEnum().getFirst();
        return switch (type(property)) {
            case "null" -> null;
            case "boolean" -> true;
            case "integer" -> number(property).longValue();
            case "number" -> number(property);
            case "array" -> {
                var value = sample(property.getItems(), schemas, depth + 1);
                yield value == null ? List.of() : List.of(value);
            }
            case "object" -> {
                var fields = new LinkedHashMap<String, Object>();
                if (property.getProperties() != null) property.getProperties().forEach((key, value) ->
                        fields.put(String.valueOf(key), sample((Schema<?>) value, schemas, depth + 1)));
                yield fields;
            }
            default -> text(property);
        };
    }

    private static String type(Schema<?> schema) {
        if (schema.getType() != null) return schema.getType();
        // OpenAPI 3.1 stores JSON Schema types in a set, including nullable unions.
        if (schema.getTypes() != null) {
            for (String candidate : List.of("integer", "number", "boolean", "array", "object", "string")) {
                if (schema.getTypes().contains(candidate)) return candidate;
            }
            if (schema.getTypes().contains("null")) return "null";
        }
        if (schema.getProperties() != null) return "object";
        if (schema.getItems() != null) return "array";
        String format = schema.getFormat();
        if ("int32".equals(format) || "int64".equals(format)) return "integer";
        if ("float".equals(format) || "double".equals(format)) return "number";
        return "string";
    }

    private static BigDecimal number(Schema<?> schema) {
        BigDecimal value = BigDecimal.ONE;
        if (schema.getMinimum() != null && value.compareTo(schema.getMinimum()) < 0) value = schema.getMinimum();
        if (Boolean.TRUE.equals(schema.getExclusiveMinimum()) && schema.getMinimum() != null
                && value.compareTo(schema.getMinimum()) == 0) value = value.add(BigDecimal.ONE);
        if (schema.getMaximum() != null && value.compareTo(schema.getMaximum()) > 0) value = schema.getMaximum();
        return value;
    }

    private static String text(Schema<?> schema) {
        String format = schema.getFormat();
        String value = switch (format == null ? "" : format) {
            case "date" -> "2026-01-01";
            case "date-time" -> "2026-01-01T00:00:00Z";
            case "time" -> "00:00:00";
            case "email" -> "user@example.com";
            case "uuid" -> "00000000-0000-4000-8000-000000000001";
            case "uri", "url" -> "https://example.com";
            case "password" -> "Example-123";
            default -> "sample";
        };
        if (schema.getPattern() != null) {
            value = patternSample(schema.getPattern(), value);
        } else {
            if (schema.getMinLength() != null && value.length() < schema.getMinLength())
                value += "x".repeat(Math.min(1024, schema.getMinLength() - value.length()));
            if (schema.getMaxLength() != null && value.length() > schema.getMaxLength())
                value = value.substring(0, schema.getMaxLength());
        }
        return value;
    }

    /** Handles common literal alternatives, character classes and fixed lengths without an external generator. */
    private static String patternSample(String expression, String fallback) {
        try {
            Pattern pattern = Pattern.compile(expression);
            if (pattern.matcher(fallback).matches()) return fallback;
            String expressionBody = expression.replaceFirst("^\\^", "").replaceFirst("\\$$", "");
            for (String option : expressionBody.split("\\|")) {
                var match = TOKEN.matcher(option);
                var value = new StringBuilder();
                int position = 0;
                while (match.find() && match.start() == position) {
                    String token = match.group(1);
                    int count = match.group(2) == null ? 1 : Math.min(1024, Integer.parseInt(match.group(2)));
                    String letter = token.startsWith("[") || token.startsWith("\\")
                            ? List.of("1", "0", "A", "a", "X", "x", "-", "_").stream()
                                .filter(candidate -> Pattern.matches(token, candidate)).findFirst().orElse("")
                            : token;
                    value.append(letter.repeat(count));
                    position = match.end();
                    if (position == option.length()) break;
                }
                if (position == option.length() && pattern.matcher(value.toString()).matches()) return value.toString();
            }
            for (String candidate : List.of("A", "01", "1", "ABC", "abc", "20260101", "sample"))
                if (pattern.matcher(candidate).matches()) return candidate;
        } catch (PatternSyntaxException | NumberFormatException ex) {
            // A developer-provided example can cover more complex expression syntax.
        }
        return fallback;
    }
}
