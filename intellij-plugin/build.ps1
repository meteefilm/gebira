param([string]$IdeaHome = 'C:\Program Files\JetBrains\IntelliJ IDEA 2026.1.2')
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$compiler=Join-Path $IdeaHome 'plugins/Kotlin/kotlinc/bin/kotlinc.bat'
$classpath=(Get-ChildItem "$IdeaHome/lib/*.jar","$IdeaHome/plugins/java/lib/*.jar" | ForEach-Object FullName) -join ';'
$lib='build/package/gebira/lib'
New-Item -Path $lib,'build/distributions' -ItemType Directory -Force | Out-Null
$jar="$lib/gebira.jar"
[IO.File]::WriteAllText("$PSScriptRoot/build/compiler.args", ('-jvm-target 21 -classpath "' + $classpath.Replace('\','/') + '" src/main/kotlin -d ' + $jar))
& $compiler '@build/compiler.args'
if ($LASTEXITCODE) {throw 'Kotlin compile failed'}
& jar --update --file $jar -C src/main/resources .
if ($LASTEXITCODE) {throw 'Cannot add plugin descriptor'}
$zip="$PSScriptRoot/build/distributions/gebira-0.1.0.zip"
[IO.Compression.ZipFile]::CreateFromDirectory("$PSScriptRoot/build/package","$zip.tmp")
[IO.File]::Move("$zip.tmp",$zip,$true)
Get-Item $zip | Select-Object FullName,Length
