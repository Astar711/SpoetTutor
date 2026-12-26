# Run only while the QA jar is listening on 18080. No production addresses or data.
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/qa.ps1"
$base='http://127.0.0.1:18080/api/v1'
$compose=@('compose','-p','sporttutor-qa','-f',"$PSScriptRoot/compose.yaml")
$subject='outbox-qa-'+[guid]::NewGuid().ToString('N')
function Invoke-QaAdminLogin {
  Invoke-RestMethod "$base/login" -ContentType 'application/json' -Headers @{'X-Sport'='1'} -Method Post -Body (@{login='admin';password='Sprint2026!';role='ADMIN'}|ConvertTo-Json) -SessionVariable cookie | Out-Null
  return $cookie
}
$session=Invoke-QaAdminLogin
function Invoke-QaAction([string]$op,[hashtable]$payload) {
  Invoke-RestMethod "$base/commands/$op" -WebSession $session -ContentType 'application/json' -Method Post -Headers @{'X-Sport'='1';'Idempotency-Key'=[guid]::NewGuid().ToString('N')} -Body ($payload|ConvertTo-Json)
}
function Get-QaValue([string]$sql) {
  # Match the application pool. MySQL CLI otherwise uses the container's UTC clock for DATETIME.
  $result="SET time_zone = '+08:00'; $sql" | docker @compose exec -T mysql sh -c 'MYSQL_PWD=$(cat /run/secrets/db_app) mysql -h127.0.0.1 -ust_app -NB sporttutor'
  if($LASTEXITCODE){throw 'QA database unavailable'}
  return $result
}
try {
  docker @compose stop rabbit
  if($LASTEXITCODE){throw 'QA broker did not stop'}
  Invoke-QaAction announce @{body=$subject} | Out-Null
  $id=Get-QaValue "select id from ops_event where body='$subject'"
  if($id -notmatch '^\d+$'){throw 'event missing'}
  for($i=0;$i -lt 30;$i++){
    Start-Sleep 1
    $pending=Get-QaValue "select count(*) from ops_event where id=$id and sent=0 and attempts>0 and last_error is not null"
    if($pending -eq '1'){break}
  }
  if($pending -ne '1'){throw 'missing retry state'}
  Write-Output 'PASS broker down: command committed with durable failure and retry'
} finally {
  docker @compose start rabbit
  if($LASTEXITCODE){throw 'QA broker failed to restart'}
}
for($i=0;$i -lt 60;$i++){
  Start-Sleep 1
  if((Get-QaValue "select count(*) from ops_notice where id=$id") -eq '1'){break}
}
if((Get-QaValue "select count(*) from ops_notice where id=$id") -ne '1'){throw 'not delivered'}
Write-Output 'PASS broker restored: notice arrived'
# Simulate process death after the inbox commit and before the publisher recorded confirmation.
Get-QaValue "update ops_event set sent=0,lease=null,attempts=1,retry_at=now()+interval 1 hour where id=$id and body='$subject'" | Out-Null
$revision=[int](Get-QaValue "select revision from ops_event where id=$id")
$retry="$base/operations/outbox/$id/retry"
$headers=@{'X-Sport'='1';'Idempotency-Key'=[guid]::NewGuid().ToString('N')}
$rejected=Invoke-WebRequest $retry -WebSession $session -Method Post -Headers $headers -ContentType 'application/json' -Body (@{reason='QA stale replay';revision=($revision+1)}|ConvertTo-Json) -SkipHttpErrorCheck
if($rejected.StatusCode -ne 409){throw 'Stale replay revision accepted'}
$headers['Idempotency-Key']=[guid]::NewGuid().ToString('N')
$payload=@{reason='QA replay';revision=$revision}|ConvertTo-Json
foreach($attempt in 1..2) {
  $response=Invoke-RestMethod $retry -WebSession $session -Method Post -Headers $headers -ContentType 'application/json' -Body $payload
  if($response.id -ne $id){throw 'Replay idempotency failed'}
}
Write-Output 'PASS stale event revision rejected and replay idempotent'
for($i=0;$i -lt 20;$i++){
  Start-Sleep 1
  if((Get-QaValue "select count(*) from ops_event where id=$id and sent>0") -eq '1'){break}
}
Start-Sleep 2
if((Get-QaValue "select count(*) from ops_notice n join ops_event e on n.id=e.id where e.id=$id and e.sent>0") -ne '1'){throw 'replay failed'}
Write-Output 'PASS manual replay: one inbox row'
try {
  docker @compose stop redis
  if($LASTEXITCODE){throw 'QA Redis did not stop'}
  $result=Invoke-WebRequest "$base/dashboard" -WebSession $session -SkipHttpErrorCheck
  if($result.StatusCode -ne 503){throw "expected 503, got $($result.StatusCode)"}
  Write-Output 'PASS Redis unavailable: protected request rejected with 503'
} finally {
  docker @compose start redis
  if($LASTEXITCODE){throw 'QA Redis failed to restart'}
}
Start-Sleep 5
$session=Invoke-QaAdminLogin
$null=Invoke-RestMethod "$base/dashboard" -WebSession $session
Write-Output 'PASS Redis recovered: login and read authorized'
