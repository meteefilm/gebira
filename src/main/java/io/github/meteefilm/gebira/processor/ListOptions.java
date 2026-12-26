package io.github.meteefilm.gebira.processor;

import io.github.meteefilm.gebira.annotation.GebiList;
import io.github.meteefilm.gebira.annotation.GebiService;
import java.util.Set;
import javax.lang.model.element.TypeElement;

final class ListOptions {
    private static final Set<String> PROPERTIES = Set.of("eq", "like", "gt", "ge", "lt", "le", "between", "in", "isNull", "orderBy");
    private final GebiService service;
    private final GebiList list;

    ListOptions(TypeElement type, GebiService service) {
        this.service = service;
        list = type.getAnnotation(GebiList.class);
        if (list != null && PROPERTIES.stream().anyMatch(property -> ProjectionGenerator.specified(type, property))) {
            throw new IllegalArgumentException("Use either @GebiList or @GebiService list options");
        }
    }

    String[] eq() { return list == null ? service.eq() : list.eq(); }
    String[] like() { return list == null ? service.like() : list.like(); }
    String[] gt() { return list == null ? service.gt() : list.gt(); }
    String[] ge() { return list == null ? service.ge() : list.ge(); }
    String[] lt() { return list == null ? service.lt() : list.lt(); }
    String[] le() { return list == null ? service.le() : list.le(); }
    String[] between() { return list == null ? service.between() : list.between(); }
    String[] in() { return list == null ? service.in() : list.in(); }
    String[] isNull() { return list == null ? service.isNull() : list.isNull(); }
    String orderBy() { return list == null ? service.orderBy() : list.orderBy(); }

    boolean present() {
        return eq().length + like().length > 0 || !orderBy().isEmpty() || ProjectionFilters.present(this);
    }
}
