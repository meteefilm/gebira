package io.github.meteefilm.gebira.dao;

import java.util.List;

/** Ordered key components. Null components cannot identify a parent. */
public record BatchKey(List<Object> parts) {
    public BatchKey {
        parts = List.copyOf(parts);
        if (parts.isEmpty()) throw new IllegalArgumentException("Empty key");
    }

    public static BatchKey of(Object... values) {
        for (Object value : values) if (value == null) return null;
        return new BatchKey(List.of(values));
    }
}
