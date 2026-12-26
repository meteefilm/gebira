package io.github.meteefilm.gebira.annotation;

import java.lang.annotation.*;

/** Entity String properties holding stored filenames. URL aliases match source order. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.SOURCE)
public @interface GebiFile {
    String[] source();
    String[] url() default {};
    /** Optional fields on a custom @GebiChildren projection. */
    String docType() default "";
    String path() default "";
    boolean thumbnail() default true;
}
