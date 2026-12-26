#requires -Version 7.4
param([switch]$LabProcess)

# lab.ps1 changes process-wide connection and privacy settings. Keep them out of
# the caller, even if seeding, validation, or cleanup terminates with an error.
if (-not $LabProcess) {
    $pwsh = Join-Path $PSHOME ($IsWindows ? 'pwsh.exe' : 'pwsh')
    & $pwsh -NoLogo -NoProfile -NonInteractive -File $PSCommandPath -LabProcess
    if ($LASTEXITCODE) { throw "Teaching experiment failed with exit code $LASTEXITCODE" }
    return
}

# Fresh standalone stack only. The injected fault and synthetic data never touch QA or development.
. "$PSScriptRoot/lab.ps1"
$lab = New-SportLab 4
$out = Join-Path $PSScriptRoot ("../target/teaching-scale-" + [guid]::NewGuid().ToString("N"))
$null = New-Item -ItemType Directory -Path $out
Write-Output "Teaching experiment $out"
try {
    if ($lab.Port -ne 18084 -or $lab.Project -notmatch '^sporttutor-lab-[a-f0-9]{32}$') {throw 'Unexpected lab'}
    Start-SportLab $lab
    Start-SportApp $lab 'teaching'
    if ((Invoke-SportLabSql $lab 'select count(*) from trade_order') -ne '0') {throw 'Fresh stack required'}
    $digits = "(select 0 d union all select 1 union all select 2 union all select 3 union all select 4 union all select 5 union all select 6 union all select 7 union all select 8 union all select 9)"
    $seed = @"
INSERT INTO teaching_assignment(id,child,teacher,title,details,due)
SELECT n,1,3,if(n=1,'oldest',concat('训练任务',n)),'完成两组',now()+interval 2 day
FROM (SELECT 1+a.d+10*b.d+100*c.d+1000*e.d n FROM $digits a CROSS JOIN $digits b
 CROSS JOIN $digits c CROSS JOIN $digits e) t ORDER BY n;
INSERT INTO teaching_record(id,child,author,kind,title,body,result,unit)
SELECT id,child,teacher,if(id in (1,10000),'TEST','PLAN'),if(id in (1,10000),'耐力',title),
 '训练建议',case id when 1 then 240 when 10000 then 210 end,if(id in (1,10000),'秒',null)
FROM teaching_assignment ORDER BY id;
ANALYZE TABLE teaching_record,teaching_assignment;
"@
    Invoke-SportLabSql $lab $seed
    if ((Invoke-SportLabSql $lab 'select count(*) from teaching_record') -ne '10000') {throw 'Wrong record count'}
    node "$PSScriptRoot/../frontend/tests/teaching-scale.mjs" $out
    if ($LASTEXITCODE) {throw 'History or comparison failed'}

    # Only entry 102 fails. Its trigger verifies that entry 101 has already posted in this transaction.
    Invoke-SportLabSql $lab @"
INSERT INTO member_child(id,parent,name,goal,age) VALUES(2,2,'实验学员','体能',12);
INSERT INTO booking_slot(id,product,coach,campus,starts,ends,capacity,pay_mode,pay_rate)
 VALUES(101,3,3,1,now()-interval 5 minute,now()+interval 55 minute,2,'PERSON',80);
INSERT INTO trade_order(id,code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state,expires)
 VALUES(101,'LAB101',2,1,3,'实验班',560,0,0,2,'PAID',now()),(102,'LAB102',2,2,3,'实验班',560,0,0,2,'PAID',now());
INSERT INTO booking_entry(id,slot,child,order_id,state)
 VALUES(101,101,1,101,'BOOKED'),(102,101,2,102,'BOOKED');
DELIMITER //
CREATE TRIGGER lab_second BEFORE INSERT ON finance_line FOR EACH ROW
BEGIN
  IF NEW.source='ENTRY-102' AND EXISTS(SELECT id FROM finance_line WHERE source='ENTRY-101') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Synthetic second posting failure';
  END IF;
END//
DELIMITER ;
"@
    $base='http://127.0.0.1:18084/api/v1'
    $coach=Invoke-RestMethod "$base/login" -Method Post -ContentType 'application/json' -Headers @{'X-Sport'='1'} -Body (@{login='coach';password='Sprint2026!';role='COACH'} | ConvertTo-Json)
    $headers=@{'X-Sport'='1';Authorization="Bearer $($coach.token)";'Idempotency-Key'=[guid]::NewGuid().ToString('N')}
    $url="$base/teaching/slots/101"
    Invoke-RestMethod "$url/checkin" -Method Post -ContentType 'application/json' -Headers $headers -Body '{}' | Out-Null
    $headers['Idempotency-Key']=[guid]::NewGuid().ToString('N')
    $body=@{feedback='全班完课'} | ConvertTo-Json
    $result=Invoke-WebRequest "$url/finish" -Method Post -ContentType 'application/json' -Headers $headers -Body $body -SkipHttpErrorCheck
    if ($result.StatusCode -ne 503) {throw "Expected rejected second posting, got $($result.StatusCode)"}
    $state=@"
SELECT sum(state='PRESENT'),sum(state='DONE'),count(fulfilled_at),coalesce(sum(value_served),0),
 (SELECT count(*) FROM finance_line WHERE source IN ('ENTRY-101','ENTRY-102') AND campus=1 AND amount=80),
 (SELECT count(*) FROM teaching_batch WHERE action='finishAll' AND slot=101 AND affected=2),
 (SELECT count(*) FROM ops_event WHERE recipient=2 AND body='课程已完成，请查看教练反馈'),
 (SELECT count(*) FROM ops_audit WHERE action='finishAll')
FROM booking_entry WHERE slot=101;
"@
    $failed=Invoke-SportLabSql $lab $state
    if ($failed -notmatch '^2\s+0\s+0\s+0(\.00)?\s+0\s+0\s+0\s+0$') {throw "Partial batch survived rollback $failed"}
    Invoke-SportLabSql $lab 'DROP TRIGGER lab_second'
    $ids=foreach($i in 1..2){
        (Invoke-RestMethod "$url/finish" -Method Post -ContentType 'application/json' -Headers $headers -Body $body).id
    }
    if (!$ids[0] -or $ids[0] -ne $ids[1]) {throw 'Command replay failed'}
    $paid=Invoke-SportLabSql $lab $state
    if ($paid -notmatch '^0\s+2\s+2\s+280\.00\s+2\s+1\s+2\s+1$') {throw "Unexpected replay state $paid"}
    @("present done fulfilled served earnings batches notifications audits",$failed,$paid) | Set-Content "$out/check.txt" -Encoding utf8
    Write-Output "PASS second posting rollback and replay $failed / $paid"

    # A missed card lesson consumes the frozen unit. Neither instructor nor promoter is paid.
    Invoke-SportLabSql $lab @"
INSERT INTO booking_slot(id,product,coach,campus,starts,ends,capacity,pay_mode,pay_rate)
 VALUES(103,1,3,1,now()-interval 2 hour,now()-interval 1 hour,1,'PERCENT',50);
INSERT INTO trade_order(id,code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state,expires,promoter,promo_pct)
 VALUES(103,'LAB103',2,1,2,'次卡',1300,0,0,2,'PAID',now(),3,10),
 (104,'LAB104',2,1,1,'次卡私教',0,0,0,2,'PAID',now(),3,10);
INSERT INTO trade_pass(id,origin,child,sport,duration,free_venue,units,frozen,expires)
 VALUES(103,103,1,'体能',60,1,10,1,now()+interval 10 day);
INSERT INTO trade_pass_log(pass_id,order_id,action,units,operation_id,available_after)
 VALUES(103,103,'ISSUE',10,103,10),(103,104,'FREEZE',1,104,9);
INSERT INTO booking_entry(id,slot,child,order_id,pass_id,state) VALUES(103,103,1,104,103,'BOOKED');
"@
    $headers['Idempotency-Key']=[guid]::NewGuid().ToString('N')
    $body=@{feedback='未到课'} | ConvertTo-Json
    $url="$base/teaching/entries/103/absent"
    foreach($i in 1..2){
        Invoke-RestMethod $url -Method Post -ContentType 'application/json' -Headers $headers -Body $body | Out-Null
    }
    $headers['Idempotency-Key']=[guid]::NewGuid().ToString('N')
    $repeat=Invoke-WebRequest $url -Method Post -ContentType 'application/json' -Headers $headers -Body $body -SkipHttpErrorCheck
    if ($repeat.StatusCode -ne 409) {throw 'Repeated absence must conflict'}
    $absent=Invoke-SportLabSql $lab @"
SELECT b.state,p.frozen,p.used,b.value_served,
 (SELECT count(*) FROM trade_pass_log WHERE pass_id=103 AND action='USE'),
 (SELECT count(*) FROM finance_line WHERE source IN ('ENTRY-103','LESSON-103','PROMO-103','PROMO-104')),
 (SELECT count(*) FROM ops_event WHERE recipient=2 AND body='缺勤已登记')
FROM booking_entry b JOIN trade_pass p ON b.pass_id=p.id WHERE b.id=103;
"@
    if ($absent -notmatch '^ABSENT\s+0\s+1\s+130\.00\s+1\s+0\s+1$') {throw "Invalid absence $absent"}
    @("state frozen used served USE-count earnings notifications",$absent) | Add-Content "$out/check.txt" -Encoding utf8
    Write-Output "PASS missed lesson settlement $absent"
} finally {
    Remove-SportLab $lab
}
