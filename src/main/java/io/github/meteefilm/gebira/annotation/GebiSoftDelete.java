package io.github.meteefilm.gebira.annotation;

import java.lang.annotation.*;

/** Constant assigned on mode D. Multiple fields may be marked. */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.CLASS)
public @interface GebiSoftDelete {
    String value();
}
