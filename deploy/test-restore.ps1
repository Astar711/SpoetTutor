# QA only. Stream one consistent logical dump into a disposable, network-isolated MySQL.
# The QA schema is never overwritten. PowerShell 7.4+ preserves native byte streams.
param([ValidatePattern('^sporttutor-(qa|lab-[a-f0-9]{32})$')][string]$Project='sporttutor-qa')
$ErrorActionPreference='Stop'
if ($PSVersionTable.PSVersion -lt [version]'7.4'){throw 'Use PowerShell 7.4 or newer'}
if($Project -eq "sporttutor-qa"){. "$PSScriptRoot/qa.ps1"}
. "$PSScriptRoot/recovery.ps1"
$compose=@('compose','-p',$Project,'-f',"$PSScriptRoot/compose.yaml")
$image=docker @compose images -q mysql
if(!$image -or $LASTEXITCODE){throw 'QA MySQL image missing'}
$name='st-restore-'+[guid]::NewGuid().ToString('N')
$priorPassword=$env:MYSQL_PWD
$watch=[Diagnostics.Stopwatch]::StartNew()
$container=docker run --rm --network none -d --name $name --tmpfs /var/lib/mysql:rw,size=768m -e MYSQL_RANDOM_ROOT_PASSWORD=yes -e MYSQL_DATABASE=sporttutor $image
if($LASTEXITCODE -or $container -notmatch '^[0-9a-f]{64}$'){throw 'Disposable DB unavailable'}
try{
  # Resolve the random temporary password inside PowerShell. Never write it to a file or console.
  $env:MYSQL_PWD=''
  for($i=0;$i -lt 75;$i++){
    Start-Sleep 1
    $lines=docker logs $container 2>&1
    $match=$lines | Where-Object {$_ -match 'GENERATED ROOT PASSWORD: '} | Select-Object -First 1
    if($match -and ($lines -match 'MySQL init process done').Count){
      $env:MYSQL_PWD=($match -split 'GENERATED ROOT PASSWORD: ')[-1].Trim()
      if($lines -match 'port: 3306 '){break}
    }
  }
  if(!$env:MYSQL_PWD){throw 'Disposable MySQL failed to initialize'}
  $before=@($recoverySql | docker @compose exec -T mysql sh -c 'MYSQL_PWD=$(cat /run/secrets/db_app) mysql --default-character-set=utf8mb4 -h127.0.0.1 -ust_app -NB sporttutor')
  if($LASTEXITCODE -or !$before){throw 'Missing deletion baseline'}
  $verify="select (select max(version+0) from flyway_schema_history where success=1), (select count(*) from trade_order),(select count(*) from trade_pass),(select count(*) from teaching_correction),(select count(*) from trade_channel_task),(select count(*) from trade_channel_review),(select count(*) from ops_event where redacted_at is not null),(select count(*) from member_account),(select count(*) from booking_entry),(select coalesce(sum(amount),0) from trade_cash),(select count(*) from teaching_record where photo is not null)"
  $expected=$verify | docker @compose exec -T mysql sh -c 'MYSQL_PWD=$(cat /run/secrets/db_app) mysql -h127.0.0.1 -ust_app -NB sporttutor'
  if(!$expected -or $LASTEXITCODE){throw 'QA baseline query failed'}
  docker @compose exec -T mysql sh -c 'MYSQL_PWD=$(cat /run/secrets/db_root) mysqldump -uroot --single-transaction --quick --hex-blob --set-gtid-purged=OFF --no-tablespaces --skip-add-drop-table sporttutor' | docker exec -i -e MYSQL_PWD $container mysql -uroot sporttutor
  if($LASTEXITCODE){throw 'Restore failed'}
  $actual=$verify | docker exec -i -e MYSQL_PWD $container mysql -uroot -NB sporttutor
  if($LASTEXITCODE -or $expected -ne $actual){throw 'Recovered data differs. Keep QA quiescent during this test.'}
  $after=@($recoverySql | docker exec -i -e MYSQL_PWD $container mysql --default-character-set=utf8mb4 -uroot -NB sporttutor)
  if($LASTEXITCODE -or !(Test-SportRecovery $before $after)){throw 'Restored deletion history or protected fields inconsistent'}
  Write-Output "PASS deletion ledger for $($before.Count-1) closed accounts, no forbidden data after isolated restore"
  Write-Output "PASS recovered QA schema, orders, passes, accounts, entries, net cash and image counts in $([math]::Round($watch.Elapsed.TotalSeconds,1))s."
} finally {
  $env:MYSQL_PWD=$priorPassword
  docker stop $container | Out-Null
}
