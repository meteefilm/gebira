# Gebira implementation plan

The Maven artifact `io.github.meteefilm:gebira` contains the annotations, processor, generation templates and runtime. The IntelliJ plugin has a separate build and ZIP in this repository. Consumers must be able to compile without the IDE. Use synthetic fixtures, mock persistence and a recording transaction manager throughout these checks.

## Delivery sequence

| Stage | Work | Evidence needed to proceed |
| --- | --- | --- |
| 1 | Agree on the Java API under `io.github.meteefilm.gebira` | The processor and plugin use the same annotation names, member types and defaults. |
| 2A | Package the runtime and compiler in one Maven JAR | The JAR contains the processor registration and templates. A separate consumer can resolve all runtime types. |
| 2B | Generate services, queries, controllers and API documentation | Positive fixtures compile. Invalid contracts produce diagnostics at the affected declaration. |
| 2C | Build the IntelliJ generator against the annotation contract | Source and compiled annotations yield equivalent options. Preview matches generated files. |
| 3 | Combine the three parallel tracks | A clean consumer compiles plugin output using only the packaged library and declared dependencies. Run the checks below before migration. |
| 4 | Migrate a representative consumer | Compare route names, JSON, validation, authorization, transaction outcomes and generated schemas against agreed behavior. Record intentional differences. |
| 5 | Review both artifacts together | Record the tested versions, results and unverified paths. Inspect the JAR and ZIP for application-specific packages, local paths and configuration. |

## Verification checklist

### Compiler and HTTP contracts

- [ ] Compile two unrelated package roots with `@GebiService`, `@GebiApi`, `@GebiMode`, `@GebiFile` and `@GebiChildren`. Recompile with prior output on the classpath. Check that handwritten classes survive and generated routes appear exactly once.
- [ ] Infer custom request and response contracts from method signatures. Compare JSON and OpenAPI for single results, typed lists and existing response wrappers. Reject ambiguous signatures, raw lists and duplicate routes.
- [ ] Exercise `@GebiList` arrays for `eq`, `like`, `gt`, `ge`, `lt`, `le`, `between`, `in` and `isNull`, plus scalar `orderBy`. Check parameter binding, optional bounds, empty collections, false and zero. Reject unknown fields and invalid type combinations.
- [ ] Compile each enabled mode alone and in combination. Standard D requires `@GebiSoftDelete` and updates the marked fields. R physically removes a row. A custom D owns deletion only when standard D is disabled. Reject overlapping handlers.
- [ ] Inspect the generated OpenAPI document. Each enabled mode has a distinct `oneOf` branch. Validate minimal and full examples where supported, including JSON supplied through `@GebiMode(example = ...)`. Check required fields, lookup keys and response types against actual requests.

### Service calls and transactions

- [ ] Call an annotated operation through HTTP, from another service and from the same instance. Assert one before/after pair per successful invocation, including nested calls. Check hook order, argument types and mode selectors.
- [ ] Send denied and malformed requests. Verify that no protected write occurs. Cover an absent row and failed handler separately. Ensure success hooks do not run on failure.
- [ ] Invoke writes through a Spring proxy. Record a commit on success. Inject handler and after-hook failures after a simulated write and verify rollback with zero commits. Check the same failure paths for nested writes in the same transaction. Record database durability as unverified by this test.

### IntelliJ and adoption

- [ ] Generate service and DAO files in an unrelated Java project. Check package resolution, key types, writable fields, D/R choices and imports. Confirm that cancellation, collisions and out-of-root paths leave existing files intact.
- [ ] Run headless plugin checks and record an IDE smoke test separately. Verify the installed ZIP can discover the library from the consumer classpath.
- [ ] Pin the library and processor to the same version. Keep the previous consumer source and plugin version available. If compatibility checks fail, restore the previous source and versions together, regenerate from a clean output directory and repeat the contract tests.
