# Docker Desktop validation. No published ports and no persistent Prometheus volumes.
$ErrorActionPreference='Stop'
$image='prom/prometheus@sha256:63805ebb8d2b3920190daf1cb14a60871b16fd38bed42b857a3182bc621f4996'
$instance='st-observe-'+[guid]::NewGuid().ToString('N')
$path=Join-Path $PSScriptRoot ".secrets/$instance.yml"
$token=Join-Path $PSScriptRoot '.secrets/local/sport.metrics.token'
if (!(Test-Path -LiteralPath $token)){throw 'Start QA first'}
$config=(Get-Content "$PSScriptRoot/prometheus.yml" -Raw).Replace('127.0.0.1:8080','host.docker.internal:18080').Replace('15s','3s').Replace('.secrets/local/sport.metrics.token','/test/token')
[IO.File]::WriteAllText($path,$config)
$mounts=@('--mount',"type=bind,source=$path,target=/test/prometheus.yml,readonly",'--mount',"type=bind,source=$token,target=/test/token,readonly",'--mount',"type=bind,source=$PSScriptRoot/alerts.yml,target=/test/alerts.yml,readonly")
try{
 docker run --rm --network none --cap-drop ALL @mounts --entrypoint /bin/promtool $image check config /test/prometheus.yml
 if($LASTEXITCODE){throw 'Invalid Prometheus configuration'}
 $id=docker run --rm -d --name $instance --cap-drop ALL --memory 256m @mounts $image --config.file=/test/prometheus.yml --web.listen-address=127.0.0.1:9090
 if($LASTEXITCODE -or $id -notmatch '^[0-9a-f]{64}$'){throw 'Temporary Prometheus failed to start'}
 try{
  for($i=0;$i -lt 12;$i++){
   Start-Sleep 2
   $result=docker exec $id /bin/promtool query instant http://127.0.0.1:9090 'count(sport_signal_value)' 2>$null
   if($LASTEXITCODE -eq 0 -and $result -match '=> 6 '){Write-Output "PASS Prometheus authenticated scrape of six business metrics and validation of six rules";return}
  }
  throw 'Missing scrape. Verify Docker Desktop host.docker.internal access to QA port 18080.'
 }finally{docker stop $id|Out-Null}
} finally {
 if((Split-Path -Parent $path) -eq (Join-Path $PSScriptRoot '.secrets') -and $instance -match '^st-observe-[a-f0-9]{32}$'){Remove-Item -LiteralPath $path}
}
