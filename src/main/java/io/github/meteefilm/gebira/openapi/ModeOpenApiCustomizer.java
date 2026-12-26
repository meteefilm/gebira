package io.github.meteefilm.gebira.openapi;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.method.HandlerMethod;

final class ModeOpenApiCustomizer {
    private static final String CONTRACT = "x-gebira-mode-contract";
    private static final String SCHEMA_PREFIX = "#/components/schemas/";

    private ModeOpenApiCustomizer() {}

    static Operation capture(Operation operation, HandlerMethod handler) {
        for (var parameter : handler.getMethodParameters()) {
            var contract = parameter.getParameterType().getAnnotation(ModeContract.class);
            if (contract != null) {
                // Internal handoff. It is removed before the OpenAPI document is returned.
                operation.addExtension(CONTRACT, contract);
                break;
            }
        }
        return operation;
    }

    static void customize(OpenAPI api) {
        if (api.getPaths() == null) return;
        if (api.getComponents() == null) api.setComponents(new Components());
        if (api.getComponents().getSchemas() == null) api.getComponents().setSchemas(new LinkedHashMap<>());
        Map<String, Schema> schemas = api.getComponents().getSchemas();
        api.getPaths().values().forEach(path -> path.readOperations().forEach(operation -> apply(operation, schemas)));
    }

    private static void apply(Operation operation, Map<String, Schema> schemas) {
        if (operation.getExtensions() == null) return;
        Object captured = operation.getExtensions().remove(CONTRACT);
        if (!(captured instanceof ModeContract contract) || operation.getRequestBody() == null
                || operation.getRequestBody().getContent() == null) return;
        operation.getRequestBody().getContent().forEach((name, media) -> {
            if (!name.equals("application/json") && !name.endsWith("+json")) return;
            var change = resolve(media.getSchema(), schemas);
            if (change == null) return;
            var branches = new ArrayList<Schema>();
            for (var mode : contract.value()) {
                ObjectSchema data = dataSchema(mode, schemas);
                var discriminator = new StringSchema();
                discriminator.setEnum(List.of(mode.code()));
                var request = new ObjectSchema();
                request.setTitle(mode.code());
                request.setRequired(List.of("mode", "data"));
                request.addProperty("mode", discriminator);
                request.addProperty("data", data);
                branches.add(request);
                addExamples(media, mode, data, schemas);
            }
            // Retain the original named component and its properties for existing API consumers.
            change.setOneOf(branches);
        });
    }

    private static ObjectSchema dataSchema(ModeSpec mode, Map<String, Schema> schemas) {
        var result = ModelConverters.getInstance().resolveAsResolvedSchema(
                new AnnotatedType(mode.dataType()).resolveAsRef(true));
        result.referencedSchemas.forEach(schemas::putIfAbsent);
        var source = resolve(result.schema, schemas);
        if (source == null) throw new IllegalStateException("Cannot resolve data schema for mode " + mode.code());
        var data = new ObjectSchema();
        if (source.getDescription() != null) data.setDescription(source.getDescription());
        Map<String, Schema> properties = source.getProperties();
        if (properties == null) properties = Map.of();
        // Preserve the resolved property schema (formats, constraints, nested refs and annotations).
        for (String field : mode.fields()) {
            var property = properties.get(field);
            if (property == null)
                throw new IllegalStateException("Cannot resolve input field " + field + " for mode " + mode.code());
            data.addProperty(field, property);
        }
        if (mode.required().length > 0) {
            if (!Arrays.asList(mode.fields()).containsAll(Arrays.asList(mode.required())))
                throw new IllegalStateException("Required fields are missing from mode " + mode.code());
            data.setRequired(List.of(mode.required()));
        }
        return data;
    }

    static Schema resolve(Schema schema, Map<String, Schema> schemas) {
        if (schema == null || schema.get$ref() == null) return schema;
        String ref = schema.get$ref();
        if (!ref.startsWith(SCHEMA_PREFIX)) return schema;
        return schemas.get(ref.substring(SCHEMA_PREFIX.length()));
    }

    private static void addExamples(MediaType media, ModeSpec mode, ObjectSchema data, Map<String, Schema> schemas) {
        var examples = ModeExamples.build(mode, data, schemas);
        examples.forEach((suffix, value) -> {
            String key = mode.code() + "_" + suffix;
            media.addExamples(key, new Example().summary(mode.code() + " " + suffix).value(value));
        });
        // OpenAPI's media-level example and examples are mutually exclusive.
        media.setExample(null);
    }
}
