# Gebira

Spring Boot API generation in a single Maven artifact. Includes annotations, a javac processor, templates, shared DAO and service helpers, and Springdoc integration. The [IntelliJ IDEA plugin](intellij-plugin/README.md) is optional.

## Install locally

Use a JDK 25 Maven environment. The reference build uses Spring Boot 3.5.6, Springdoc 2.8.13 and Lombok 1.18.46. Run `mvn clean install` from a fresh checkout. Use `mvn -o clean install` with a primed Maven cache. This snapshot is installed locally and has no public registry release.

For a Spring Boot parent project set `gebira.version` to `0.1.0-SNAPSHOT` and `lombok.version` to `1.18.46`. Add these entries under dependencies.

```xml
<dependency>
  <groupId>io.github.meteefilm</groupId>
  <artifactId>gebira</artifactId>
  <version>${gebira.version}</version>
</dependency>
<dependency>
  <groupId>org.projectlombok</groupId>
  <artifactId>lombok</artifactId>
  <scope>provided</scope>
</dependency>
```

Merge this into the Maven compiler plugin configuration. Reload Maven and run `mvn clean compile`. Generated Java lives under `target/generated-sources/annotations`. Keep handwritten code in `src/main/java`.

```xml
<configuration>
  <annotationProcessorPathsUseDepMgmt>true</annotationProcessorPathsUseDepMgmt>
  <annotationProcessorPaths>
    <path>
      <groupId>io.github.meteefilm</groupId>
      <artifactId>gebira</artifactId>
      <version>${gebira.version}</version>
    </path>
    <path>
      <groupId>org.projectlombok</groupId>
      <artifactId>lombok</artifactId>
      <version>${lombok.version}</version>
    </path>
  </annotationProcessorPaths>
</configuration>
```

## First service

Place the application class at the root of the consumer package. The [compiler fixture](src/test/java/io/github/meteefilm/gebira/CompilerTest.java) contains the complete Book entity and service. With an entity in `example.backend.hb.entity.catalog`, create this service.

```java
package example.backend.hb.service.catalog;

import example.backend.hb.entity.catalog.Book;
import io.github.meteefilm.gebira.annotation.*;

@GebiService(module = "catalog", entity = Book.class,
    generate = GebiService.Operation.CRUD,
    modes = {GebiService.Mode.I, GebiService.Mode.U})
@GebiList(like = "title", orderBy = "id")
public class BookService extends GeneratedBookService {}
```

Generated POST routes under `/rest/internal/catalog` include `catalog_book_find` (primary key), `catalog_book_list` (declared filters) and `catalog_book_update` (write modes). A missing row returns errorcode 1. Inspect the consuming application's OpenAPI document for the exact request contract.

- Select modes explicitly. Omitting modes enables I, U, D and R for generated UPDATE. D sets fields marked with `@GebiSoftDelete`. R physically deletes the row. Soft-delete fields are excluded from implicit writes. Guard any explicit opt-in separately.
- Use `@GebiRequired` for field requirements, `@GebiMode` for custom writes and `@GebiApi` for custom routes. Keep business logic in services and parameterized queries in DAOs. Use a dedicated read projection for sensitive entities. Review all serialized properties.
- Bind a verified actor with `AuthContext.bind(request, verifiedId, policy::allows)` in the application's authentication filter. The policy checks the actor and operation, including the mode suffix such as `catalog_book_update:U`. Unbound access is rejected. Application code owns identity, record ownership and file URL resolution.
- Generated service methods run their hooks. For custom APIs with hooks the controller calls the generated `<Service>ApiHooks.invoke_<route>(service, request)` entry. Use that entry in another service to apply the same checks and hooks. Calling a handwritten method directly bypasses this entry. Protect direct entry points independently.
- Put a Spring-managed transaction around a sequence of writes and let failures propagate through the outer boundary. When hooks must share the transaction, invoke the hook entry inside that boundary. A direct self-call does not establish a new proxy transaction.

## Verification

Run `mvn test` for compiler, mock transaction, authorization, child grouping and OpenAPI tests. The [plugin instructions](intellij-plugin/README.md) cover generation, configuration and local ZIP builds. See the [implementation plan](docs/implementation.md) for further integration checks and rollout criteria.
