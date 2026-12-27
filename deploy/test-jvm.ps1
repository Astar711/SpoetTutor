#requires -Version 7.4
# Use a separate PowerShell process. No input from development or QA data volumes.
param([string]$ApplicationJar,[switch]$Worker)
$ErrorActionPreference='Stop'
if(!$Worker){
  $extra=@()
  if($ApplicationJar){$extra=@('-ApplicationJar',$ApplicationJar)}
  & (Join-Path $PSHOME ($IsWindows ? 'pwsh.exe' : 'pwsh')) -NoProfile -File $PSCommandPath -Worker @extra
  if($LASTEXITCODE){throw 'JVM experiment failed'}
  return
}
. "$PSScriptRoot/lab.ps1"
if($ApplicationJar){$jar=(Resolve-Path -LiteralPath $ApplicationJar).Path}
$lab=New-SportLab 5
$out=Join-Path (Split-Path $PSScriptRoot) ("target/jvm-"+[guid]::NewGuid().ToString("N"))
$null=New-Item -Type Directory -Path $out
Write-Output "Experiment $out"
@{jar=(Get-FileHash $jar).Hash;driver=(Get-FileHash "$PSScriptRoot/jvm/probe.mjs").Hash;
  java=(& "$env:JAVA_HOME/bin/java" --version | Select-Object -First 1);node=(node -v);cpu=[Environment]::ProcessorCount
} | ConvertTo-Json | Set-Content "$out/environment.json"
$session=''
$cases='platform-12-448','virtual-12-448','platform-4-448','virtual-4-448','platform-12-224'
try{
  Start-SportLab $lab
  $n=0
  $next=$null
  foreach($case in ($cases+$cases[4..0])){
    $n++
    $tag="$n-$case"
    $type,$size,$heap=$case.Split('-')
    $env:SPRING_THREADS_VIRTUAL_ENABLED=($type -eq 'virtual').ToString().ToLowerInvariant()
    $env:SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE=$size
    $env:JAVA_TOOL_OPTIONS="-XX:+UseG1GC -Xlog:gc,safepoint:file=logs/jvm-$tag.log:time,uptime,level,tags"
    Start-SportApp $lab $tag -HeapMiB $heap
    # Keep jcmd and jfr from trying to rotate the application's active GC log.
    $env:JAVA_TOOL_OPTIONS=$null
    if($next){
      $delay=$next-[datetime]::UtcNow
      if($delay.Ticks -gt 0){Start-Sleep -Duration $delay}
    }
    $next=[datetime]::UtcNow.AddSeconds(25)
    $session=$session | node "$PSScriptRoot/jvm/probe.mjs" $out $tag $lab.Service.Id $n
    if($LASTEXITCODE -or !$session){throw "Probe failed $tag"}
    $report=Get-Content "$out/$tag.json" -Raw | ConvertFrom-Json
    $slots=$report.slots -join ','
    if($slots -notmatch '^\d+(,\d+){4}$'){throw 'Invalid fixture IDs'}
    $holds=Invoke-SportLabSql $lab "select count(*) from (select slot from booking_entry where slot in ($slots) and state='HOLD' group by slot having count(*)=1) t"
    if($holds -ne '5'){throw 'Slot reservation invariant failed'}
    Stop-SportApp $lab
    Copy-Item "$PSScriptRoot/../logs/jvm-$tag.log" $out
    Write-Output "PASS $tag, $holds unique reservations"
  }
  node "$PSScriptRoot/jvm/analyze.mjs" $out
  if($LASTEXITCODE){throw 'Invalid samples'}
} finally { Remove-SportLab $lab }
