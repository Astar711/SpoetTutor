# Requires the matching QA build on port 18080. The temporary second JVM shares the QA stores.
param([string]$ApplicationJar="$PSScriptRoot/../backend/sport-tutor-app/target/sport-tutor-app-0.1.0-SNAPSHOT.jar")
$ErrorActionPreference='Stop'
if(Get-NetTCPConnection -LocalPort 18081 -State Listen -ErrorAction SilentlyContinue){throw 'Second QA port in use'}
. "$PSScriptRoot/qa.ps1"
if((Invoke-RestMethod 'http://127.0.0.1:18080/actuator/health').status -ne 'UP'){throw 'Start QA first'}
$jar=(Resolve-Path -LiteralPath $ApplicationJar).Path
$env:SERVER_PORT='18081'
$svc=Start-Process "$env:JAVA_HOME/bin/java.exe" -ArgumentList @('-Xmx384m','-jar',('"' + $jar + '"')) -WindowStyle Hidden -RedirectStandardOutput "$PSScriptRoot/../logs/qa-second.log" -RedirectStandardError "$PSScriptRoot/../logs/qa-second-error.log" -PassThru
try {
  for ($i=0;$i -lt 60;$i++) {
    Start-Sleep 1
    if($svc.HasExited){throw 'Second instance exited before testing'}
    if(Select-String -Path "$PSScriptRoot/../logs/qa-second.log" -SimpleMatch 'Started SportTutorApplication'){break}
  }
  if($i -ge 60){throw 'Second instance timed out'}
  node "$PSScriptRoot/../frontend/tests/cluster.mjs"
  if($LASTEXITCODE){throw 'Multi-instance checks failed'}
  & "$PSScriptRoot/test-job-claims.ps1"
} finally {
  if(!$svc.HasExited){Stop-Process -InputObject $svc }
}
