# Run after packaging, outside timed load runs. All writes are confined to a random disposable lab.
. "$PSScriptRoot/lab.ps1"
$lab=New-SportLab 4
function Wait-SportNotices {
 for($i=0;$i -lt 35;$i++){
   $n=Invoke-SportLabSql $lab "select count(*) from ops_event e join ops_notice n on n.id=e.id where e.body like 'burst-%' and e.sent=1 and e.delivered_at is not null and e.lease is null and n.recipient=e.recipient and n.body=e.body"
   if($n -eq '240'){return}
   Start-Sleep 1
 }
 throw 'Outbox and inbox did not converge'
}
try{
 Start-SportLab $lab
 Start-SportApp $lab 'notice'
 Invoke-SportLabSql $lab @'
insert into ops_event(recipient,body)
with recursive seq as (select 1 n union all select n+1 from seq where n<240)
select mod(n,3),concat('burst-',n) from seq;
'@
 Wait-SportNotices
 $parent=Invoke-RestMethod http://127.0.0.1:18084/api/v1/login -Method Post -ContentType application/json -Headers @{'X-Sport'='1'} -Body '{"login":"parent","password":"Sprint2026!","role":"STUDENT"}'
 $headers=@{Authorization="Bearer $($parent.token)";'X-Sport'='1'}
 $state=Invoke-RestMethod http://127.0.0.1:18084/api/v1/dashboard -Headers $headers
 $expected=Invoke-SportLabSql $lab "select id from ops_notice where recipient in(0,2) order by id desc limit 50"
 if($state.notices.Count -ne 50 -or ($state.notices.id -join ',') -ne ($expected -join ',')){throw 'Personal/public timeline mismatch'}
 if(@($state.notices|Where-Object {$_.recipient -eq '1'}).Count){throw 'Other recipient visible'}
 Write-Output 'PASS 240 queued events drained, newest 50 private + public notices match reference, no foreign items'
 # Lose one test inbox row and simulate ack loss on a different batch.
 Invoke-SportLabSql $lab @'
delete from ops_notice where body='burst-240';
update ops_event set delivered_at=null,retry_at=now()-interval 1 second where body='burst-240';
update ops_event set sent=0,retry_at=now()-interval 1 second where body in ('burst-2','burst-3');
'@
 Wait-SportNotices
 $n=Invoke-SportLabSql $lab "select count(*) from ops_event where body in ('burst-2','burst-3','burst-240') and attempts>=2"
 if($n -ne '3'){throw 'No retry evidence'}
 Write-Output 'PASS missing inbox restored and replay deduplicated, 240 source events matched exactly once'
}finally{Remove-SportLab $lab}
