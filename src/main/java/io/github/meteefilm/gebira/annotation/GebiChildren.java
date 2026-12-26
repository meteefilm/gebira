package io.github.meteefilm.gebira.annotation;

import java.lang.annotation.*;

/** On a CRUD service, selects a child service. On a DAO batch method, maps a typed list to its parent. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.SOURCE)
public @interface GebiChildren {
    Class<?> service() default Void.class;
    Class<?> parent() default Void.class;
    String target();
    String[] parentKey() default {};
    String[] foreignKey() default {};
}
