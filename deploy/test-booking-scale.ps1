#requires -Version 7.4
param([switch]$LabProcess)

# lab.ps1 changes process-wide connection and privacy settings. Keep them out of
# the caller, even if seeding, validation, or cleanup terminates with an error.
if (-not $LabProcess) {
    $pwsh = Join-Path $PSHOME ($IsWindows ? 'pwsh.exe' : 'pwsh')
    & $pwsh -NoLogo -NoProfile -NonInteractive -File $PSCommandPath -LabProcess
    if ($LASTEXITCODE) { throw "Booking experiment failed with exit code $LASTEXITCODE" }
    return
}

# A fresh local lab only. Neither the QA nor development schema is seeded here.
. "$PSScriptRoot/lab.ps1"
$lab = New-SportLab 5
$out = Join-Path $PSScriptRoot ("../target/booking-scale-" + [guid]::NewGuid().ToString('N'))
$null = New-Item -ItemType Directory -Path $out
Write-Output "Booking experiment $out"
try {
    if ($lab.Port -ne 18085 -or $lab.Project -notmatch '^sporttutor-lab-[a-f0-9]{32}$') {throw 'Expected fresh lab'}
    Start-SportLab $lab
    Start-SportApp $lab 'booking'
    if ((Invoke-SportLabSql $lab "select count(*) from booking_entry") -ne '0') {throw 'Expected empty calendar'}
    $digits = "(select 0 d union all select 1 union all select 2 union all select 3 union all select 4 union all select 5 union all select 6 union all select 7 union all select 8 union all select 9)"
    $batches = foreach ($i in 0..9) {
@"
INSERT INTO booking_slot(id,series_id,product,coach,venue,campus,starts,ends,capacity,minimum)
SELECT 1001+n,1001+n,1,3,1,1,
  timestampadd(hour,24*(n DIV 10)+8+mod(n,10),'2042-01-01'),
  timestampadd(hour,24*(n DIV 10)+9+mod(n,10),'2042-01-01'),1,1
FROM (SELECT 10000*$i+a.d+10*b.d+100*c.d+1000*e.d n
 FROM $digits a CROSS JOIN $digits b CROSS JOIN $digits c CROSS JOIN $digits e) t ORDER BY n;
"@
    }
    Invoke-SportLabSql $lab ($batches -join [Environment]::NewLine)
    $seed = @"
INSERT INTO trade_order(id,code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state,expires)
 SELECT id-1000,concat('S-',id),2,1,1,'体能',150,0,0,2,'PAID',starts FROM booking_slot WHERE id BETWEEN 1001 AND 2200;
INSERT INTO booking_entry(id,slot,child,order_id,state)
 SELECT id-1000,id,1,id-1000,'BOOKED' FROM booking_slot WHERE id BETWEEN 1001 AND 2200;
INSERT INTO booking_watch(id,slot,child,owner,state,created_at)
 SELECT id-2200,id,1,2,'CANCEL','2039-01-01' FROM booking_slot WHERE id BETWEEN 2201 AND 2401;
ANALYZE TABLE booking_slot,booking_entry,booking_watch;
"@
    Invoke-SportLabSql $lab $seed
    $counts=Invoke-SportLabSql $lab "select count(*),(select count(*) from booking_entry),(select count(*) from booking_watch) from booking_slot where id>=1001"
    if ($counts -notmatch '^100000\s+1200\s+201$') {throw 'Seeding failed'}
    $sql = @"
EXPLAIN ANALYZE SELECT id,starts FROM booking_slot WHERE coach=3 AND starts>='2042-01-01' ORDER BY starts,id LIMIT 99980,20;
EXPLAIN ANALYZE SELECT id,starts FROM booking_slot WHERE coach=3 AND (starts>'__boundary__' OR (starts='__boundary__' AND id>100980)) ORDER BY starts,id LIMIT 20;
EXPLAIN ANALYZE SELECT id,created_at FROM booking_watch WHERE owner=2 AND (created_at<'2039-01-01' OR (created_at='2039-01-01' AND id<22)) ORDER BY created_at DESC,id DESC LIMIT 21;
"@
    $boundary=Invoke-SportLabSql $lab 'select starts from booking_slot where id=100980'
    if($boundary -notmatch '^\d{4}-\d{2}-\d{2} 17:00:00$'){throw 'Cursor row missing'}
    Invoke-SportLabSql $lab ($sql.Replace("__boundary__",$boundary)) | Set-Content "$out/plans.txt" -Encoding utf8
    node "$PSScriptRoot/../frontend/tests/booking-scale.mjs" $out
    if ($LASTEXITCODE) {throw 'Booking scale checks failed'}
    $counters = @"
select 'slot_projection' as category,
    count_star, round(sum_rows_examined/count_star),round(sum_timer_wait/count_star/1000000000,2)
from performance_schema.events_statements_summary_by_digest
where schema_name='sporttutor' and digest_text like 'SELECT%booking_slot%course_product%'
    and digest_text like '%OCCUPIED%' and count_star>=30
order by sum_rows_examined desc
"@
    Invoke-SportLabSql $lab $counters | Set-Content "$out/reads.tsv" -Encoding utf8
    # Hold a competing venue lock before the app checks availability.
    $locker = Start-Job -ScriptBlock {
        param($file, $project)
        $env:SPORT_MQ_PASSWORD="lab-unneeded"
        $opts=@('compose','-p',$project,'-f',$file)
        $query="start transaction;select id from resource_venue where id=1 for update; insert into resource_block(kind,resource_id,campus,starts,ends,reason) values('VENUE',1,1,'2041-06-02 10:00','2041-06-02 11:00','lab');select get_lock('st_calendar_lock',1);do sleep(4);commit;"
        $query | docker @opts exec -T mysql sh -c 'MYSQL_PWD=$(cat /run/secrets/db_root) mysql -uroot -NB sporttutor'
        if($LASTEXITCODE){throw 'Lock fixture failed'}
    } -ArgumentList "$PSScriptRoot/compose.yaml",$lab.Project
    try {
        $session=Invoke-RestMethod 'http://127.0.0.1:18085/api/v1/login' -ContentType 'application/json' -Method Post -Headers @{'X-Sport'='1'} -Body (@{login='admin';role='ADMIN';password='Sprint2026!'}|ConvertTo-Json) -SessionVariable cookie
        for($i=0;$i -lt 20;$i++){
            if((Invoke-SportLabSql $lab "select is_free_lock('st_calendar_lock')") -eq '0'){break}
            Start-Sleep -Milliseconds 100
        }
        if($i -eq 20){throw 'Lock was not acquired'}
        $clock=[Diagnostics.Stopwatch]::StartNew()
        $response=Invoke-WebRequest 'http://127.0.0.1:18085/api/v1/booking/slots' -Method Post -ContentType 'application/json' -WebSession $cookie -Headers @{'X-Sport'='1';'Idempotency-Key'=[guid]::NewGuid().ToString('N')} -Body (@{coach=3;venue=1;product=1;starts='2041-06-02T10:00'}|ConvertTo-Json) -SkipHttpErrorCheck
        $clock.Stop()
        if($response.StatusCode -ne 409 -or $clock.ElapsedMilliseconds -lt 500){throw "Expected a wait and HTTP 409, got $($response.StatusCode)"}
        $remaining=Invoke-SportLabSql $lab "select count(*) from booking_slot where starts='2041-06-02 10:00'"
        if($remaining -ne '0'){throw 'Lesson overlapped maintenance'}
        "PASS 100000 slots, 1200 entries, 201 watches. Venue lock race: $($clock.ElapsedMilliseconds) ms, HTTP 409, 0 overlapping lessons." | Tee-Object -FilePath "$out/check.txt"
    } finally {
        $locker | Wait-Job -Timeout 15 | Receive-Job | Out-Null
        $locker | Remove-Job -Force
    }
} finally {
    Remove-SportLab $lab
}
