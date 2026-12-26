package io.github.meteefilm.gebira.service;

import io.github.meteefilm.gebira.dao.BatchKey;
import java.util.*;
import java.util.function.*;

public final class ChildBatch {
    private ChildBatch() {}

    /** Collect the next level only from rows that matched this exact batch. */
    public static <P, C> List<C> attach(List<P> parents, Function<P, BatchKey> parentKey,
            Function<List<BatchKey>, List<C>> load, Function<C, BatchKey> foreignKey,
            BiConsumer<P, List<C>> assign) {
        var keys = parents.stream().map(parentKey).filter(Objects::nonNull).distinct().toList();
        var groups = new LinkedHashMap<BatchKey, List<C>>();
        int limit = keys.isEmpty() ? 1 : Math.max(1, 500 / keys.getFirst().parts().size());
        for (int i = 0; i < keys.size(); i += limit) {
            var batch = keys.subList(i, Math.min(i + limit, keys.size()));
            var requested = new HashSet<>(batch);
            for (C child : load.apply(batch)) {
                var key = foreignKey.apply(child);
                if (requested.contains(key)) groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(child);
            }
        }
        groups.replaceAll((key, rows) -> List.copyOf(rows));
        for (P parent : parents) assign.accept(parent, groups.getOrDefault(parentKey.apply(parent), List.of()));
        return groups.values().stream().flatMap(List::stream).toList();
    }
}
