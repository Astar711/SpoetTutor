#requires -Version 7.4
param([switch]$LabProcess)

# lab.ps1 changes process-wide connection and privacy settings. Keep them out of
# the caller, even if seeding, validation, or cleanup terminates with an error.
if (-not $LabProcess) {
    $pwsh = Join-Path $PSHOME ($IsWindows ? 'pwsh.exe' : 'pwsh')
    & $pwsh -NoLogo -NoProfile -NonInteractive -File $PSCommandPath -LabProcess
    if ($LASTEXITCODE) { throw "Pass experiment failed with exit code $LASTEXITCODE" }
    return
}

# Fresh standalone stack only. The injected fault and synthetic data never touch QA or development.
. "$PSScriptRoot/lab.ps1"
$lab = New-SportLab 6
$out = Join-Path $PSScriptRoot ("../target/pass-ledger-" + [guid]::NewGuid().ToString("N"))
$null = New-Item -ItemType Directory -Path $out
Write-Output "Pass experiment $out"
try {
    if ($lab.Port -ne 18086 -or $lab.Project -notmatch '^sporttutor-lab-[a-f0-9]{32}$') {throw 'Unexpected lab'}
    Start-SportLab $lab
    Start-SportApp $lab 'passes'
    if ((Invoke-SportLabSql $lab 'select count(*) from trade_order') -ne '0') {throw 'Fresh stack required'}
    $digits = "(select 0 d union all select 1 union all select 2 union all select 3 union all select 4 union all select 5 union all select 6 union all select 7 union all select 8 union all select 9)"
    $seed = @"
INSERT INTO trade_order(id,code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state,expires)
SELECT n,concat('PASS-',n),2,1,2,'体能次卡',1300,0,0,2,'PAID',now()
FROM (SELECT 1+a.d+10*b.d+100*c.d+1000*e.d n FROM $digits a CROSS JOIN $digits b
 CROSS JOIN $digits c CROSS JOIN $digits e) t ORDER BY n;
INSERT INTO trade_pass(id,origin,child,sport,duration,free_venue,units,expires)
SELECT id,id,1,'体能',60,1,10,if(id=1,now()+interval 180 day,now()-interval 60 day)
FROM trade_order ORDER BY id;
INSERT INTO trade_pass_log(pass_id,order_id,action,units) SELECT id,id,'ISSUE',units FROM trade_pass;
ANALYZE TABLE trade_order,trade_pass,trade_pass_log;
"@
    Invoke-SportLabSql $lab $seed
    if ((Invoke-SportLabSql $lab 'select count(*) from trade_pass') -ne '10000') {throw 'Wrong card count'}
    node "$PSScriptRoot/../frontend/tests/pass-ledger.mjs" $out
    if ($LASTEXITCODE) {throw 'History, preview or booking failed'}

    # Move only the test lesson to the current clock. Fail after redemption, before payroll posts.
    $entry=Invoke-SportLabSql $lab 'select id from booking_entry where pass_id=1 and slot=1'
    if ($entry -notmatch '^[1-9][0-9]*$') {throw 'Missing test booking'}
    Invoke-SportLabSql $lab @"
UPDATE booking_slot SET starts=now()-interval 1 minute,ends=now()+interval 59 minute WHERE id=1;
CREATE TRIGGER lab_reject_earning BEFORE INSERT ON finance_line FOR EACH ROW
 SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Synthetic payroll failure';
"@
    $base='http://127.0.0.1:18086/api/v1'
    $coach=Invoke-RestMethod "$base/login" -Method Post -ContentType 'application/json' -Headers @{'X-Sport'='1'} -Body (@{login='coach';password='Sprint2026!';role='COACH'} | ConvertTo-Json)
    $headers=@{'X-Sport'='1';Authorization="Bearer $($coach.token)";'Idempotency-Key'=[guid]::NewGuid().ToString('N')}
    $body=@{id=$entry;feedback='完成耐力训练'} | ConvertTo-Json
    Invoke-RestMethod "$base/commands/checkin" -Method Post -ContentType 'application/json' -Headers $headers -Body $body | Out-Null
    $headers['Idempotency-Key']=[guid]::NewGuid().ToString('N')
    $result=Invoke-WebRequest "$base/commands/finish" -Method Post -ContentType 'application/json' -Headers $headers -Body $body -SkipHttpErrorCheck
    if ($result.StatusCode -ne 503) {throw "Expected rejected posting, got $($result.StatusCode)"}
    $state=@"
SELECT b.state,p.frozen,p.used,(SELECT count(*) FROM trade_pass_log WHERE pass_id=1 AND action='USE'),
 (SELECT count(*) FROM finance_line WHERE source='LESSON-1'),coalesce(b.value_served,0)
FROM booking_entry b JOIN trade_pass p ON b.pass_id=p.id WHERE b.id=$entry;
"@
    $failed=Invoke-SportLabSql $lab $state
    if ($failed -notmatch '^PRESENT\s+1\s+0\s+0\s+0\s+0(\.00)?$') {throw 'Partial state survived rollback'}
    Invoke-SportLabSql $lab 'DROP TRIGGER lab_reject_earning'
    foreach($i in 1..2){
        Invoke-RestMethod "$base/commands/finish" -Method Post -ContentType 'application/json' -Headers $headers -Body $body | Out-Null
    }
    $paid=Invoke-SportLabSql $lab $state
    if ($paid -notmatch '^DONE\s+0\s+1\s+1\s+1\s+130\.00$') {throw "Unexpected replay state $paid"}
    @("state frozen used USE-count earnings-count value-served",$failed,$paid) | Set-Content "$out/check.txt" -Encoding utf8
    Write-Output "PASS rollback and replay $failed / $paid"
} finally {
    Remove-SportLab $lab
}
