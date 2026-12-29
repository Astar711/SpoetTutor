#requires -Version 7.4
# Only for a fresh disposable MySQL stack. An optional trusted pre-P2 build reproduces both races on schema V39.
param([string]$BaselineJar, [switch]$Worker)
$ErrorActionPreference='Stop'
if (!$Worker) {
    $extra=@()
    if ($BaselineJar) { $extra=@('-BaselineJar',$BaselineJar) }
    & (Join-Path $PSHOME ($IsWindows ? 'pwsh.exe' : 'pwsh')) -NoProfile -File $PSCommandPath -Worker @extra
    if ($LASTEXITCODE) { throw 'Teaching media lab failed' }
    return
}
. "$PSScriptRoot/lab.ps1"
$lab=New-SportLab 5
$target=(Resolve-Path -LiteralPath $jar).Path
$ports=[Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port
foreach ($port in $lab.Port,$lab.Db,$lab.Redis,$lab.Mq) {
    if ($ports -contains $port) { throw "Lab port $port is occupied" }
}
$env:SPORT_MEDIA_LAB=$lab.Project
$env:SPORT_CLOSURE_SECONDS='2'
try {
    Start-SportLab $lab
    if ($BaselineJar) { $jar=(Resolve-Path -LiteralPath $BaselineJar).Path }
    Start-SportApp $lab 'media-seed'
    if ((Invoke-SportLabSql $lab 'select count(*) from teaching_record') -ne '0') { throw 'Expected an empty lab' }
    if ($BaselineJar -and (Invoke-SportLabSql $lab 'select max(version+0) from flyway_schema_history where success=1') -ne '39') { throw 'Expected V39 schema' }
    node "$PSScriptRoot/../frontend/tests/media-lab.mjs" seed
    if ($LASTEXITCODE) { throw 'Failed to create photo fixture' }
    if ($BaselineJar) {
        node "$PSScriptRoot/../frontend/tests/media-lab.mjs" legacy
        if ($LASTEXITCODE) { throw 'Unexpected baseline behavior' }
        Stop-SportApp $lab
        $jar=$target
        Start-SportApp $lab 'media-upgrade'
    }
    if ((Invoke-SportLabSql $lab "select count(*) from flyway_schema_history where success=1 and version='40'") -ne '1') { throw 'Missing V40' }
    node "$PSScriptRoot/../frontend/tests/media-lab.mjs" ($BaselineJar ? 'upgrade' : 'current') $target
    if ($LASTEXITCODE) { throw 'Concurrency and rollback checks failed' }
} finally {
    Remove-SportLab $lab
}
