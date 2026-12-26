param([switch]$QA)
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
if ($QA) {
    . "$PSScriptRoot/qa.ps1"
} else {
    . "$PSScriptRoot/local.ps1"
    docker compose -f "$PSScriptRoot/compose.yaml" up -d --wait
    if ($LASTEXITCODE) {throw 'Local dependencies not ready'}
}
$jar=Join-Path $root 'backend/sport-tutor-app/target/sport-tutor-app-0.1.0-SNAPSHOT.jar'
if (!(Test-Path -LiteralPath $jar)) {throw 'Run deploy/build.ps1 first'}
& "$env:JAVA_HOME\bin\java.exe" -Xmx512m -jar $jar
if ($LASTEXITCODE) {throw 'SportTutor stopped with an error'}
