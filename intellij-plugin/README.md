# Gebira for IntelliJ IDEA

Generate Service source from a Jakarta persistence entity or configure an existing
GebiService. The plugin previews the Java code and the library's annotation schema
before any changes.

## Generate a service

1. Add the Gebira library and annotation processor to your Java project and finish dependency indexing.
2. Right-click an entity under `<base>.backend.hb.entity.<module>` in the Project view or editor. Choose **Gebira: Generate Service…**.
3. Select CRUD or the individual FIND, LIST, UPDATE operations. Select the required update modes and editable properties. Insert and update are the initial update modes.
4. Open the **List filters** tab to configure property names for equality, LIKE, ordered comparisons, ranges, collections, null checks and ordering.
5. The **Fields** tab identifies the entity property names, key and writable columns.
6. Enable **Also create a DAO extension** if you need a source DAO to customize.
7. Review the file preview and select **Generate**. The library's Maven annotation processor produces the generated base classes during compilation.

The Service uses `@GebiService` and extends `Generated<Entity>Service`.
List filters use `@GebiList`. A DAO extension for read operations extends the
processor-generated DAO. A write-only DAO extends the library's `BaseDAO`.

## Configure an existing Service

Right-click an existing Java Service with `@GebiService` and choose
**Gebira: Configure Service…**. The Service must have an entity class configured.
The wizard loads explicitly supplied annotation attributes and defaults. The preview
shows the complete resulting source. Applying changes performs a single undoable IDE
write command on the changed attribute values, preserving other annotation attributes,
methods, imports and surrounding comments. Values containing embedded comments must
be edited manually. Creation refuses to overwrite an existing file.

## Compatibility and offline build

The current release targets IntelliJ IDEA 2026.1 (261.*), Java and Jakarta persistence.
The project uses Java PSI to read Gebira annotations from source or dependency JARs.
Reload Maven if the schema cannot be found. A supported entity uses an explicit table,
field-based column mappings and a boxed single or embedded ID. CHILDREN and custom
projections need their own application-specific configuration.

Use PowerShell 7 with JDK 25 and an installed IntelliJ IDEA 2026.1 SDK. These commands
use the SDK in place and produce the plugin ZIP without including SDK binaries.

```powershell
./build.ps1
./test.ps1
```

The local Maven library must be built before testing. Use `-IdeaHome` and `-Library`
when they are in different locations.

The ZIP is written to `build/distributions/gebira-0.1.0.zip`. In a separate review
environment it can be installed using Settings → Plugins → Install Plugin from Disk.

Automated smoke coverage includes PSI annotation discovery from source and JAR,
missing dependencies, generated source paths and contents, collisions, and the
annotation edit plan. Live IDE interaction needs a manual check.
