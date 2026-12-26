package io.github.meteefilm.gebira.annotation;

import java.lang.annotation.*;

/** No modes means every inherited write except D and R. */
@Target({ElementType.FIELD, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.CLASS)
public @interface GebiRequired {
    GebiService.Mode[] value() default {};
}
