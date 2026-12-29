#requires -Version 7.4
# One disposable database, two application processes. Baseline mode expects pre-P3 behavior.
param([string]$BaselineJar, [ValidateRange(0,200)][int]$Samples=0, [switch]$Worker)
$ErrorActionPreference='Stop'
if (!$Worker) {
    $extra=@()
    if ($BaselineJar) { $extra=@('-BaselineJar',$BaselineJar) }
    & (Join-Path $PSHOME ($IsWindows ? 'pwsh.exe' : 'pwsh')) -NoProfile -File $PSCommandPath -Worker -Samples $Samples @extra
    if ($LASTEXITCODE) { throw 'Booking lock experiment failed' }
    return
}
. "$PSScriptRoot/lab.ps1"
if ($BaselineJar) { $jar=(Resolve-Path -LiteralPath $BaselineJar).Path }
$lab=New-SportLab 5
$peer=$lab.PSObject.Copy()
$peer.Port=18086
$ports=[Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port
foreach ($port in $lab.Port,$peer.Port,$lab.Db,$lab.Redis,$lab.Mq) {
    if ($ports -contains $port) { throw "Lab port $port is occupied" }
}
$env:SPORT_BOOKING_LAB=$lab.Project
$mode=$BaselineJar ? 'before' : 'after'
Write-Output "$mode SHA256 $((Get-FileHash -LiteralPath $jar).Hash)"
try {
    Start-SportLab $lab
    Invoke-SportLabSql $lab 'set global innodb_lock_wait_timeout=5'
    Start-SportApp $lab "booking-$mode"
    Start-SportApp $peer "booking-peer-$mode"
    Set-SportLab $lab
    if ((Invoke-SportLabSql $lab 'select count(*) from booking_entry') -ne '0') { throw 'Expected an empty lab' }
    node "$PSScriptRoot/../frontend/tests/booking-locks.mjs" $mode $Samples
    if ($LASTEXITCODE) { throw 'Booking lock checks failed' }
} finally {
    try { Stop-SportApp $peer } finally { Remove-SportLab $lab }
}
