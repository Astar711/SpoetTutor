#requires -Version 7.4
param([switch]$LabProcess)

# lab.ps1 changes process-wide connection and privacy settings. Keep them out of
# the caller, even if seeding, validation, or cleanup terminates with an error.
if (-not $LabProcess) {
    $pwsh = Join-Path $PSHOME ($IsWindows ? 'pwsh.exe' : 'pwsh')
    & $pwsh -NoLogo -NoProfile -NonInteractive -File $PSCommandPath -LabProcess
    if ($LASTEXITCODE) { throw "Finance experiment failed with exit code $LASTEXITCODE" }
    return
}

# Fresh standalone stack only. The injected fault and synthetic data never touch QA or development.
. "$PSScriptRoot/lab.ps1"
$lab = New-SportLab 5
$out = Join-Path $PSScriptRoot ("../target/finance-scale-" + [guid]::NewGuid().ToString("N"))
$null = New-Item -ItemType Directory -Path $out
Write-Output "Finance experiment $out"
try {
    if ($lab.Port -ne 18085 -or $lab.Project -notmatch '^sporttutor-lab-[a-f0-9]{32}$') {throw 'Unexpected lab'}
    Start-SportLab $lab
    Start-SportApp $lab 'finance'
    if ((Invoke-SportLabSql $lab 'select count(*) from trade_order') -ne '0') {throw 'Fresh stack required'}
    $digits = "(select 0 d union all select 1 union all select 2 union all select 3 union all select 4 union all select 5 union all select 6 union all select 7 union all select 8 union all select 9)"
    $seed = @"
INSERT INTO trade_order(id,code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state,expires)
SELECT n,concat('FIN-',n),2,1,1,'教学实验',10,0,0,2,'PAID',now()
FROM (SELECT 1+a.d+10*b.d+100*c.d+1000*e.d n FROM $digits a CROSS JOIN $digits b
 CROSS JOIN $digits c CROSS JOIN $digits e) t ORDER BY n;
INSERT INTO trade_cash(id,order_id,reference_id,amount,channel)
 SELECT id,id,concat('PAY-',id),total,'MOCK' FROM trade_order;
INSERT INTO trade_mock_channel(id,order_id,reference_id,amount,scenario,state,due)
 SELECT id,id,concat('PAY-',id),total,'SUCCESS',if(id<=207,'EXCEPTION','POSTED'),now() FROM trade_order;
INSERT INTO finance_line(id,coach,source,amount,memo,period)
 SELECT id,3,concat('ADJ-LAB-',id),1.01,'模拟补差','2025-09' FROM trade_order;
INSERT INTO finance_line(id,source,amount,memo,period,expense_day)
 SELECT id+10000,concat('COST-LAB-',id),2.00,'模拟费用','2025-09','2025-09-01' FROM trade_order;
ANALYZE TABLE trade_cash,trade_order,trade_mock_channel,finance_line;
"@
    Invoke-SportLabSql $lab $seed
    node "$PSScriptRoot/../frontend/tests/finance-scale.mjs" $out
    if ($LASTEXITCODE) {throw 'History or summary failed'}

    # Include one promotion on the past statement. Test two refunds only after this statement is paid.
    Invoke-SportLabSql $lab @"
INSERT INTO trade_order(id,code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state,expires,promoter,promo_pct,allow_partial)
 VALUES(10001,'PROMO-LAB',2,1,2,'次卡',1300,0,0,2,'PAID',now(),3,10,1);
INSERT INTO trade_cash(order_id,reference_id,amount,channel) VALUES(10001,'PAY-10001',1300,'MOCK');
INSERT INTO trade_pass(id,origin,child,sport,duration,free_venue,units,used,expires)
 VALUES(10001,10001,1,'体能',60,1,10,1,now()+interval 30 day);
INSERT INTO finance_line(id,coach,source,amount,memo,period,pay_mode,basis,rate)
 VALUES(20001,3,'PROMO-10001',130,'招生实验','2025-09','PERCENT',1300,10);
"@
    # Refuse a PAID transition after the update. Failure must also undo the idempotency row.
    $base='http://127.0.0.1:18085/api/v1'
    $credentials=@{login='finance';password='Sprint2026!';role='FINANCE'} | ConvertTo-Json
    Invoke-RestMethod "$base/login" -Method Post -ContentType 'application/json' -Headers @{'X-Sport'='1'} -Body $credentials -SessionVariable finance | Out-Null
    $headers=@{'X-Sport'='1';'Idempotency-Key'=[guid]::NewGuid().ToString('N')}
    $body=@{coach='3';period='2025-09'} | ConvertTo-Json
    $bill=(Invoke-RestMethod "$base/finance/bills" -Method Post -ContentType 'application/json' -Headers $headers -Body $body -WebSession $finance).id
    if($bill -notmatch '^[1-9][0-9]*$') {throw 'No bill ID'}
    $url="$base/finance/bills/$bill"
    $statement=(Invoke-RestMethod $url -WebSession $finance).bill
    if($statement.total-$statement.base -ne 10230 -or $statement.line_through -ne '20001'){throw 'Wrong statement totals'}
    $coach=Invoke-RestMethod "$base/login" -Method Post -ContentType 'application/json' -Headers @{'X-Sport'='1'} -Body (@{login='coach';password='Sprint2026!';role='COACH'} | ConvertTo-Json)
    $review=@{'X-Sport'='1';Authorization="Bearer $($coach.token)";'Idempotency-Key'=[guid]::NewGuid().ToString('N')}
    Invoke-RestMethod "$url/review" -Method Post -ContentType 'application/json' -Headers $review -Body '{"revision":1}' | Out-Null

    Invoke-SportLabSql $lab @"
CREATE TRIGGER lab_refuse_history BEFORE INSERT ON finance_bill_event FOR EACH ROW
 SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Synthetic history failure';
"@
    $nonce=[guid]::NewGuid().ToString('N')
    $headers['Idempotency-Key']=$nonce
    $body=@{revision=2;note='LAB-PROOF'} | ConvertTo-Json
    $result=Invoke-WebRequest "$url/payment" -Method Post -ContentType 'application/json' -Headers $headers -Body $body -WebSession $finance -SkipHttpErrorCheck
    if ($result.StatusCode -ne 503) {throw "Expected history write failure, got $($result.StatusCode)"}
    $state=@"
SELECT state,revision,if(note='LAB-PROOF',1,0),
 (SELECT count(*) FROM finance_bill_event WHERE bill=$bill AND action='PAID'),
 (SELECT count(*) FROM ops_audit WHERE ref_id=$bill AND action='payBill'),
 (SELECT count(*) FROM ops_command WHERE nonce='$nonce' AND response IS NOT NULL)
FROM finance_bill WHERE id=$bill;
"@
    $failed=Invoke-SportLabSql $lab $state
    if ($failed -notmatch '^CONFIRMED\s+2\s+0\s+0\s+0\s+0$') {throw "Partial payment $failed"}
    Invoke-SportLabSql $lab 'DROP TRIGGER lab_refuse_history'
    foreach($i in 1..2){
        $id=(Invoke-RestMethod "$url/payment" -Method Post -ContentType 'application/json' -Headers $headers -Body $body -WebSession $finance).id
        if($id -ne $bill){throw 'Unexpected replay response'}
    }
    $paid=Invoke-SportLabSql $lab $state
    if ($paid -notmatch '^PAID\s+3\s+1\s+1\s+1\s+1$') {throw "Unexpected replay $paid"}
    @("state revision proof paid-events audits command-results",$failed,$paid) | Set-Content "$out/check.txt" -Encoding utf8
    Write-Output "PASS payment rollback and replay $failed / $paid"

    $parent=Invoke-RestMethod "$base/login" -Method Post -ContentType 'application/json' -Headers @{'X-Sport'='1'} -Body (@{login='parent';password='Sprint2026!';role='STUDENT'} | ConvertTo-Json)
    foreach($units in 2,3){
        $apply=@{'X-Sport'='1';Authorization="Bearer $($parent.token)";'Idempotency-Key'=[guid]::NewGuid().ToString('N')}
        $argsJson=@{id='10001';reason='LAB';units=$units} | ConvertTo-Json
        $request=(Invoke-RestMethod "$base/commands/refund" -Method Post -ContentType 'application/json' -Headers $apply -Body $argsJson).id
        $headers['Idempotency-Key']=[guid]::NewGuid().ToString('N')
        $argsJson=@{id=$request;approve=1} | ConvertTo-Json
        Invoke-RestMethod "$base/commands/decide" -Method Post -ContentType 'application/json' -Headers $headers -Body $argsJson -WebSession $finance | Out-Null
    }
    $credit=Invoke-SportLabSql $lab @"
SELECT sum(amount),sum(source LIKE 'REV-10001-%' AND period=date_format(now(),'%Y-%m')),
 (SELECT refunded FROM trade_order WHERE id=10001),
 (SELECT total-base FROM finance_bill WHERE id=$bill AND state='PAID'),
 (SELECT count(*) FROM finance_bill_event WHERE bill=$bill)
FROM finance_line WHERE source='PROMO-10001' OR source LIKE 'REV-10001-%';
"@
    if($credit -notmatch '^65\.00\s+2\s+650\.00\s+10230\.00\s+3$'){throw "Unexpected commission $credit"}
    @("net-promotion current-reversals refunded paid-extra event-count",$credit) | Add-Content "$out/check.txt" -Encoding utf8
    Write-Output "PASS two refunds preserve paid statement $credit"
} finally {
    Remove-SportLab $lab
}
