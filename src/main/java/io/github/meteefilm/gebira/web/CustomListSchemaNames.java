package io.github.meteefilm.gebira.web;

import com.fasterxml.jackson.databind.JavaType;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Iterator;
import org.springframework.stereotype.Component;

/** Keep distinct schema names for nested XxxReq.List filters and XxxListTo rows. */
@Component
public final class CustomListSchemaNames implements ModelConverter {
    @Override
    public Schema<?> resolve(AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
        Class<?> model = type.getType() instanceof JavaType javaType ? javaType.getRawClass()
                : type.getType() instanceof Class<?> raw ? raw : null;
        if (model != null && model.isRecord() && (type.getName() == null || type.getName().isBlank())
                && !model.isAnnotationPresent(io.swagger.v3.oas.annotations.media.Schema.class)) {
            String name = model.getSimpleName();
            Class<?> owner = model.getEnclosingClass();
            if (name.equals("List") && owner != null && owner.getSimpleName().endsWith("Req")) {
                type.name(owner.getSimpleName().replaceFirst("Req$", "ListFilter"));
            } else if (name.endsWith("ListTo") && model.getPackageName().endsWith(".to")) {
                type.name(name.substring(0, name.length() - 2) + "Row");
            }
        }
        return chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
    }
}
