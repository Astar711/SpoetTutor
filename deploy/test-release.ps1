#requires -Version 7.4
# Run against a new lab. Never use shared development or QA volumes.
param([string]$ApplicationJar="",[switch]$Worker)
$ErrorActionPreference='Stop'
if(-not $Worker){
  $shell=Join-Path $PSHOME ($IsWindows ? 'pwsh.exe' : 'pwsh')
  $parameters=@('-Worker')
  if($ApplicationJar){$parameters+=@('-ApplicationJar',$ApplicationJar)}
  & $shell -NoLogo -NoProfile -NonInteractive -File $PSCommandPath @parameters
  if($LASTEXITCODE){throw 'Release verification failed'}
  return
}
. "$PSScriptRoot/lab.ps1"
if($ApplicationJar){$jar=(Resolve-Path -LiteralPath $ApplicationJar).Path}
if(!(Test-Path -LiteralPath $jar -PathType Leaf)){throw 'Build the application first'}
$lab=New-SportLab 4
$lab.Port=18080
if([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains $lab.Port){
  throw 'Port 18080 is in use. Stop the QA application before isolated verification.'
}
$env:SPORT_CLOSURE_SECONDS='5'
$root=Split-Path $PSScriptRoot -Parent
$expected=@(Get-ChildItem "$root/backend/sport-tutor-app/src/main/resources/db/migration" -File -Filter 'V*.sql' -Name)
function Assert-SportMigrations {
  $actual=@(Invoke-SportLabSql $lab 'select script from flyway_schema_history where success=1')
  if(!$expected.Count -or (Compare-Object $expected $actual -CaseSensitive)){throw 'Migration set mismatch'}
}
try{
  Start-SportLab $lab
  Start-SportApp $lab 'release'
  Assert-SportMigrations
  Write-Output "PASS $($expected.Count) migrations"
  & "$PSScriptRoot/test.ps1"
  Stop-SportApp $lab
  & "$PSScriptRoot/test-restore.ps1" -Project $lab.Project
  Start-SportApp $lab 'restart'
  Assert-SportMigrations
  Write-Output "PASS restart and verified application SHA256 $((Get-FileHash $jar).Hash)"
} finally {
  Remove-SportLab $lab
}
