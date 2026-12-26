package io.github.meteefilm.gebira.annotation;

import java.lang.annotation.*;

/** Marker for application policies that apply to generated endpoints. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface GeneratedRoute {}
