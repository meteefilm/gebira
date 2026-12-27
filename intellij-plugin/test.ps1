param(
    [string]$IdeaHome = 'C:\Program Files\JetBrains\IntelliJ IDEA 2026.1.2',
    [string]$TemplatePom,
    [string]$Library = (Join-Path $PSScriptRoot '..')
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$root = New-Item -ItemType Directory -Path ("build/smoke-" + [guid]::NewGuid().ToString("N"))
[IO.Compression.ZipFile]::ExtractToDirectory("$PSScriptRoot/build/distributions/gebira-0.2.1.zip", $root.FullName)
$jar = "$root/gebira/lib/gebira.jar"
$libraryJar = Get-ChildItem "$Library/target/gebira-*.jar" | Where-Object Name -NotMatch 'sources|javadoc' | Select-Object -First 1
if (-not $libraryJar) { throw 'Build the Maven library first' }
$k = "$IdeaHome/plugins/Kotlin/kotlinc"
& "$k/bin/kotlinc.bat" -jvm-target 21 -cp "$jar;$k/lib/kotlin-compiler.jar" src/test/kotlin -d "$root/tests.jar"
if ($LASTEXITCODE) { throw 'Test compilation failed' }
& "$env:JAVA_HOME/bin/java.exe" -cp "$root/tests.jar;$jar;$k/lib/*" SmokeKt "$root" "$Library/src/main/java" $libraryJar.FullName
if ($LASTEXITCODE) { throw 'Smoke tests failed' }

# Optional offline processor integration. Use only a trusted local template POM.
if ($TemplatePom) {
    $pom = (Resolve-Path -LiteralPath $TemplatePom).Path
    Push-Location $root.FullName
    try {
        & "$env:JAVA_HOME/bin/java.exe" -cp "$root/tests.jar;$jar;$k/lib/*" FixtureKt
        if ($LASTEXITCODE) { throw 'Template rendering failed' }
        Copy-Item -LiteralPath $pom -Destination verify/pom.xml
        Set-Location verify
        & "$IdeaHome/plugins/maven/lib/maven3/bin/mvn.cmd" -o compile
        if ($LASTEXITCODE) { throw 'Offline compile failed' }
        foreach ($name in 'GeneratedBookService','BookServiceApiHooks','BatchChildren','LabController','GeneratedBookDAO') {
            if (!(Get-ChildItem target/classes -Recurse -Filter "$name.class")) { throw "Missing processor output $name" }
        }
    } finally {
        Pop-Location
    }
}
