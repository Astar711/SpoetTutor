# Two QA workers share this fixture. No valid business order is referenced.
$ErrorActionPreference='Stop'
if($env:COMPOSE_PROJECT_NAME -ne 'sporttutor-qa' -or $env:ST_DB_PORT -ne '13306'){
  throw 'Only run from test-cluster.ps1 against the isolated QA stack'
}
function Invoke-JobFixtureSql([string]$sql) {
  # Match the application pool. MySQL CLI otherwise uses the container's UTC clock for DATETIME.
  $result="SET time_zone = '+08:00'; $sql" | docker compose -p sporttutor-qa -f "$PSScriptRoot/compose.yaml" exec -T mysql sh -c 'MYSQL_PWD=$(cat /run/secrets/db_app) mysql -h127.0.0.1 -ust_app -NB sporttutor'
  if($LASTEXITCODE){throw 'QA fixture SQL failed'}
  return $result
}
$ref='qa-claim-'+[guid]::NewGuid().ToString('N')
$token=[guid]::NewGuid().ToString()
$base='http://127.0.0.1:18080/api/v1'
Invoke-RestMethod "$base/login" -ContentType 'application/json' -Headers @{'X-Sport'='1'} -Method Post -Body (@{login='admin';password='Sprint2026!';role='ADMIN'}|ConvertTo-Json) -SessionVariable auth | Out-Null
try {
  $id=Invoke-JobFixtureSql @"
start transaction;
insert into trade_mock_channel(order_id,reference_id,amount,scenario,state,due)
values(0,'$ref',0,'LOST','CAPTURED',now()-interval 1 minute);
set @id=last_insert_id();
insert into ops_job_claim(job,ref_id,token,expires) values('PAYMENT',@id,'$token',now()+interval 5 minute);
commit;
select @id;
"@
  if($id -notmatch '^\d+$'){throw 'Fixture id missing'}
  Start-Sleep 4
  $condition="job='PAYMENT' and ref_id=$id"
  if((Invoke-JobFixtureSql "select count(*) from ops_incident where $condition") -ne '0'){throw 'Live claim was stolen'}
  Invoke-JobFixtureSql "update ops_job_claim set expires=now()-interval 1 second where $condition and token='$token'"
  for($n=0;$n -lt 12;$n++) {
    Start-Sleep 1
    $incident=Invoke-JobFixtureSql "select id from ops_incident where $condition"
    if($incident){break}
  }
  if($incident -notmatch '^[1-9]\d*$'){throw 'Expired claim not recovered'}
  Start-Sleep 4
  $ok=Invoke-JobFixtureSql "select count(*) from ops_incident where $condition and attempts=1 and retry_at>now() and last_error='Fault' and not exists(select 1 from ops_job_claim where $condition)"
  if($ok -ne '1'){throw 'Backoff, rollback or ownership failed'}
  Invoke-JobFixtureSql "update trade_mock_channel set state='REVERSED' where id=$id and reference_id='$ref'"
  foreach($v in 2,1){
    $headers=@{'X-Sport'='1';'Idempotency-Key'=[guid]::NewGuid().ToString('N')}
    $result=Invoke-WebRequest "$base/operations/incidents/$incident/retry" -WebSession $auth -Method Post -Headers $headers -ContentType 'application/json' -Body (@{revision=$v;reason='QA resume'}|ConvertTo-Json) -SkipHttpErrorCheck
    if(($v -eq 2 -and $result.StatusCode -ne 409) -or ($v -eq 1 -and $result.StatusCode -ne 200)){throw 'Incident retry revision failed'}
  }
  Write-Output 'PASS V30 active claim, lease recovery, isolated failure, backoff and incident revision'
} finally {
  Invoke-JobFixtureSql @"
start transaction;
delete i from ops_incident i join trade_mock_channel m on i.ref_id=m.id where i.job='PAYMENT' and m.reference_id='$ref';
delete c from ops_job_claim c join trade_mock_channel m on c.ref_id=m.id where c.job='PAYMENT' and m.reference_id='$ref';
delete from trade_mock_channel where reference_id='$ref' and order_id=0;
commit;
"@
}
