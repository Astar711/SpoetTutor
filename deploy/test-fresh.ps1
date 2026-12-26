# New, random Compose project. Clean up only the containers and volumes created by this run.
$ErrorActionPreference='Stop'
. "$PSScriptRoot/local.ps1"
$jar=(Resolve-Path "$PSScriptRoot/../backend/sport-tutor-app/target/sport-tutor-app-0.1.0-SNAPSHOT.jar").Path
$project='sporttutor-empty-'+[guid]::NewGuid().ToString('N')
$compose=@('compose','-p',$project,'-f',"$PSScriptRoot/compose.yaml")
$env:ST_REDIS_PORT='26380'
$env:ST_MQ_PORT='25674'
$env:ST_DB_PORT='13307'
$env:SERVER_PORT='18082'
$env:SPRING_DATA_REDIS_PORT=$env:ST_REDIS_PORT
$env:SPRING_RABBITMQ_PORT=$env:ST_MQ_PORT
$env:SPRING_DATASOURCE_URL='jdbc:mysql://127.0.0.1:13307/sporttutor?sslMode=REQUIRED&connectionTimeZone=Asia/Shanghai'
$env:SPRING_FLYWAY_URL=$env:SPRING_DATASOURCE_URL
$svc=$null
try{
  docker @compose up -d --wait
  if($LASTEXITCODE){throw 'Empty environment failed to start'}
  foreach($attempt in 1,2){
    $log="$PSScriptRoot/../logs/empty-$attempt.log"
    $svc=Start-Process "$env:JAVA_HOME/bin/java.exe" -ArgumentList @('-Xmx384m','-jar',('"' + $jar + '"')) -WindowStyle Hidden -RedirectStandardOutput $log -RedirectStandardError "$PSScriptRoot/../logs/empty-$attempt-error.log" -PassThru
    for($i=0;$i -lt 60;$i++){
      Start-Sleep 1
      if($svc.HasExited){throw "Instance exited, check $log"}
      if(Select-String -Path $log -SimpleMatch 'Started SportTutorApplication'){break}
    }
    if($i -ge 60){throw 'Startup timed out'}
    Start-Sleep 3
    if($svc.HasExited -or (Invoke-RestMethod 'http://127.0.0.1:18082/actuator/health').status -ne 'UP'){throw 'Unhealthy application'}
    $base='http://127.0.0.1:18082/api/v1'
    $null=Invoke-RestMethod "$base/login" -Method Post -Headers @{'X-Sport'='1'} -Body '{"login":"admin","password":"Sprint2026!","role":"ADMIN"}' -ContentType 'application/json' -SessionVariable cookie
    $d=Invoke-RestMethod "$base/dashboard" -WebSession $cookie
    if($d.accounts.Count -ne 4 -or $d.products.Count -ne 4 -or $d.slots.Count -ne 9){throw 'Missing or duplicated examples'}
    $expected=Get-ChildItem "$PSScriptRoot/../backend/sport-tutor-app/src/main/resources/db/migration" -Filter "V*.sql" -Name | Sort-Object
    $version='select script from flyway_schema_history where success=1' | docker @compose exec -T mysql sh -c 'MYSQL_PWD=$(cat /run/secrets/db_app) mysql -h127.0.0.1 -ust_app -NB sporttutor'
    if($LASTEXITCODE -or (Compare-Object $expected @($version) -CaseSensitive)){throw 'Unexpected Flyway baseline'}
    Write-Output "PASS startup $attempt - $($expected.Count) migrations, 4 accounts, 4 products, 9 lessons"
    Stop-Process -InputObject $svc
    $svc.WaitForExit()
  }
}finally{
  if($svc -and !$svc.HasExited){Stop-Process -InputObject $svc}
  if($project -match '^sporttutor-empty-[a-f0-9]{32}$'){docker @compose down --volumes}
}
