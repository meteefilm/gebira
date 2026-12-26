package io.github.meteefilm.gebira.processor;

import io.github.meteefilm.gebira.annotation.*;

import java.util.*;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.VariableElement;

/** Validates and emits the opt-in predicates of an entity projection search. */
final class ProjectionFilters {
    private static final Map<String, String> BOXED = Map.of(
            "byte", "java.lang.Byte", "short", "java.lang.Short", "int", "java.lang.Integer",
            "long", "java.lang.Long", "float", "java.lang.Float", "double", "java.lang.Double",
            "boolean", "java.lang.Boolean", "char", "java.lang.Character");
    private static final Set<String> ORDERED = Set.of(
            "java.lang.Byte", "java.lang.Short", "java.lang.Integer", "java.lang.Long",
            "java.lang.Float", "java.lang.Double", "java.math.BigDecimal", "java.math.BigInteger",
            "java.util.Date", "java.sql.Date", "java.sql.Timestamp", "java.sql.Time",
            "java.time.LocalDate", "java.time.LocalTime", "java.time.LocalDateTime",
            "java.time.Instant", "java.time.OffsetDateTime", "java.time.OffsetTime", "java.time.ZonedDateTime");
    private static final Set<String> OTHER_SCALARS = Set.of(
            "java.lang.String", "java.lang.Boolean", "java.lang.Character", "java.util.UUID");
    private static final Set<String> UNSUPPORTED_ANNOTATIONS = Set.of(
            "com.fasterxml.jackson.annotation.JsonIgnore", "jakarta.persistence.Lob",
            "jakarta.persistence.Transient", "jakarta.persistence.Convert",
            "jakarta.persistence.Embedded", "jakarta.persistence.EmbeddedId");

    private enum Operator {
        GT("Gt", "gtIfPresent"), GE("Ge", "geIfPresent"),
        LT("Lt", "ltIfPresent"), LE("Le", "leIfPresent"),
        BETWEEN("From", "betweenIfPresent"), IN("In", "inIfPresent"),
        IS_NULL("IsNull", "isNullIfPresent");

        final String suffix;
        final String method;

        Operator(String suffix, String method) {
            this.suffix = suffix;
            this.method = method;
        }
    }

    private static Map<Operator, String[]> declared(ListOptions api) {
        var result = new EnumMap<Operator, String[]>(Operator.class);
        result.put(Operator.GT, api.gt());
        result.put(Operator.GE, api.ge());
        result.put(Operator.LT, api.lt());
        result.put(Operator.LE, api.le());
        result.put(Operator.BETWEEN, api.between());
        result.put(Operator.IN, api.in());
        result.put(Operator.IS_NULL, api.isNull());
        return result;
    }

    static boolean present(ListOptions api) {
        return declared(api).values().stream().anyMatch(fields -> fields.length > 0);
    }

    static void append(ListOptions options, GebiService api, Set<String> exact, Map<String, VariableElement> props,
                       StringJoiner filters, StringBuilder conditions, MasterGenerator attributes) {
        var names = new HashSet<String>();
        names.addAll(exact);
        names.addAll(Arrays.asList(options.like()));
        var exactOrLike = Set.copyOf(names);
        var operations = new LinkedHashMap<String, EnumSet<Operator>>();
        for (var entry : declared(options).entrySet()) {
            for (String property : entry.getValue()) {
                if (exactOrLike.contains(property)) {
                    throw new IllegalArgumentException("Incompatible projection filters for " + property);
                }
                var operators = operations.computeIfAbsent(property, key -> EnumSet.noneOf(Operator.class));
                if (!operators.add(entry.getKey())) {
                    throw new IllegalArgumentException("Duplicate projection filter " + property + entry.getKey().suffix);
                }
            }
        }
        for (var entry : operations.entrySet()) {
            String property = entry.getKey();
            var operators = entry.getValue();
            if (operators.size() > 1 && (operators.size() > 2
                    || Collections.disjoint(operators, EnumSet.of(Operator.GT, Operator.GE))
                    || Collections.disjoint(operators, EnumSet.of(Operator.LT, Operator.LE)))) {
                throw new IllegalArgumentException("Incompatible projection filters for " + property);
            }
            var field = props.get(property);
            if (field == null) throw new IllegalArgumentException("Unknown projection filter " + property);
            String column = attributes.annotationValue(field, "Column", "name");
            if (!column.matches("[A-Za-z][A-Za-z0-9_]*")
                    || field.getModifiers().contains(Modifier.STATIC)
                    || Arrays.asList(api.writeOnly()).contains(property)
                    || field.getAnnotationMirrors().stream().anyMatch(a ->
                        UNSUPPORTED_ANNOTATIONS.contains(a.getAnnotationType().toString()))) {
                throw new IllegalArgumentException("Unsupported projection filter " + property);
            }
            String raw = field.asType().toString();
            String type = BOXED.getOrDefault(raw, raw);
            for (var operator : operators) {
                if (!ORDERED.contains(type) && (!(operator == Operator.IN || operator == Operator.IS_NULL)
                        || !OTHER_SCALARS.contains(type))) {
                    throw new IllegalArgumentException("Unsupported type for projection filter "
                            + property + operator.suffix + ": " + type);
                }
                String name = property + operator.suffix;
                String requestType = switch (operator) {
                    case IN -> "java.util.List<" + type + ">";
                    case IS_NULL -> "java.lang.Boolean";
                    default -> type;
                };
                component(filters, names, name, requestType);
                conditions.append("                .").append(operator.method).append("(\"x.")
                        .append(column).append("\", f.").append(name).append("()");
                if (operator == Operator.BETWEEN) {
                    String upper = property + "To";
                    component(filters, names, upper, type);
                    conditions.append(", f.").append(upper).append("()");
                }
                conditions.append(")\n");
            }
        }
    }

    private static void component(StringJoiner filters, Set<String> names, String name, String type) {
        if (!SourceVersion.isIdentifier(name) || SourceVersion.isKeyword(name) || !names.add(name)) {
            throw new IllegalArgumentException("Duplicate or invalid projection filter name " + name);
        }
        filters.add(type + " " + name);
    }
}
