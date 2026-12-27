# Dot-source only from the disposable tests. Child environments are confined to this PowerShell process.
$ErrorActionPreference='Stop'
. "$PSScriptRoot/local.ps1"
$jar=Join-Path $PSScriptRoot '../backend/sport-tutor-app/target/sport-tutor-app-0.1.0-SNAPSHOT.jar'
$env:SPORT_PRIVACY_KEY=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$env:SPORT_PRIVACY_VERSION='1'
$env:SPORT_PRIVACY_PREVIOUS=$null
function New-SportLab([ValidateSet(4,5,6)][int]$n){
 $project='sporttutor-lab-'+[guid]::NewGuid().ToString('N')
 $opts=@('compose','-p',$project,'-f',"$PSScriptRoot/compose.yaml")
 return [pscustomobject]@{Project=$project;Compose=$opts;Num=$n;Port=18080+$n;Db=13305+$n;Redis=26378+$n;Mq=25672+$n;Service=$null}
}
function Set-SportLab($lab){
 $env:ST_REDIS_PORT=[string]$lab.Redis
 $env:ST_MQ_PORT=[string]$lab.Mq
 $env:ST_DB_PORT=[string]$lab.Db
 $env:SERVER_PORT=[string]$lab.Port
 $env:SPRING_DATA_REDIS_PORT=$env:ST_REDIS_PORT
 $env:SPRING_RABBITMQ_PORT=$env:ST_MQ_PORT
 $env:SPRING_DATASOURCE_URL="jdbc:mysql://127.0.0.1:$($lab.Db)/sporttutor?sslMode=REQUIRED&connectionTimeZone=Asia/Shanghai"
 $env:SPRING_FLYWAY_URL=$env:SPRING_DATASOURCE_URL
}
function Start-SportLab($lab){
 Set-SportLab $lab
 $opts=$lab.Compose
 docker @opts up -d --wait
 if($LASTEXITCODE){throw "Isolated stack failed to start"}
}
function Start-SportApp($lab,[string]$tag,[switch]$ExpectFailure,[ValidateRange(192,1024)][int]$HeapMiB=448){
 Set-SportLab $lab
 $log="$PSScriptRoot/../logs/lab-$($lab.Num)-$tag.log"
 $java=Join-Path $env:JAVA_HOME 'bin/java'
 $options=@{}
 if($env:OS -eq 'Windows_NT'){$options.WindowStyle='Hidden';$java+='.exe'}
 $lab.Service=Start-Process $java @options -WorkingDirectory (Split-Path $PSScriptRoot -Parent) -ArgumentList @("-Xmx${HeapMiB}m",'-jar',('"'+$jar+'"')) -RedirectStandardOutput $log -RedirectStandardError "$log.err.log" -PassThru
 for($i=0;$i -lt 75;$i++){
  Start-Sleep 1
  if($lab.Service.HasExited){
   if($ExpectFailure -and (Select-String -Path $log -Pattern 'stale privacy key|Protected data unavailable|Key check failed')){return}
   throw "Application startup failed, see $log"
  }
  if(Select-String -Path $log -SimpleMatch 'Started SportTutorApplication'){
   if($ExpectFailure){throw 'Stale instance was not fenced'}
   if((Invoke-RestMethod -SkipHttpErrorCheck -TimeoutSec 5 "http://127.0.0.1:$($lab.Port)/actuator/health").status -eq 'UP'){return}
  }
 }
 throw "Startup timeout, see $log"
}
function Stop-SportApp($lab){
 if($lab.Service -and !$lab.Service.HasExited){Stop-Process -InputObject $lab.Service;$lab.Service.WaitForExit()}
}
function Remove-SportLab($lab){
 if($lab.Project -notmatch '^sporttutor-lab-[a-f0-9]{32}$' -or $lab.Compose[2] -ne $lab.Project){throw 'Unexpected project'}
 Stop-SportApp $lab
 Set-SportLab $lab
 $opts=$lab.Compose
 docker @opts down --volumes
 if($LASTEXITCODE){throw 'Temporary project cleanup failed'}
}
function Invoke-SportLabSql($lab,[string]$sql){
 Set-SportLab $lab
 $opts=$lab.Compose
 $data=$sql|docker @opts exec -T mysql sh -c 'MYSQL_PWD=$(cat /run/secrets/db_root) mysql --default-character-set=utf8mb4 -uroot -NB sporttutor'
 if($LASTEXITCODE){throw 'Lab SQL failed'}
 return $data
}
