package io.github.meteefilm.gebira.annotation;

import java.lang.annotation.*;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface GebiApi {
    /** An explicit controller module, or the service module when omitted. */
    String module() default "";
    String name();
    String summary() default "";
}
