# Smoke-test a pre-migrated QA instance or a dedicated, disposable lab.
param([ValidatePattern('^sporttutor-(qa|lab-[a-f0-9]{32})$')][string]$Project='sporttutor-qa',
      [ValidateSet(18080,18085)][int]$ProbePort=18080, [string]$ApplicationJar="")
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
if((Invoke-RestMethod "http://127.0.0.1:$ProbePort/actuator/health").status -ne 'UP'){throw 'Start QA first'}
$run=[guid]::NewGuid().ToString('N')
$image="sporttutor:qa-$run"
if($ApplicationJar) {
  $root=Join-Path $root "target/image-$run"
  $dir=New-Item -ItemType Directory -Path "$root/backend/sport-tutor-app/target" -Force
  Copy-Item -LiteralPath $ApplicationJar -Destination (Join-Path $dir 'sport-tutor-app-0.1.0-SNAPSHOT.jar')
}
docker build -f "$PSScriptRoot/Dockerfile" -t $image $root
if($LASTEXITCODE){throw 'Image build failed'}
try{
 $options=@('--network',"$($Project)_default",'--read-only','--tmpfs','/tmp:rw,nosuid,size=64m','--cap-drop','ALL','--security-opt','no-new-privileges','--memory','640m','--publish','127.0.0.1:18083:8080',
 '-e','SPRING_PROFILES_ACTIVE=smoke','-e','SPRING_CONFIG_IMPORT=configtree:/conf/','-e','SPRING_FLYWAY_ENABLED=false',
 '-e','SPRING_DATASOURCE_USERNAME=st_app','-e','SPRING_DATASOURCE_URL=jdbc:mysql://mysql:3306/sporttutor?sslMode=REQUIRED&connectionTimeZone=Asia/Shanghai',
 '-e','SPRING_DATA_REDIS_HOST=redis','-e','SPRING_RABBITMQ_HOST=rabbit','-e','SPRING_RABBITMQ_USERNAME=sport')
 foreach($file in @('spring.datasource.password','spring.rabbitmq.password','sport.metrics.token','sport.privacy.key')){
  $path=(Resolve-Path "$PSScriptRoot/.secrets/local/$file").Path
  $options+=@('--mount',"type=bind,source=$path,target=/conf/$file,readonly")
 }
 foreach($mode in @('wrong','normal')){
  $extra=@()
  if($mode -eq 'wrong'){$extra=@('-e',('SPORT_PRIVACY_KEY='+('00'*32)))}
  $id=docker run -d @options @extra $image
  if($LASTEXITCODE -or $id -notmatch '^[0-9a-f]{64}$'){throw 'Container did not start'}
  try{
   for($i=0;$i -lt 70;$i++){
    Start-Sleep 1
    $logs=docker logs $id 2>&1
    if(($logs -match 'Started SportTutorApplication') -or (docker inspect -f '{{.State.Running}}' $id) -eq 'false'){break}
   }
   if($mode -eq 'wrong'){
    if(!($logs -match 'Protected data unavailable') -or ($logs -match 'Started SportTutorApplication')){throw 'Expected rejection of the wrong data key'}
    Write-Output 'PASS application rejected mismatched privacy key'
    continue
   }
   if((docker inspect -f '{{.Config.User}}' $id) -ne '10001:10001'){throw 'Unexpected runtime user'}
   if((Invoke-RestMethod 'http://127.0.0.1:18083/actuator/health').status -ne 'UP'){throw 'Service not healthy'}
   $base='http://127.0.0.1:18083/api/v1'
   $null=Invoke-RestMethod "$base/login" -Method Post -Headers @{'X-Sport'='1'} -Body '{"login":"admin","password":"Sprint2026!","role":"ADMIN"}' -ContentType 'application/json' -SessionVariable session
   $d=Invoke-RestMethod "$base/dashboard" -WebSession $session
   if($d.me.role -ne 'ADMIN' -or $d.simulation -ne $false -or $d.signals.Count -ne 6){throw 'Profile or dashboard check failed'}
   Write-Output 'PASS non-root read-only container, no local payment simulation, health and authenticated dashboard'
  }finally{docker container rm -f $id|Out-Null}
 }
}finally{
 if($image -eq "sporttutor:qa-$run" -and $run -match '^[0-9a-f]{32}$'){docker image rm $image | Out-Null}
}
