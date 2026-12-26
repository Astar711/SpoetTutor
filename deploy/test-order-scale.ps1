#requires -Version 7.4
# Synthetic data lives only in a fresh, disposable SportTutor lab.
. "$PSScriptRoot/lab.ps1"
$lab = New-SportLab 4
$out = Join-Path $PSScriptRoot ("../target/order-scale-" + [guid]::NewGuid().ToString("N"))
$null = New-Item -ItemType Directory -Path $out
Write-Output "Experiment $out"
try {
    Start-SportLab $lab
    Start-SportApp $lab "orders"
    if ($lab.Project -notmatch '^sporttutor-lab-[a-f0-9]{32}$' -or $lab.Port -ne 18084) {throw 'Disposable stack required'}
    if ((Invoke-SportLabSql $lab "SELECT COUNT(*) FROM trade_order") -ne '0') {throw 'Fresh database required'}
    $digits="(select 0 d union all select 1 union all select 2 union all select 3 union all select 4 union all select 5 union all select 6 union all select 7 union all select 8 union all select 9)"
    # Bounded batches, one family with a long history. Most orders closed unpaid.
    $sql=foreach($i in 0..99) {
@"
INSERT INTO trade_order(id,code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state,expires,created_at)
SELECT n,concat('LAB-',n),2,1,2,'压测十次卡',1300,0,0,2,if(n<=301,'PAID','CLOSED'),
 timestampadd(second,n+900,'2025-01-01'),timestampadd(second,n,'2025-01-01')
FROM (select 1+10000*$i+a.d+10*b.d+100*c.d+1000*e.d n
 from $digits a cross join $digits b cross join $digits c cross join $digits e) t ORDER BY n;
"@
    }
    Invoke-SportLabSql $lab ($sql -join [Environment]::NewLine)
    $setup=@'
INSERT INTO trade_cash(order_id,reference_id,amount,channel)
 SELECT id,concat('PAY-',id),total,'MOCK' FROM trade_order WHERE state='PAID';
INSERT INTO trade_mock_channel(order_id,reference_id,amount,scenario,state,due)
 SELECT id,concat('PAY-',id),total,'INSTANT','POSTED',now() FROM trade_order WHERE state='PAID';
INSERT INTO trade_pass(origin,child,sport,duration,free_venue,units,expires)
 SELECT id,child,'体能',60,1,10,timestampadd(day,180,now()) FROM trade_order WHERE state='PAID' ORDER BY id;
ANALYZE TABLE trade_order,trade_pass,trade_cash;
'@
    Invoke-SportLabSql $lab $setup
    $shape=Invoke-SportLabSql $lab "select count(*),sum(state='PAID'),(select count(*) from trade_pass) from trade_order;"
    if($shape -notmatch '^1000000\s+301\s+301$'){throw 'Unexpected lab shape'}
    $plan=@'
EXPLAIN ANALYZE SELECT id,code,total,state FROM trade_order WHERE buyer=2 ORDER BY id DESC LIMIT 999980,20;
EXPLAIN ANALYZE SELECT id,code,total,state FROM trade_order WHERE buyer=2 AND id<21 ORDER BY id DESC LIMIT 20;
EXPLAIN ANALYZE SELECT id,code,total,state FROM trade_order WHERE buyer=2 AND code='LAB-1';
EXPLAIN ANALYZE SELECT id,code,total,state FROM trade_order WHERE buyer=2 AND state='PAID' ORDER BY id DESC LIMIT 21;
'@
    Invoke-SportLabSql $lab $plan | Set-Content "$out/plans.txt" -Encoding utf8
    node "$PSScriptRoot/../frontend/tests/order-scale.mjs" $out
    if ($LASTEXITCODE) {throw 'Order scale test failed'}
    $check=Invoke-SportLabSql $lab "select o.refunded,p.returned,p.reserved,(select sum(amount) from trade_cash where order_id=1) from trade_order o join trade_pass p on p.origin=o.id where o.id=1"
    if ($check -notmatch '^650.00\s+5\s+0\s+650.00$'){throw 'Historical refund mismatch'}
    "1,000,000 orders, 301 paid. LAB-1 refunded/returned/reserved/net: $check" | Set-Content "$out/check.txt"
    Write-Output "PASS $check"
} finally {
    Remove-SportLab $lab
}
