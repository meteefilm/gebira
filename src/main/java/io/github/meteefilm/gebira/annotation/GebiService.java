package io.github.meteefilm.gebira.annotation;

import java.lang.annotation.*;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@org.springframework.stereotype.Service
public @interface GebiService {
    Class<?> entity() default Void.class;
    String module();
    String name() default "";
    /** Custom read projection. The DAO declares its own query filter. */
    Class<?> view() default Void.class;
    /** Optional projection request adapters. Each exposes query() returning the DAO's <prefix>Query. */
    Class<?> readRequest() default Void.class;
    Class<?> findRequest() default Void.class;
    Class<?> listRequest() default Void.class;
    String dtoPrefix() default "";
    /** Only these properties participate in automatic insert/update mapping. */
    String[] writable() default {};
    /** Additional per-service exclusions. By default derive writable columns, respecting @GebiExclude. */
    String[] exclude() default {};
    /** Additional inputs handled by hooks only, never copied by the mapper. */
    String[] inputs() default {};
    String[] writeOnly() default {};
    /** Legacy requirements for I, U and custom modes inheriting entity rules. */
    String[] required() default {};
    String inactiveField() default "";
    String inactiveValue() default "";
    /** Entity property for the generated projection search. */
    String orderBy() default "";
    boolean deleteOnD() default false;
    String updateExample() default "";
    /** CRUD expands to FIND, LIST and UPDATE. CHILDREN is separate. */
    Operation[] generate() default {};
    /** Optional typed enrichment on the generated read model. */
    Class<?> extra() default Void.class;
    Class<?> queries() default Void.class;

    /** Entity property names used as LIST filters. CHILDREN requires exactly one eq foreign key. */
    String[] eq() default {};
    String[] like() default {};
    /** Optional ordered comparisons for the generated entity projection search. */
    String[] gt() default {};
    String[] ge() default {};
    String[] lt() default {};
    String[] le() default {};
    /** Inclusive range with independent optional From and To bounds. */
    String[] between() default {};
    /** Optional lists of matching scalar values. */
    String[] in() default {};
    /** Optional Boolean: true for IS NULL, false for IS NOT NULL. */
    String[] isNull() default {};

    /** ALL is shorthand for the four standard modes. Custom handlers are registered separately. */
    Mode[] modes() default {Mode.I, Mode.U, Mode.D, Mode.R};

    enum Mode {
        I("เพิ่ม"), U("แก้ไข"), D("ปิดใช้งาน"), R("ลบถาวร"), ALL("ทุกโหมดพื้นฐาน");

        public final String description;

        Mode(String description) {
            this.description = description;
        }
    }

    enum Operation { FIND, LIST, UPDATE, CHILDREN, CRUD }
}
