# Launch with a separate pwsh -File process. Creates and removes only one random Compose project.
param([ValidateRange(1,200)][int]$Families=100,[ValidateRange(1,30)][int]$Minutes=6,[ValidateSet("baseline","tuned","")][string]$ProfileRun="")
. "$PSScriptRoot/lab.ps1"
$null=New-Item -ItemType Directory -Path "$PSScriptRoot/../验证记录" -Force
$env:ST_LAB_MINUTES=[string]$Minutes
$env:ST_LAB_FAMILIES=[string]$Families
$suffix=if($Minutes -eq 6 -and $Families -eq 100){''}else{"-${Families}x${Minutes}"}
$lab=New-SportLab 4
$env:ST_LAB_PROFILE=$ProfileRun
if($ProfileRun){
 $dir=Join-Path $PSScriptRoot "../验证记录/$ProfileRun"
 $null=New-Item -ItemType Directory -Path $dir -Force
 $env:ST_LAB_PROJECT=$lab.Project
 $env:ST_LAB_BINARY=(Get-FileHash -LiteralPath $jar).Hash
 Write-Output "Disposable project $($lab.Project)"
 if($ProfileRun -eq 'baseline' -and $env:ST_LAB_BINARY -ne '1CFA9329030D18A886EA1D138A0F34FBD17D4A2A1FCA77AC9AF5997B6260899F'){throw 'Expected the original V16 artifact'}
 $env:JAVA_TOOL_OPTIONS="-Xlog:gc,safepoint:file=logs/perf-$ProfileRun.log:time,uptime,level,tags"
 Write-Output "Binary $env:ST_LAB_BINARY"
}
try{
 Start-SportLab $lab
 Start-SportApp $lab 'sustained'
 node "$PSScriptRoot/../frontend/tests/load.mjs" --sustained
 if($LASTEXITCODE){throw 'Sustained test failed, inspect report'}
 $counts=Invoke-SportLabSql $lab "select count(*),sum(state='PAID'),sum(state='CLOSED'),(select count(*) from trade_pass),(select count(*) from trade_cash),(select coalesce(sum(amount),0) from trade_cash) from trade_order"
 $file=if($ProfileRun){"$dir/load.json"}else{"$PSScriptRoot/../验证记录/持续压测$suffix.json"}
 $report=Get-Content -LiteralPath $file -Raw | ConvertFrom-Json
 $inv=$report.invariants
 $values=$counts.Trim() -split '\s+'
 if([int]$values[0] -ne $inv.checked -or [int]$values[1] -ne $inv.issued -or [int]$values[2] -ne ($inv.checked-$inv.issued) -or [int]$values[3] -ne $inv.issued -or [int]$values[4] -ne $inv.issued -or [decimal]$values[5] -ne 1300*$inv.issued){throw 'SQL mismatch'}
 $mismatch=Invoke-SportLabSql $lab @'
select count(*) from trade_order o
 left join trade_pass p on p.origin=o.id
 left join (select order_id,count(*) n,sum(amount) amount from trade_cash group by order_id) c on c.order_id=o.id
 where o.total<>1300 or (o.state='PAID' and (p.id is null or p.child<>o.child or coalesce(c.n,0)<>1 or coalesce(c.amount,0)<>o.total))
    or (o.state='CLOSED' and (p.id is not null or c.n is not null));
'@
 if($mismatch -ne '0'){throw 'Per-order mismatch'}
 if($ProfileRun){
  $check=[ordered]@{orders=[int]$values[0];paid=[int]$values[1];closed=[int]$values[2];passes=[int]$values[3];cash=[int]$values[4];net=[decimal]$values[5];mismatch=[int]$mismatch}
  $check | ConvertTo-Json | Set-Content "$dir/sql-check.json" -Encoding utf8
  $plan=Get-Content "$PSScriptRoot/profile-plan.sql" -Raw
  Invoke-SportLabSql $lab $plan | Set-Content "$dir/plans.txt" -Encoding utf8
 }
 Write-Output "PASS checked each order against paid amount, owner and card, inconsistencies: $mismatch"
 Write-Output "PASS SQL orders, paid, closed, passes, cash rows, net CNY: $counts"
} finally { Remove-SportLab $lab }
