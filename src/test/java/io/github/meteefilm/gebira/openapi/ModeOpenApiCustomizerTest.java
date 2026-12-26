package io.github.meteefilm.gebira.openapi;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.web.method.HandlerMethod;

import static org.junit.jupiter.api.Assertions.*;

class ModeOpenApiCustomizerTest {
    record Input(@Schema(pattern = "[0-9]{2}") String id, String title, Integer quantity) {}
    record Custom(String externalId, Boolean active) {}

    @ModeContract({
        @ModeSpec(code = "I", dataType = Input.class, required = {"title"}, fields = {"id", "title", "quantity"}),
        @ModeSpec(code = "D", dataType = Input.class, required = {"id"}, fields = {"id"}),
        @ModeSpec(code = "X", dataType = Custom.class, required = {"externalId"}, fields = {"externalId", "active"},
                example = "{\"externalId\":\"CUSTOM-01\",\"active\":false}")
    })
    record Change(String mode, Object data) {}

    public static class Controller {
        public Object write(Change change) { return change; }
        public Object regular(Input input) { return input; }
    }

    @Test
    void addsOneOfAndNamedExamplesWithoutReplacingExistingComponentOrResponse() throws Exception {
        var legacy = new ObjectSchema().addProperty("mode", new StringSchema())
                .addProperty("data", new ObjectSchema());
        var requestSchema = new io.swagger.v3.oas.models.media.Schema<>().$ref("#/components/schemas/Change");
        var media = new MediaType().schema(requestSchema).example(Map.of("mode", "I"));
        var response = new ApiResponses();
        var operation = new Operation().requestBody(new RequestBody().content(
                new Content().addMediaType("application/json", media))).responses(response);
        var controller = new Controller();
        ModeOpenApiCustomizer.capture(operation,
                new HandlerMethod(controller, Controller.class.getMethod("write", Change.class)));
        var ordinary = new Operation();
        ModeOpenApiCustomizer.capture(ordinary,
                new HandlerMethod(controller, Controller.class.getMethod("regular", Input.class)));
        var api = new OpenAPI().components(new Components().addSchemas("Change", legacy))
                .paths(new Paths().addPathItem("/write", new PathItem().post(operation))
                        .addPathItem("/ordinary", new PathItem().post(ordinary)));

        ModeOpenApiCustomizer.customize(api);

        assertSame(legacy, api.getComponents().getSchemas().get("Change"));
        assertEquals(Set.of("mode", "data"), legacy.getProperties().keySet());
        assertEquals("#/components/schemas/Change", media.getSchema().get$ref());
        assertSame(response, operation.getResponses());
        assertEquals(3, legacy.getOneOf().size());
        var insert = (io.swagger.v3.oas.models.media.Schema<?>) legacy.getOneOf().getFirst();
        assertEquals(List.of("I"), ((io.swagger.v3.oas.models.media.Schema<?>) insert.getProperties().get("mode")).getEnum());
        var insertData = (io.swagger.v3.oas.models.media.Schema<?>) insert.getProperties().get("data");
        assertEquals(List.of("title"), insertData.getRequired());
        assertEquals(Set.of("id", "title", "quantity"), insertData.getProperties().keySet());
        var delete = (io.swagger.v3.oas.models.media.Schema<?>) legacy.getOneOf().get(1);
        var deleteData = (io.swagger.v3.oas.models.media.Schema<?>) delete.getProperties().get("data");
        assertEquals(List.of("id"), deleteData.getRequired());
        assertEquals(Set.of("id"), deleteData.getProperties().keySet());

        assertEquals(Set.of("I_Minimal", "I_Full", "D_Minimal", "X_Minimal", "X_Full"), media.getExamples().keySet());
        assertEquals(Map.of("title", "sample"), data(media, "I_Minimal"));
        assertEquals(Set.of("id", "title", "quantity"), data(media, "I_Full").keySet());
        assertInstanceOf(Number.class, data(media, "I_Full").get("quantity"));
        assertTrue(data(media, "D_Minimal").get("id").toString().matches("[0-9]{2}"));
        assertEquals(Map.of("externalId", "CUSTOM-01", "active", false), data(media, "X_Full"));
        assertNull(media.getExample());
        assertTrue(operation.getExtensions().isEmpty());
        assertNull(ordinary.getExtensions());
    }

    record TypedInput(Long identifier, Integer quantity, Boolean enabled, String status) {}

    @ModeContract(@ModeSpec(code = "I", dataType = TypedInput.class,
            required = {"identifier", "status"}, fields = {"identifier", "quantity", "enabled", "status"}))
    record TypedChange(String mode, TypedInput data) {}

    @Test
    void producesTypedExamplesForOpenApi31Schemas() {
        var identifier = new io.swagger.v3.oas.models.media.Schema<>().types(Set.of("integer", "null")).format("int64");
        var quantity = new io.swagger.v3.oas.models.media.Schema<>().types(Set.of("integer")).format("int32");
        var enabled = new io.swagger.v3.oas.models.media.Schema<>().types(Set.of("boolean"));
        var status = new io.swagger.v3.oas.models.media.Schema<>().types(Set.of("string")).pattern("A|I");
        var dataSchema = new ObjectSchema();
        dataSchema.addProperty("identifier", identifier);
        dataSchema.addProperty("quantity", quantity);
        dataSchema.addProperty("enabled", enabled);
        dataSchema.addProperty("status", status);
        assertNull(identifier.getType());

        var mode = TypedChange.class.getAnnotation(ModeContract.class).value()[0];
        var examples = ModeExamples.build(mode, dataSchema, Map.of());
        var minimal = (Map<?, ?>) examples.get("Minimal").get("data");
        var full = (Map<?, ?>) examples.get("Full").get("data");
        assertInstanceOf(Number.class, minimal.get("identifier"));
        assertInstanceOf(Number.class, full.get("quantity"));
        assertInstanceOf(Boolean.class, full.get("enabled"));
        assertTrue(minimal.get("status").toString().matches("A|I"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> data(MediaType media, String name) {
        var request = (Map<String, Object>) media.getExamples().get(name).getValue();
        return (Map<String, Object>) request.get("data");
    }
}
