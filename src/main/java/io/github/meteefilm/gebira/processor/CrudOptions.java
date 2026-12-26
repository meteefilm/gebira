package io.github.meteefilm.gebira.processor;

import io.github.meteefilm.gebira.annotation.*;

import io.github.meteefilm.gebira.annotation.GebiService.Mode;
import io.github.meteefilm.gebira.annotation.GebiService.Operation;
import java.util.*;
import javax.lang.model.element.VariableElement;

final class CrudOptions {
    private CrudOptions() {}

    static Set<Operation> operations(GebiService api) {
        var selected = Set.of(api.generate());
        if (!selected.contains(Operation.CRUD)) return selected;
        if (selected.size() != 1) throw new IllegalArgumentException("Use generate = CRUD on its own");
        return Set.of(Operation.FIND, Operation.LIST, Operation.UPDATE);
    }

    static List<Mode> modes(GebiService api) {
        var selected = List.of(api.modes());
        if (!selected.contains(Mode.ALL)) return selected;
        if (selected.size() != 1) throw new IllegalArgumentException("Use modes = ALL on its own");
        return List.of(Mode.I, Mode.U, Mode.D, Mode.R);
    }

    static boolean excluded(VariableElement field) {
        if (field.getAnnotation(GebiExclude.class) == null) return false;
        if (field.getAnnotation(GebiRequired.class) != null || field.getAnnotationMirrors().stream()
                .anyMatch(a -> Set.of("jakarta.persistence.Id", "jakarta.persistence.EmbeddedId")
                        .contains(a.getAnnotationType().toString())))
            throw new IllegalArgumentException("Cannot use @GebiExclude on key or required field: " + field.getSimpleName());
        return true;
    }
}