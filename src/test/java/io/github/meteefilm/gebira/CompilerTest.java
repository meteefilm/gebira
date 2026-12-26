package io.github.meteefilm.gebira;

import io.github.meteefilm.gebira.processor.ControllerProcessor;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class CompilerTest {
    @TempDir Path temp;

    @Test
    void compilesCrudAndKeepsSoftDeleteOutOfAutomaticWrites() throws IOException, ClassNotFoundException {
        var result = compile("");
        assertTrue(result.success(), result.errors().toString());

        var service = Files.readString(temp.resolve("generated/example/backend/hb/service/catalog/GeneratedBookService.java"));
        assertTrue(service.contains("row.setTitle(d.title());"));
        assertFalse(service.contains("row.setDeleted(d."));
        assertTrue(service.contains("row.setDeleted(true);"));

        try (var classes = new URLClassLoader(new URL[]{temp.resolve("classes").toUri().toURL()}, getClass().getClassLoader())) {
            var data = classes.loadClass("example.service.rest.bean.internal.catalog.BookCrud$BookData");
            assertEquals(List.of("id", "title"), Arrays.stream(data.getRecordComponents()).map(c -> c.getName()).toList());
            var controller = classes.loadClass("example.service.rest.controller.internal.app.CatalogController");
            var routes = Arrays.stream(controller.getDeclaredMethods()).map(m -> m.getName()).toList();
            assertTrue(routes.containsAll(List.of("catalog_book_find", "catalog_book_list", "catalog_book_update")),
                    routes.toString());
        }
    }

    @Test
    void rejectsUnknownWriteField() throws IOException {
        var result = compile(", writable = \"missingTitle\"");
        assertFalse(result.success());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("Unknown persistent property missingTitle")),
                result.errors().toString());
    }

    @Test
    void rejectsWriteOnlyFieldExposedOnDirectRead() throws IOException {
        var result = compile(", writeOnly = \"title\"");
        assertFalse(result.success());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("exposes writeOnly property title")),
                result.errors().toString());
    }

    @Test
    void customEntryChecksAccessAndRunsHooksOnce() throws Exception {
        var result = compile("");
        assertTrue(result.success(), result.errors().toString());
        var context = new org.springframework.mock.web.MockHttpServletRequest();
        var previous = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(context));
        try (var loader = new URLClassLoader(new URL[]{temp.resolve("classes").toUri().toURL()}, getClass().getClassLoader())) {
            var service = loader.loadClass("example.backend.hb.service.catalog.BookService");
            var target = service.getConstructor().newInstance();
            var invoke = loader.loadClass(service.getName() + "ApiHooks")
                    .getMethod("invoke_catalog_echo", service, String.class);
            var denied = assertThrows(java.lang.reflect.InvocationTargetException.class,
                    () -> invoke.invoke(null, target, "test"));
            assertInstanceOf(org.springframework.web.server.ResponseStatusException.class, denied.getCause());
            io.github.meteefilm.gebira.security.AuthContext.bind(context, "reader", (id, op) -> op.equals("catalog_echo"));
            assertEquals("test1!", invoke.invoke(null, target, "test"));
        } finally {
            org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(previous);
        }
    }

    private record Compilation(boolean success, List<String> errors) {}

    private Compilation compile(String writeOptions) throws IOException {
        var book = Files.writeString(temp.resolve("Book.java"), """
                package example.backend.hb.entity.catalog;
                import io.github.meteefilm.gebira.annotation.GebiSoftDelete;
                import jakarta.persistence.*;
                import lombok.Getter;
                import lombok.Setter;

                @Getter @Setter @Entity @Table(name = "BOOK")
                public class Book {
                    @Id @Column(name = "BOOK_ID") private Long id;
                    @Column(name = "TITLE") private String title;
                    @GebiSoftDelete("true") @Column(name = "DELETED") private Boolean deleted;
                }
                """);
        var service = Files.writeString(temp.resolve("BookService.java"), """
                package example.backend.hb.service.catalog;
                import example.backend.hb.entity.catalog.Book;
                import io.github.meteefilm.gebira.annotation.*;

                @GebiService(module = "catalog", entity = Book.class, generate = GebiService.Operation.CRUD%s)
                @GebiList(like = "title", orderBy = "id")
                public class BookService extends GeneratedBookService {
                    private int calls;
                    @GebiBefore(method = "catalog_echo")
                    protected void count() { calls++; }
                    @GebiApi(name = "catalog_echo")
                    public String echo(String text) { return text + calls; }
                    @GebiAfter(method = "catalog_echo")
                    protected String suffix(String text) { return text + "!"; }
                }
                """.formatted(writeOptions));

        var compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "Compilation tests require a JDK");
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var options = List.of(
                "-classpath", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                "-processor", "lombok.launch.AnnotationProcessorHider$AnnotationProcessor," + ControllerProcessor.class.getName(),
                "-d", Files.createDirectory(temp.resolve("classes")).toString(),
                "-s", Files.createDirectory(temp.resolve("generated")).toString());
        try (var files = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            var sources = files.getJavaFileObjectsFromPaths(List.of(book, service));
            boolean success = compiler.getTask(null, files, diagnostics, options, null, sources).call();
            return new Compilation(success, diagnostics.getDiagnostics().stream()
                    .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                    .map(d -> d.getMessage(Locale.ROOT)).toList());
        }
    }
}
