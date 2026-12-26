#requires -Version 7.4
# Reproduce a single 120 x 15 run. Each invocation has independent output, credentials and storage.
param([Parameter(Mandatory)][ValidateSet('baseline','tuned')][string]$ProfileRun,
      [switch]$LogIO,
      [switch]$LayerProbe,
      [switch]$SharedDisk,
      [string]$Source161="$PSScriptRoot/../artifacts/releases/SportTutor-V16.1.zip",
      [string]$BaselineArchive="$PSScriptRoot/../artifacts/releases/SportTutor-V16.zip")
$ErrorActionPreference='Stop'
if($SharedDisk -and !$LayerProbe){throw 'SharedDisk applies to the paired V16.1 diagnostic only'}
$root=Split-Path $PSScriptRoot -Parent
$jar='backend/sport-tutor-app/target/sport-tutor-app-0.1.0-SNAPSHOT.jar'
$work=Join-Path $root ('target/profile-'+$ProfileRun+'-'+[guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory -Path "$work/deploy","$work/frontend/tests","$work/验证记录",(Split-Path "$work/$jar" -Parent) -Force
foreach($item in 'compose.yaml','mysql','lab.ps1','init-local.ps1','local.ps1','test-sustained.ps1','profile-plan.sql','profile-report.mjs','profile-locks.ps1','profile-storage.ps1','profile-io.ps1','profile-io.mjs','profile-layers.py','analyze-layers.py'){
 Copy-Item -LiteralPath "$PSScriptRoot/$item" -Destination "$work/deploy/" -Recurse
}
foreach($file in 'profile.mjs','load.mjs'){Copy-Item -LiteralPath "$root/frontend/tests/$file" -Destination "$work/frontend/tests/"}
if($LayerProbe){
 if($ProfileRun -ne 'tuned'){throw 'For layered tests, use tuned and the dedicated V16.1 archive option'}
 $LogIO=$true
 if((Get-FileHash -LiteralPath $Source161).Hash -ne '866586F9106ACDF7690EE83C95E99CDDB134922433E6F4C5D762389E591F034F'){throw 'Expected the original V16.1 archive'}
 $zip=[IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $Source161).Path)
 try{
   [IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry($jar),"$work/$jar")
   [IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry('deploy/compose.yaml'),"$work/deploy/compose.yaml",$true)
 }finally{$zip.Dispose()}
 if((Get-FileHash "$work/$jar").Hash -ne '3BFE5111DE4EC37C612372786DAFE171E6C87CA67CE4905D2DD903DE6C79C694'){throw 'Unexpected application'}
 # Enable the same small set of mutex counters in both labs. Only edit the private copy.
 $compose=Get-Content "$work/deploy/compose.yaml" -Raw
 $flags=@('--performance-schema-instrument=wait/synch/mutex/sql/MYSQL_BIN_LOG%=ON','--performance-schema-instrument=wait/synch/mutex/innodb/log%=ON')
 if($SharedDisk){$flags+=@('--innodb-io-capacity=200','--innodb-io-capacity-max=400')}
 $command=ConvertTo-Json -InputObject $flags -Compress
 $compose.Replace('  mysql:',"  mysql:`n    command: $command")|Set-Content "$work/deploy/compose.yaml" -Encoding utf8
}elseif($ProfileRun -eq 'baseline'){
 if((Get-FileHash -LiteralPath $BaselineArchive).Hash -ne 'AB03233FDBB7EC6A9C4C7A2FAA7D08365A46BEA657FCA8193B90E10D362F8ADF'){throw 'V16 archive checksum mismatch'}
 $inputZip=[IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $BaselineArchive).Path)
 try{
   [IO.Compression.ZipFileExtensions]::ExtractToFile($inputZip.GetEntry($jar),"$work/$jar")
   [IO.Compression.ZipFileExtensions]::ExtractToFile($inputZip.GetEntry('deploy/compose.yaml'),"$work/deploy/compose.yaml",$true)
 }finally{$inputZip.Dispose()}
}else{
 Copy-Item -LiteralPath "$root/$jar" -Destination "$work/$jar"
}
$pwsh=(Get-Process -Id $PID).Path
Push-Location $work
try {
 Write-Output "Isolated replay workspace $work"
 $proc=Start-Process -FilePath $pwsh -WindowStyle Hidden -WorkingDirectory $work -PassThru -ArgumentList @('-NoProfile','-File','deploy/test-sustained.ps1','-Families','120','-Minutes','15','-ProfileRun',$ProfileRun) -RedirectStandardOutput "$work/$ProfileRun.log" -RedirectStandardError "$work/$ProfileRun.err.log"
 $dir="$work/验证记录/$ProfileRun"
 while(!$proc.HasExited -and (!(Test-Path "$dir/probes.jsonl") -or (Get-Item "$dir/probes.jsonl").Length -eq 0)){Start-Sleep 1}
 if($proc.HasExited){throw 'Load driver did not reach measurement, check the run logs'}
 if($LogIO){
   $io=Start-Process -FilePath $pwsh -WindowStyle Hidden -WorkingDirectory $work -PassThru -ArgumentList @('-NoProfile','-File','deploy/profile-io.ps1','-ProfileRun',$ProfileRun) -RedirectStandardOutput "$work/io.log" -RedirectStandardError "$work/io.err.log"
 }
 $since=(Get-Content "$dir/probes.jsonl" -First 1|ConvertFrom-Json).ms
 if($LayerProbe){
   $project=(Select-String -Path "$work/$ProfileRun.log" -Pattern 'Disposable project (sporttutor-lab-[a-f0-9]{32})'|Select-Object -First 1).Matches[0].Groups[1].Value
   if($project -notmatch '^sporttutor-lab-[a-f0-9]{32}$'){throw 'Missing lab identifier'}
   $end=[long][Math]::Floor($since/1000)+893
   $layers=Start-Process -FilePath python -WindowStyle Hidden -WorkingDirectory $work -PassThru -ArgumentList @('-X','utf8','deploy/profile-layers.py',$project,"验证记录/$ProfileRun",$end) -RedirectStandardOutput "$work/layers.log" -RedirectStandardError "$work/layers.err.log"
 }
 while(!$proc.HasExited -and [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-$since -lt 165000){Start-Sleep 1}
 if(!$proc.HasExited){& "$work/deploy/profile-locks.ps1" -ProfileRun $ProfileRun}
 while(!$proc.HasExited -and [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-$since -lt 718000){Start-Sleep 1}
 if(!$proc.HasExited){& "$work/deploy/profile-storage.ps1" -ProfileRun $ProfileRun}
 $proc.WaitForExit()
 if($proc.ExitCode -or !(Test-Path "$dir/sql-check.json")){throw 'Incomplete run, check the isolated logs'}
 node deploy/profile-report.mjs $ProfileRun
 if($LASTEXITCODE){throw 'Report generation failed'}
 if($LogIO){
   $io.WaitForExit()
   if($io.ExitCode){throw 'Database I/O sampler failed, check io.err.log'}
   node deploy/profile-io.mjs $ProfileRun
   if($LASTEXITCODE){throw 'Failed to align database file I/O snapshots'}
 }
 if($LayerProbe){
   $layers.WaitForExit()
   if($layers.ExitCode){throw 'Layer probe failed, check layers.err.log'}
   python -X utf8 deploy/analyze-layers.py $dir
   if($LASTEXITCODE){throw 'Layer analysis failed'}
 }
 Write-Output "Verified results at $dir"
} finally {
 # Let the load job release only its own compose project even if a probe fails.
 if($proc -and !$proc.HasExited){$proc.WaitForExit()}
 Pop-Location
}
