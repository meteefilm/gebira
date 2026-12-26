package io.github.meteefilm.gebira.annotation;

import java.lang.annotation.*;

/** Generated operations and named custom APIs. Empty selectors match compatible methods. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface GebiBefore {
    String[] method() default {};
    String[] mode() default {};
}
