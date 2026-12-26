package io.github.meteefilm.gebira.annotation;

import java.lang.annotation.*;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.SOURCE)
public @interface GebiList {
    String[] eq() default {};
    String[] like() default {};
    String[] gt() default {};
    String[] ge() default {};
    String[] lt() default {};
    String[] le() default {};
    String[] between() default {};
    String[] in() default {};
    String[] isNull() default {};
    String orderBy() default "";
}
