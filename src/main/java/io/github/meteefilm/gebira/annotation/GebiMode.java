package io.github.meteefilm.gebira.annotation;

import java.lang.annotation.*;

/** Custom write. Entity handlers update a loaded row, direct handlers own their query. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface GebiMode {
    String value();
    /** Optional developer note, shown in the Swagger mode description when supplied. */
    String description() default "";
    String example() default "";
    /** Overrides bean/entity rules. An explicit empty array clears them, never the lookup key. */
    String[] required() default {};
}
