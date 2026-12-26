#requires -Version 7.4
# Two growing synthetic populations, never a shared development or QA database.
param([switch]$LabProcess, [string]$ApplicationJar="")
$ErrorActionPreference='Stop'
if (-not $LabProcess) {
  $shell=Join-Path $PSHOME ($IsWindows ? 'pwsh.exe' : 'pwsh')
  & $shell -NoLogo -NoProfile -NonInteractive -File $PSCommandPath -LabProcess -ApplicationJar $ApplicationJar
  if ($LASTEXITCODE) { throw 'Isolated database audit failed' }
  return
}
. "$PSScriptRoot/lab.ps1"
if ($ApplicationJar) { $jar=(Resolve-Path -LiteralPath $ApplicationJar).Path }
$lab=New-SportLab 6
if ($lab.Project -notmatch '^sporttutor-lab-[a-f0-9]{32}$' -or $lab.Port -ne 18086 -or $lab.Db -ne 13311) {
  throw 'Disposable project required'
}
$out=Join-Path $PSScriptRoot ("../target/audit-" + [guid]::NewGuid().ToString("N"))
$null=New-Item -ItemType Directory -Path $out
Write-Output "Experiment $out"
function Invoke-AuditSql([string]$sql) {
  Invoke-SportLabSql $lab "SET time_zone='+08:00'; $sql"
}
function Get-AuditDigest {
  # Normalized SELECT statements only. Compare snapshots without resetting MySQL's counters.
  $rows=Invoke-AuditSql @"
select digest,count_star,sum_timer_wait,sum_rows_examined,sum_rows_sent,sum_sort_rows,
       sum_created_tmp_disk_tables,sum_errors,left(digest_text,200)
from performance_schema.events_statements_summary_by_digest
where schema_name=database() and digest_text like 'SELECT %'
  and digest_text not like '%performance_schema%' and digest is not null;
"@
  $result=@{}
  foreach($row in $rows) {
    $fields=$row -split "\t",9
    if($fields.Count -ne 9) {throw 'Invalid digest snapshot'}
    $result[$fields[0]]=$fields
  }
  return $result
}
function Save-AuditDigest([hashtable]$before,[int]$size) {
  $after=Get-AuditDigest
  $deltas=foreach($hash in $after.Keys) {
    $fields=$after[$hash]
    $values=foreach($i in 1..7) {
      $prior=if ($before.ContainsKey($hash)) { [long]$before[$hash][$i] } else { 0 }
      [long]$fields[$i]-$prior
    }
    if($values[0] -le 0) {continue}
    [pscustomobject][ordered]@{
      calls=$values[0]; totalMs=[math]::Round($values[1]/1e9,3)
      rowsExamined=$values[2]; rowsSent=$values[3]; sortRows=$values[4]
      diskTmp=$values[5]; errors=$values[6]; digest=$hash; sqlPrefix=$fields[8]
    }
  }
  if(-not $deltas) {throw 'Missing MySQL statement statistics'}
  $deltas | Sort-Object totalMs -Descending | Export-Csv "$out/selects-$size.csv" -Encoding utf8
}
function Save-AuditMetrics([string]$label) {
  $token=(Get-Content -Raw "$PSScriptRoot/.secrets/local/sport.metrics.token").Trim()
  $metrics=Invoke-RestMethod -Uri "http://127.0.0.1:18086/actuator/prometheus" `
    -Headers @{Authorization="Bearer $token"} -MaximumRedirection 0 -TimeoutSec 10
  $samples=$metrics -split "\r?\n" | Where-Object {
    $_ -match '^(hikaricp_connections_(acquire_seconds|timeout|usage_seconds|max)|process_cpu_time|jvm_gc_pause_seconds_(sum|count))'
  }
  if(-not ($samples -match '^hikaricp_connections_acquire_seconds_count')) {throw 'Missing pool metrics'}
  $samples | Set-Content -Encoding utf8 "$out/metrics-$label.txt"
}
function Save-AuditPlans([int]$size) {
  $plans=Get-Content -Raw -Encoding utf8 "$PSScriptRoot/audit/plans.sql"
  $lines=Invoke-AuditSql $plans
  foreach($label in 'member.orderedSetDifference','usage.aggregateSetDifference') {
    $pos=[array]::IndexOf($lines,$label)
    if($pos -lt 0 -or $lines[$pos+1] -ne '0') {throw "Comparison failed $label"}
  }
  $lines | Set-Content -Encoding utf8 "$out/plans-$size.txt"
}
try {
  Start-SportLab $lab
  # Exercise opt-in cleanup only inside this child process and disposable stack.
  $env:SPORT_OUTBOX_REDACT='true'
  $env:SPORT_OUTBOX_RETENTIONINTERVALMS='2000'
  $env:SPORT_OUTBOX_RETENTIONDELAYMS='2000'
  Start-SportApp $lab "database-audit"
  if ((Invoke-AuditSql "select count(*) from trade_order") -ne '0') { throw 'Fresh database required' }
  $schema=Invoke-AuditSql "select version from flyway_schema_history where success=1 order by installed_rank desc limit 1"
  $version=Invoke-AuditSql 'select version()'
  [ordered]@{jar=(Get-FileHash $jar).Hash;mysql=$version;schema=$schema;node=(node -v);clock='+08:00'} |
      ConvertTo-Json | Set-Content -Encoding utf8 "$out/environment.json"
  Invoke-AuditSql @"
select table_name,index_name,non_unique,group_concat(concat(column_name,if(collation='D',' DESC','')) order by seq_in_index)
from information_schema.statistics where table_schema=database()
group by table_name,index_name,non_unique order by table_name,index_name;
"@ | Set-Content -Encoding utf8 "$out/indexes.tsv"
  $seed=Get-Content -Encoding utf8 -Raw "$PSScriptRoot/audit/seed.sql"
  $from=0
  foreach ($size in 1000,50000) {
    Invoke-AuditSql "set @lo=$from; set @hi=$size; $seed" | Out-Null
    $shape=Invoke-AuditSql "select count(*),(select count(*) from trade_cash),(select count(*) from trade_mock_channel),(select count(*) from member_child where id>10000),(select count(*) from teaching_record) from trade_order"
    if(($shape -split '\s+').Count -ne 5 -or @($shape -split '\s+' | Where-Object {[int]$_ -ne $size}).Count) { throw "Bad fixture shape $shape" }
    Write-Output "PASS fixture $size"
    Save-AuditPlans $size
    # Keep the two batches in independent API quota windows.
    if($size -eq 50000) {
      Start-Sleep -Milliseconds (61000-([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()%60000))
    }
    $before=Get-AuditDigest
    Save-AuditMetrics "$size-start"
    node "$PSScriptRoot/audit/probe.mjs" $out $size
    if ($LASTEXITCODE) { throw 'HTTP audit failed' }
    Save-AuditMetrics "$size-end"
    Save-AuditDigest $before $size
    $from=$size
  }
  if ([int]$schema -ge 35) {
    Invoke-AuditSql @"
update booking_entry set state='ABSENT',attendance_revision=1,pass_id=5 where order_id=2;
update trade_pass set used=1,child=10002 where id=5;
update booking_entry set state='ABSENT',attendance_revision=1,fulfilled_at='2017-11-08' where order_id=3;
insert into finance_bill(coach,period,base,total,state) values(3,'2017-11',0,0,'OPEN');
update booking_entry set state='PRESENT',attendance_revision=1,fulfilled_at=null,value_served=null where order_id=4;
update ops_notice set body='different' where id=100002;
update ops_event set delivered_at=now()-interval 100 day where id in (100001,100002);
"@
    $ids=Invoke-AuditSql "select group_concat(id order by order_id) from booking_entry where order_id in (2,3,4)"
    node "$PSScriptRoot/audit/probe.mjs" $out corrections $ids
    if ($LASTEXITCODE) { throw 'Attendance checks failed' }
    $verified=Invoke-AuditSql @"
select (select count(*) from teaching_correction)=2
 and (select used from trade_pass where id=5)=1
 and (select count(*) from finance_line where period='2018-01' and coach=3 and amount=20)=1
 and (select count(*) from finance_line where period='2017-11')=0
 and (select state from booking_entry where order_id=3)='ABSENT'
 and (select state from booking_entry where order_id=2)='DONE'
 and (select state from booking_entry where order_id=4)='BOOKED';
"@
    if($verified -ne '1') {throw 'Correction, ledger or pass mismatch'}
    for($retry=0;$retry -lt 12;$retry++){
      $verified=Invoke-AuditSql "select count(*) from ops_event e join ops_notice n on n.id=e.id where e.id=100001 and e.redacted_at is not null and e.body='' and length(n.body)>0 and exists(select 1 from ops_event where id=100002 and redacted_at is null)"
      if($verified -eq '1'){break}
      Start-Sleep -Seconds 1
    }
    if($verified -ne '1') {throw 'Outbox cleanup not verified'}
    Write-Output 'PASS correct, replay, rollback, unchanged pass consumption and selective redaction'
  }
  # Break matching in only one direction at a time. Leave order amounts unchanged.
  Invoke-AuditSql "delete from trade_mock_channel where reference_id='PAY-1' and order_id=1;"
  node "$PSScriptRoot/audit/probe.mjs" $out unmatched
  if ($LASTEXITCODE) { throw 'Missing posted receipt probe failed' }
  Invoke-AuditSql "insert into trade_mock_channel(order_id,reference_id,amount,scenario,state,due) values(1,'OTHER-1',100,'INSTANT','POSTED',now());"
  node "$PSScriptRoot/audit/probe.mjs" $out mismatch
  if ($LASTEXITCODE) { throw 'Mismatch probe failed' }
  Write-Output "PASS audit completed $out"
} finally {
  Remove-SportLab $lab
}
