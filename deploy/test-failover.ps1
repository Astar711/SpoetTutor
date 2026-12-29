#requires -Version 7.4
# Disposable, simulated sites only. Never attach an existing project or accept a database URL.
. "$PSScriptRoot/lab.ps1"
. "$PSScriptRoot/recovery.ps1"
$env:SPORT_CLOSURE_SECONDS='2'
$a=New-SportLab 5
$b=New-SportLab 6
$source=$a.Compose
$replica=$b.Compose
function Test-SportFixture([string]$stage){
 node "$PSScriptRoot/../frontend/tests/dr.mjs" $stage
 if($LASTEXITCODE){throw "Business assertions failed at $stage"}
}
try{
 Start-SportLab $a
 Start-SportLab $b
 Start-SportApp $a initial
 Test-SportFixture seed
 Stop-SportApp $a
 $id=docker @source ps -q mysql
 if($LASTEXITCODE -or $id -notmatch '^[a-f0-9]{64}$'){throw 'Missing primary'}
 docker network connect --alias st-source "$($b.Project)_default" $id
 if($LASTEXITCODE){throw 'Cannot link test databases'}
 $pass=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(16))
 Invoke-SportLabSql $a "CREATE USER 'st_replica'@'%' IDENTIFIED BY '$pass' REQUIRE SSL; GRANT REPLICATION SLAVE ON *.* TO 'st_replica'@'%';"
 # Application is stopped, no writers between the coordinate and the snapshot.
 $coord=(Invoke-SportLabSql $a 'show binary log status') -split '\s+'
 if($coord[0] -notmatch '^[a-zA-Z0-9_.-]+$' -or $coord[1] -notmatch '^\d+$'){throw 'Invalid binlog coordinates'}
 docker @source exec -T mysql sh -c 'MYSQL_PWD=$(cat /run/secrets/db_root) mysqldump -uroot --single-transaction --quick --hex-blob --set-gtid-purged=OFF --no-tablespaces --skip-add-drop-table sporttutor' | docker @replica exec -T mysql sh -c 'MYSQL_PWD=$(cat /run/secrets/db_root) mysql -uroot sporttutor'
 if($LASTEXITCODE){throw 'Snapshot import failed'}
 $expected=@(Get-ChildItem "$PSScriptRoot/../backend/sport-tutor-app/src/main/resources/db/migration" -File -Filter 'V*.sql' -Name)
 $actual=@(Invoke-SportLabSql $a 'select script from flyway_schema_history where success=1')
 $history='select installed_rank,version,script,checksum,success from flyway_schema_history order by installed_rank'
 $primaryHistory=@(Invoke-SportLabSql $a $history)
 $replicaHistory=@(Invoke-SportLabSql $b $history)
 if(!$expected.Count -or (Compare-Object $expected $actual -CaseSensitive) -or $primaryHistory.Count -ne $expected.Count -or
    (Compare-Object $primaryHistory $replicaHistory -CaseSensitive)){throw 'Snapshot migration mismatch'}
 Write-Output "PASS $($actual.Count) migration scripts matched, identical source and replica histories"
 Invoke-SportLabSql $b @"
SET GLOBAL server_id=26;
CHANGE REPLICATION FILTER REPLICATE_DO_DB=(sporttutor);
CHANGE REPLICATION SOURCE TO SOURCE_HOST='st-source',SOURCE_USER='st_replica',SOURCE_PASSWORD='$pass',SOURCE_SSL=1,SOURCE_PORT=3306,SOURCE_LOG_FILE='$($coord[0])',SOURCE_LOG_POS=$($coord[1]),SOURCE_CONNECT_RETRY=2;
START REPLICA IO_THREAD;
SET GLOBAL super_read_only=ON;
"@
 $pass=$null
 Start-SportApp $a primary
 $token=(Invoke-RestMethod 'http://127.0.0.1:18085/api/v1/login' -Method Post -Headers @{'X-Sport'='1'} -Body '{"login":"parent","password":"Sprint2026!","role":"STUDENT"}' -ContentType 'application/json').token
 if(!$token){throw 'No student session'}
 Test-SportFixture after-snapshot
 # Fence all business writers before the barrier. Simulate a delayed applier.
 $outage=[Diagnostics.Stopwatch]::StartNew()
 Stop-SportApp $a
 Invoke-SportLabSql $a "insert into ops_audit(uid,kind,action) values(1,'ADMIN','drBarrier');set global super_read_only=on"
 $ready="select count(*) from ops_audit where action='drBarrier'"
 if((Invoke-SportLabSql $b $ready) -ne '0'){throw 'Expected an outdated replica'}
 $closed=@(Invoke-SportLabSql $a $recoverySql)
 $behind=@(Invoke-SportLabSql $b $recoverySql)
 if($closed.Count -ne 2 -or $closed[0] -ne '0' -or $behind.Count -ne 1 -or $behind[0] -ne '0' -or (Test-SportRecovery $closed $behind)){throw 'Old backup must fail the closure check'}
 Write-Output 'PASS delayed replica held back before promotion, pre-closure snapshot rejected'
 Invoke-SportLabSql $b 'START REPLICA SQL_THREAD'
 for($i=0;$i -lt 30;$i++){
  if((Invoke-SportLabSql $b $ready) -eq '1'){break}
  Start-Sleep 1
 }
 if($i -eq 30){throw 'Replica did not catch up'}
 if((Invoke-SportLabSql $b "select count(*) from member_account where lifecycle='CLOSED'") -ne '1' -or (Invoke-SportLabSql $b 'select sum(amount)=1300 from trade_cash') -ne '1'){throw 'Business divergence'}
 $caughtUp=@(Invoke-SportLabSql $b $recoverySql)
 if(!(Test-SportRecovery $closed $caughtUp)){throw 'Missing closure or residual personal fields'}
 Write-Output 'PASS MySQL snapshot plus TLS binlog replication, closure and paid amount caught up'
 Set-SportLab $a
 $timer=[Diagnostics.Stopwatch]::StartNew()
 docker @source stop mysql
 if($LASTEXITCODE){throw 'Failed to isolate old primary'}
 Invoke-SportLabSql $b 'STOP REPLICA;RESET REPLICA ALL;SET GLOBAL super_read_only=OFF;SET GLOBAL read_only=OFF;'
 # Keep the coordinates from before any new business writes. The original site has no writers.
 $reversePass=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(16))
 Invoke-SportLabSql $b "CREATE USER 'st_return'@'%' IDENTIFIED BY '$reversePass' REQUIRE SSL; GRANT REPLICATION SLAVE ON *.* TO 'st_return'@'%';"
 $return=(Invoke-SportLabSql $b 'show binary log status') -split '\s+'
 if($return[0] -notmatch '^[a-zA-Z0-9_.-]+$' -or $return[1] -notmatch '^\d+$'){throw 'Invalid reverse coordinates'}
 Start-SportApp $b promote
 $status=(Invoke-WebRequest -SkipHttpErrorCheck 'http://127.0.0.1:18086/api/v1/dashboard' -Headers @{Authorization="Bearer $token"}).StatusCode
 if($status -ne 401){throw 'Old session survived failover'}
 Test-SportFixture promoted
 $timer.Stop()
 $outage.Stop()
 Write-Output "PASS planned write interruption including drain, catch-up and readback $([math]::Round($outage.Elapsed.TotalSeconds,2)) s"
 Write-Output "PASS cutover from database stop to authorized new write $([math]::Round($timer.Elapsed.TotalSeconds,2)) s, old token rejected"
 Stop-SportApp $b

 # Preserve and deliberately invalidate one synthetic field in the disposable database only.
 $old=$env:SPORT_PRIVACY_KEY
 $new=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
 $env:SPORT_PRIVACY_KEY=$new
 $env:SPORT_PRIVACY_PREVIOUS=$old
 $env:SPORT_PRIVACY_VERSION='2'
 Invoke-SportLabSql $b "create table lab_retry as select id,caution from member_child where id=1;update member_child set caution=to_base64(concat(char(1),repeat('Z',40))) where id=1"
 Start-SportApp $b interrupt -ExpectFailure
 if((Invoke-SportLabSql $b 'select count(*) from member_key_check where retiring_version=1 and active_version=2') -ne '1' -or (Invoke-SportLabSql $b 'select count(*) from booking_slot where protected_place=2 and place is not null') -ne '1'){throw 'No interrupted migration marker'}
 Invoke-SportLabSql $b "update member_child c join lab_retry r on c.id=r.id set c.caution=r.caution;drop table lab_retry"
 Write-Output 'PASS interrupted key rotation retained recovery marker, no service with corrupted field'
 Start-SportApp $b retry
 Test-SportFixture rotated
 Stop-SportApp $b
 $env:SPORT_PRIVACY_PREVIOUS=$null
 $env:SPORT_PRIVACY_VERSION='1'
 $env:SPORT_PRIVACY_KEY=$old
 Start-SportApp $b stale -ExpectFailure
 $env:SPORT_PRIVACY_VERSION='2'
 Start-SportApp $b wrong -ExpectFailure
 Write-Output 'PASS stale version and wrong current key both refused'
 $env:SPORT_PRIVACY_KEY=$new
 Start-SportApp $b current
 Test-SportFixture new-only
 $check=Invoke-SportLabSql $b @'
select (select count(*) from member_key_check where active_version=2 and retiring_version is null and retiring_proof is null)=1
 and (select count(*) from member_key_history where version_no=2 and completed_at is not null)=1
 and (select count(*) from member_child where id=1 and protected_data=2 and ord(from_base64(contact))=2 and ord(from_base64(caution))=2)=1
 and (select count(*) from teaching_record where protected_photo=2 and ord(photo)=2 and photo_revision=1)=1
 and (select count(*) from booking_slot where protected_place=2 and ord(from_base64(place))=2)=1;
'@
 if($check -ne '1'){throw 'Key version markers disagree'}
 Write-Output 'PASS version 2 only, new writes verified, all four ciphertext headers and rotation history checked'
 # Planned failback. Only safe here because the two synthetic datasets shared a known barrier.
 Stop-SportApp $b
 Invoke-SportLabSql $b "insert into ops_audit(uid,kind,action) values(1,'ADMIN','returnBarrier');set global super_read_only=on"
 $secondary=docker @replica ps -q mysql
 $ip=docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' $secondary
 if($LASTEXITCODE -or $ip -notmatch '^\d+\.\d+\.\d+\.\d+$'){throw 'Expected a single database address'}
 Set-SportLab $a
 docker @source start mysql
 if($LASTEXITCODE){throw 'Failed to restart fenced site'}
 # Isolate old sessions by bringing up an empty Redis volume in this disposable project.
 docker @source up -d --no-deps --force-recreate --renew-anon-volumes --wait redis
 if($LASTEXITCODE){throw 'Failed to replace temporary session store'}
 for($i=0;$i -lt 40;$i++){
  if((docker inspect --format '{{.State.Health.Status}}' $id) -eq 'healthy'){break}
  Start-Sleep 1
 }
 if($i -eq 40){throw 'Old site not ready'}
 Invoke-SportLabSql $a @"
SET GLOBAL super_read_only=ON;
CHANGE REPLICATION FILTER REPLICATE_DO_DB=(sporttutor);
CHANGE REPLICATION SOURCE TO SOURCE_HOST='$ip',SOURCE_USER='st_return',SOURCE_PASSWORD='$reversePass',SOURCE_SSL=1,SOURCE_PORT=3306,SOURCE_LOG_FILE='$($return[0])',SOURCE_LOG_POS=$($return[1]),SOURCE_CONNECT_RETRY=2;
START REPLICA;
"@
 $reversePass=$null
 for($i=0;$i -lt 30;$i++){
  if((Invoke-SportLabSql $a "select count(*) from ops_audit where action='returnBarrier'") -eq '1'){break}
  Start-Sleep 1
 }
 $recovered=@(Invoke-SportLabSql $a $recoverySql)
 if($i -eq 30 -or !(Test-SportRecovery $closed $recovered) -or (Invoke-SportLabSql $a "select active_version from member_key_check where id=1") -ne '2'){throw 'Old site not caught up, refuse failback'}
 Set-SportLab $b
 docker @replica stop mysql
 if($LASTEXITCODE){throw 'Failed to fence new primary'}
 Invoke-SportLabSql $a 'STOP REPLICA;RESET REPLICA ALL;SET GLOBAL super_read_only=OFF;SET GLOBAL read_only=OFF;'
 Start-SportApp $a returned
 if((Invoke-WebRequest -SkipHttpErrorCheck 'http://127.0.0.1:18085/api/v1/dashboard' -Headers @{Authorization="Bearer $token"}).StatusCode -ne 401){throw 'Stale token revived after failback'}
 Test-SportFixture failback
 Write-Output 'PASS reverse TLS replication, version 2 read and write, no stale session after planned failback'
}finally{
 try{Remove-SportLab $a}finally{Remove-SportLab $b}
}
