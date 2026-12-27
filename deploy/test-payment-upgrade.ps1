#requires -Version 7.4
# Run only with trusted builds of this repository. No existing data volumes are used.
param([Parameter(Mandatory)][string]$BaselineJar,[string]$ApplicationJar,[switch]$Worker)
$ErrorActionPreference='Stop'
if(!$Worker){
  $extra=@()
  if($ApplicationJar){$extra=@('-ApplicationJar',$ApplicationJar)}
  & (Join-Path $PSHOME ($IsWindows ? 'pwsh.exe' : 'pwsh')) -NoProfile -File $PSCommandPath -Worker -BaselineJar $BaselineJar @extra
  if($LASTEXITCODE){throw 'Payment upgrade verification failed'}
  return
}
. "$PSScriptRoot/lab.ps1"
$target=if($ApplicationJar){(Resolve-Path -LiteralPath $ApplicationJar).Path}else{(Resolve-Path -LiteralPath $jar).Path}
$jar=(Resolve-Path -LiteralPath $BaselineJar).Path
if($target -eq $jar){throw 'Expected distinct builds'}
$env:SPORT_REMOTE_ENABLED='false'
$lab=New-SportLab 5
$env:SPORT_UPGRADE_LAB=$lab.Project
try {
  Start-SportLab $lab
  Start-SportApp $lab 'upgrade-source'
  if((Invoke-SportLabSql $lab "select max(version+0) from flyway_schema_history where success=1") -ne '35'){throw 'Expected V37 baseline'}
  node "$PSScriptRoot/payment/upgrade.mjs" seed
  if($LASTEXITCODE){throw 'Seeding failed'}
  Stop-SportApp $lab
  $jar=$target
  Start-SportApp $lab 'upgrade-target'
  if((Invoke-SportLabSql $lab "select count(*) from flyway_schema_history where success=1 and version='39'") -ne '1'){throw 'Missing V39'}
  node "$PSScriptRoot/payment/upgrade.mjs" verify
  if($LASTEXITCODE){throw 'Upgrade failed'}
  $actual=Invoke-SportLabSql $lab "select concat(count(*),':',sum(amount),':',(select count(*) from trade_channel_task),':',(select count(*) from trade_pass)) from trade_cash where channel='MOCK'"
  if($actual -ne '3:1950.00:0:2'){throw 'Unexpected ledger'}
  Write-Output 'PASS V37 to V39: paid order, old pending order, partial refund and no remote tasks'
} finally {Remove-SportLab $lab}
