package io.github.meteefilm.gebira.processor;

import io.github.meteefilm.gebira.annotation.*;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedSourceVersion;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.tools.Diagnostic;

@SupportedAnnotationTypes({"io.github.meteefilm.gebira.annotation.GebiApi", "io.github.meteefilm.gebira.annotation.GebiService", "io.github.meteefilm.gebira.annotation.GebiFile", "io.github.meteefilm.gebira.annotation.GebiChildren", "io.github.meteefilm.gebira.annotation.GebiBefore", "io.github.meteefilm.gebira.annotation.GebiAfter", "io.github.meteefilm.gebira.annotation.GebiList"})
@SupportedSourceVersion(SourceVersion.RELEASE_25)
@javax.annotation.processing.SupportedOptions("gebira.basePackage")
public final class ControllerProcessor extends AbstractProcessor {


    private final Map<String, Map<String, ExecutableElement>> modules = new TreeMap<>();
    private final Set<String> handwritten = new java.util.HashSet<>();
    private final Map<String, TypeElement> concreteServices = new TreeMap<>();
    private final Set<String> pendingOwners = new java.util.LinkedHashSet<>();
    private boolean emitted;

    private TypeElement ownerOf(ExecutableElement method) {
        var type = (TypeElement) method.getEnclosingElement();
        return concreteServices.getOrDefault(type.getQualifiedName().toString(), type);
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        if (round.processingOver() || emitted) return true;
        for (Element list : round.getElementsAnnotatedWith(GebiList.class)) {
            if (list.getAnnotation(GebiService.class) == null) error(list, "@GebiList requires @GebiService");
        }
        for (Element hook : round.getElementsAnnotatedWithAny(Set.of(GebiBefore.class, GebiAfter.class))) {
            var service = hook.getEnclosingElement().getAnnotation(GebiService.class);
            if (service == null) error(hook, "Lifecycle hook requires @GebiService");
        }
        for (Element element : round.getElementsAnnotatedWith(GebiFile.class)) {
            if (element instanceof ExecutableElement) {
                if (element.getAnnotation(GebiChildren.class) == null) error(element, "@GebiFile on a method requires @GebiChildren");
            } else if (element.getAnnotation(GebiService.class) == null) error(element, "@GebiFile requires @GebiService");
        }
        var batchOwners = new java.util.LinkedHashSet<TypeElement>();
        for (Element element : round.getElementsAnnotatedWith(GebiChildren.class)) {
            if (element instanceof ExecutableElement method) {
                batchOwners.add((TypeElement) method.getEnclosingElement());
                continue;
            }
            if (element.getAnnotation(GebiService.class) == null) error(element, "@GebiChildren requires @GebiService");
        }
        for (var owner : batchOwners) new ChildrenGenerator(processingEnv).generate(owner);
        boolean generating = false;
        for (Element root : round.getRootElements()) {
            if (root instanceof TypeElement type) handwritten.add(type.getQualifiedName().toString());
        }
        for (Element element : round.getElementsAnnotatedWith(GebiService.class)) {
            var service = (TypeElement) element;
            var api = service.getAnnotation(GebiService.class);
            try {
                RouteHooks.validateSelectors(service, api);
            } catch (IllegalArgumentException ex) {
                error(service, ex.getMessage());
                emitted = true;
                continue;
            }
            if (!api.module().matches("[a-z][a-z0-9]*")) {
                error(service, "Invalid @GebiService module");
                continue;
            }
            if (api.generate().length == 0) {
                if (service.getAnnotation(GebiList.class) != null || service.getAnnotation(GebiFile.class) != null || service.getAnnotation(GebiChildren.class) != null
                        || service.getEnclosedElements().stream().anyMatch(e -> e.getAnnotation(GebiMode.class) != null)
                        || service.getAnnotationMirrors().stream()
                            .filter(a -> a.getAnnotationType().toString().equals(GebiService.class.getName()))
                            .flatMap(a -> a.getElementValues().keySet().stream())
                            .anyMatch(k -> !k.getSimpleName().contentEquals("module") && !k.getSimpleName().contentEquals("generate"))) {
                    error(service, "CRUD options require a non-empty generate on @GebiService");
                }
                continue;
            }
            if (!ProjectionGenerator.specified(service, "entity")) {
                error(service, "Generated operations require an entity on @GebiService");
                continue;
            }
            String base = new MasterGenerator(processingEnv).generate(service, api, handwritten);
            if (base != null) {
                concreteServices.put(base, service);
                generating = true;
            }
        }
        // Custom routes can use DTOs generated in the same compilation.
        for (Element method : round.getElementsAnnotatedWith(GebiApi.class)) {
            pendingOwners.add(((TypeElement) method.getEnclosingElement()).getQualifiedName().toString());
        }
        if (emitted || generating || round.errorRaised()) return true;
        for (String owner : pendingOwners) {
            var type = processingEnv.getElementUtils().getTypeElement(owner);
            for (var method : javax.lang.model.util.ElementFilter.methodsIn(type.getEnclosedElements())) {
                if (method.getAnnotation(GebiApi.class) != null) registerApi(method);
            }
        }
        emitted = true;
        var bridges = new TreeMap<String, RouteHooks>();
        for (var routes : modules.values()) {
            for (var entry : routes.entrySet()) {
                var method = entry.getValue();
                var owner = ownerOf(method);
                boolean generated = !method.getEnclosingElement().equals(owner);
                String route = generated ? method.getSimpleName().toString().toUpperCase(java.util.Locale.ROOT) : entry.getKey();
                if (generated && !Set.of("FIND", "LIST").contains(route)) continue;
                try {
                    bridges.computeIfAbsent(RouteHooks.bridge(owner), key -> new RouteHooks(owner, processingEnv))
                            .add(route, method, generated);
                } catch (IllegalArgumentException ex) {
                    error(method, ex.getMessage());
                }
            }
        }
        for (var bridge : bridges.values()) {
            try { bridge.emit(); }
            catch (IOException ex) { processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, ex.getMessage()); }
        }
        emitControllers();
        return true;
    }

    private void registerApi(ExecutableElement element) {
        GebiApi api = element.getAnnotation(GebiApi.class);
        String module = resolveModule(element, api);
        if (module == null) {
            error(element, "@GebiApi requires @GebiService on the declaring service");
            return;
        }
        if (!module.matches("[a-z][a-z0-9]*") || !api.name().matches(module + "_[a-z0-9_]+")) {
            error(element, "Expected a module-prefixed API name");
            return;
        }
        var routes = modules.computeIfAbsent(module, key -> new TreeMap<>());
        register(routes, api.name(), element);
    }

    private String resolveModule(ExecutableElement method, GebiApi api) {
        var service = ownerOf(method).getAnnotation(GebiService.class);
        if (service == null) return null;
        return api.module().isEmpty() ? service.module() : api.module();
    }

    private void emitControllers() {
        for (var entry : modules.entrySet()) {
            String module = entry.getKey();
            String name = Character.toUpperCase(module.charAt(0)) + module.substring(1) + "Controller";
            String controllerPackage = controllerPackage(ownerOf(entry.getValue().values().iterator().next()));
            boolean custom = handwritten.contains(controllerPackage + "." + name);
            generate(controllerPackage, module, name, custom, entry.getValue());
        }
    }

    private String controllerPackage(TypeElement service) {
        if (ProjectionGenerator.specified(service, "entity")) {
            TypeElement entity = new MasterGenerator(processingEnv).classAttribute(service, "entity");
            return Packages.base(processingEnv, service, entity) + ".service.rest.controller.internal.app";
        }
        return Packages.base(processingEnv, service) + ".service.rest.controller.internal.app";
    }

    private void register(Map<String, ExecutableElement> routes, String path, ExecutableElement method) {
        var args = method.getParameters();
        if (!method.getModifiers().contains(Modifier.PUBLIC) || method.getModifiers().contains(Modifier.STATIC)
                || args.size() != 1 || args.getFirst().asType().getKind() != TypeKind.DECLARED
                || method.getReturnType().getKind() != TypeKind.DECLARED) {
            error(method, "Expected a public instance method with one request and a response");
        } else if (routes.putIfAbsent(path, method) != null) {
            error(method, "Duplicate POST route " + path);
        }
    }

    private String fieldName(Element service) {
        String name = service.getSimpleName().toString();
        return Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    private void error(Element element, String message) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
    }

    // A custom List<T> method consumes the inner filter. Already wrapped responses pass through.
    private void emitListTypes(PrintWriter out, String base, ExecutableElement method, DeclaredType result) {
        var filter = method.getParameters().getFirst().asType();
        var row = result.getTypeArguments().getFirst();
        out.printf("""

                    public record %1$sReq(
                            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED)
                            %2$s data) {}

                    public static final class %1$sRes extends io.github.meteefilm.gebira.web.ListRes<%3$s> {
                        public %1$sRes(java.util.List<%3$s> rows) { super(rows); }
                    }
                """, base, filter, row);
    }

    private String listBase(String path, ExecutableElement method) {
        var result = (DeclaredType) method.getReturnType();
        if (!((TypeElement) result.asElement()).getQualifiedName().contentEquals("java.util.List")) return null;
        if (result.getTypeArguments().size() != 1 || result.getTypeArguments().getFirst().getKind() != TypeKind.DECLARED) {
            error(method, "Custom List response requires a concrete row type");
            return null;
        }
        var name = new StringBuilder();
        for (String part : path.split("_")) {
            if (!part.isEmpty()) name.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return name.toString();
    }

    private boolean rawFind(String path, ExecutableElement method) {
        if (!path.endsWith("_find") || !method.getEnclosingElement().equals(ownerOf(method))) return false;
        var types = processingEnv.getTypeUtils();
        var elements = processingEnv.getElementUtils();
        var result = types.erasure(method.getReturnType());
        var declaration = types.asElement(result);
        if (declaration instanceof TypeElement type && type.getKind() == ElementKind.RECORD
                && type.getRecordComponents().stream().anyMatch(component -> component.getSimpleName().contentEquals("errorcode"))
                && type.getRecordComponents().stream().anyMatch(component -> component.getSimpleName().contentEquals("errormessage"))) {
            return false;
        }
        for (String type : java.util.List.of("io.github.meteefilm.gebira.web.BaseRes",
                "io.github.meteefilm.gebira.web.FindRes", "io.github.meteefilm.gebira.web.ListRes",
                "java.util.List")) {
            var target = elements.getTypeElement(type);
            if (target != null && types.isAssignable(result, types.erasure(target.asType()))) return false;
        }
        return true;
    }

    private void generate(String controllerPackage, String module, String name, boolean custom,
                          Map<String, ExecutableElement> routes) {
        String controller = custom ? "Generated" + name : name;
        Map<String, String> services = new TreeMap<>();
        for (var method : routes.values()) {
            var owner = ownerOf(method);
            String field = fieldName(owner);
            String previous = services.put(field, owner.getQualifiedName().toString());
            if (previous != null && !previous.equals(owner.getQualifiedName().toString())) {
                error(method, "Ambiguous service name " + field);
                return;
            }
        }
        var origins = routes.values().stream().map(Element::getEnclosingElement).distinct().toArray(Element[]::new);
        try {
            var file = processingEnv.getFiler().createSourceFile(controllerPackage + "." + controller, origins);
            try (var out = new PrintWriter(file.openWriter())) {
                out.println("package " + controllerPackage + ";");
                out.println("""

                        import io.github.meteefilm.gebira.web.BaseRestController;
                        import io.github.meteefilm.gebira.annotation.GeneratedRoute;
                        import io.swagger.v3.oas.annotations.Operation;
                        import io.swagger.v3.oas.annotations.tags.Tag;
                        import org.springframework.web.bind.annotation.*;

                        """);
                if (!custom) {
                    out.println("@RestController");
                }
                out.printf("@Tag(name = \"%s\")%n", module.toUpperCase(java.util.Locale.ROOT));
                out.printf("@RequestMapping(\"/rest/internal/%s\")%n", module);
                out.printf("public %sclass %s extends BaseRestController {%n", custom ? "abstract " : "", controller);
                services.forEach((field, type) -> out.printf("    protected final %s %s;%n", type, field));
                String args = services.entrySet().stream().map(e -> e.getValue() + " " + e.getKey())
                        .collect(java.util.stream.Collectors.joining(",\n            "));
                out.printf("%n    public %s(%s) {%n", controller, args);
                services.keySet().forEach(field -> out.printf("        this.%s = %s;%n", field, field));
                out.println("    }");
                for (var route : routes.entrySet()) {
                    var method = route.getValue();
                    var api = method.getAnnotation(GebiApi.class);
                    String description = api.summary();
                    String summary = processingEnv.getElementUtils().getConstantExpression(
                            description == null ? route.getKey() : description.strip());
                    String field = fieldName(ownerOf(method));
                    var owner = ownerOf(method);
                    boolean wrap = method.getEnclosingElement().equals(owner) && RouteHooks.active(owner, route.getKey());
                    String bridge = RouteHooks.bridge(owner);
                    String argument = "request";
                    String base = listBase(route.getKey(), method);
                    boolean single = rawFind(route.getKey(), method);
                    if (base != null) emitListTypes(out, base, method, (DeclaredType) method.getReturnType());
                    out.printf("%n    @Operation(operationId = \"%s\", summary = %s)%n", route.getKey(), summary);
                    out.println("    @GeneratedRoute");
                    out.printf("    @PostMapping(value = \"/%s\", produces = \"application/json\")%n", route.getKey());
                    if (base != null) {
                        out.printf("    public %sRes %s(@RequestBody %sReq request) {%n", base, route.getKey(), base);
                        out.println("        if (request == null || request.data() == null)");
                        out.println("            throw new io.github.meteefilm.gebira.web.RestBadRequestException();");
                        argument = "request.data()";
                    } else {
                        out.printf("    public %s %s(%n            @RequestBody %s request) {%n",
                                single ? "io.github.meteefilm.gebira.web.FindRes<" + method.getReturnType() + ">" : method.getReturnType(),
                                route.getKey(), method.getParameters().getFirst().asType());
                    }
                    if (!wrap && method.getEnclosingElement().equals(owner))
                        out.printf("        io.github.meteefilm.gebira.security.AuthContext.requireAccess(\"%s\");%n", route.getKey());
                    String call = field + "." + method.getSimpleName() + "(" + argument + ")";
                    if (wrap) call = bridge + ".invoke_" + route.getKey() + "(" + field + ", " + argument + ")";
                    if (base != null) call = "new " + base + "Res(" + call + ")";
                    if (single) {
                        out.printf("        var row = %s;%n", call);
                        call = "new io.github.meteefilm.gebira.web.FindRes<>(row, row == null ? 0 : 1)";
                    }
                    out.printf("        return %s;%n    }%n", call);
                }
                out.println("}");
                if (out.checkError()) throw new IOException("Cannot write " + controller);
            }
        } catch (IOException ex) {
            error(origins[0], ex.getMessage());
        }
    }
}
