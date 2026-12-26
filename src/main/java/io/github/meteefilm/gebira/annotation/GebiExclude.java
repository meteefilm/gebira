package io.github.meteefilm.gebira.annotation;

import java.lang.annotation.*;

/** Omit an entity field from generated UPDATE input and mapping. Does not hide read results. */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.CLASS)
public @interface GebiExclude {}
