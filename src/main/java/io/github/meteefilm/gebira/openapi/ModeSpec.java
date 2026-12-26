package io.github.meteefilm.gebira.openapi;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** A write mode's concrete data record, accepted input fields and required fields. */
@Retention(RetentionPolicy.RUNTIME)
@Target({})
public @interface ModeSpec {
    String code();
    Class<?> dataType();
    String[] required();
    String[] fields();
    String example() default "";
}
