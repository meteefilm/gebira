package io.github.meteefilm.gebira.dao;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Native SELECT columns must follow the canonical record constructor order. */
public final class RecordRowMapper {
    private RecordRowMapper() {}

    public static <R> List<R> map(Class<R> type, List<?> rows) {
        var components = type.getRecordComponents();
        var types = Arrays.stream(components).map(RecordComponent::getType).toArray(Class<?>[]::new);
        try {
            var constructor = type.getConstructor(types);
            var results = new ArrayList<R>(rows.size());
            for (Object row : rows) {
                Object[] values = row instanceof Object[] array ? array : new Object[]{row};
                if (values.length != types.length) {
                    throw new IllegalArgumentException("Column count differs from " + type.getName());
                }
                var args = new Object[types.length];
                for (int i = 0; i < types.length; i++) {
                    args[i] = convert(values[i], components[i]);
                }
                results.add(constructor.newInstance(args));
            }
            return results;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot construct public record " + type.getName(), e);
        }
    }

    private static Object convert(Object value, RecordComponent field) {
        Class<?> type = field.getType();
        if (type.isInstance(value) || (value == null && !type.isPrimitive())) return value;
        if (value instanceof Boolean && type == boolean.class
                || value instanceof Character && type == char.class
                || value instanceof Double && type == double.class
                || value instanceof Float && type == float.class) return value;
        if (value instanceof Number number) {
            BigDecimal decimal = number instanceof BigDecimal d ? d : new BigDecimal(number.toString());
            if (type == long.class || type == Long.class) return decimal.longValueExact();
            if (type == int.class || type == Integer.class) return decimal.intValueExact();
            if (type == short.class || type == Short.class) return decimal.shortValueExact();
            if (type == byte.class || type == Byte.class) return decimal.byteValueExact();
            if (type == BigDecimal.class) return decimal;
            if (type == BigInteger.class) return decimal.toBigIntegerExact();
        }
        throw new IllegalArgumentException("Incompatible SQL value for " + field.getDeclaringRecord().getName()
                + "." + field.getName() + " (" + type.getSimpleName() + ")");
    }
}
