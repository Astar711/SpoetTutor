# Temporary private network. Local mock deliberately rejects the first valid alert.
$ErrorActionPreference='Stop'
$name='st-alert-'+[guid]::NewGuid().ToString('N')
$am='prom/alertmanager@sha256:27c475db5fb156cab31d5c18a4251ac7ed567746a2483ff264516437a39b15ba'
$prom='prom/prometheus@sha256:63805ebb8d2b3920190daf1cb14a60871b16fd38bed42b857a3182bc621f4996'
$dir=Join-Path $PSScriptRoot ".secrets/$name"
$token=(Resolve-Path "$PSScriptRoot/.secrets/local/sport.metrics.token").Path
$null=New-Item -ItemType Directory -Path "$PSScriptRoot/../logs" -Force
$log="$PSScriptRoot/../logs/receiver.log"
if((Invoke-RestMethod 'http://127.0.0.1:18080/actuator/health').status -ne 'UP'){throw 'QA required'}
$null=New-Item -ItemType Directory -Path "$dir/am","$dir/prom" -Force
$network=$null;$alert=$null;$collector=$null;$receiver=$null
function Wait-SportReceipt([string]$marker){
 for($n=0;$n -lt 70;$n++){
  Start-Sleep 1
  if($receiver.HasExited){throw 'Receiver stopped'}
  if(Select-String -Path $log -SimpleMatch $marker){return}
 }
 throw "No webhook event $marker"
}
try{
 [IO.File]::WriteAllText("$dir/am/token",[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)))
 [IO.File]::WriteAllText("$dir/am/url","http://host.docker.internal:18087/alerts")
 $config=(Get-Content "$PSScriptRoot/alertmanager.yml" -Raw).Replace('15s','1s').Replace('5s','1s').Replace('1m','2s')
 [IO.File]::WriteAllText("$dir/am/config.yml",$config)
 $scrape=@'
global:
  scrape_interval: 2s
  evaluation_interval: 2s
alerting:
  alertmanagers:
    - static_configs:
        - targets: ['notify:9093']
rule_files: [alerts.yml]
scrape_configs:
  - job_name: sporttutor
    authorization:
      credentials_file: /run/metrics
    file_sd_configs:
      - files: ['/test/target.yml']
        refresh_interval: 2s
'@
 [IO.File]::WriteAllText("$dir/prom/config.yml",$scrape)
 [IO.File]::WriteAllText("$dir/prom/alerts.yml",(Get-Content "$PSScriptRoot/alerts.yml" -Raw).Replace('for: 1m','for: 4s'))
 $broken="- targets: ['host.docker.internal:18080']`n  labels: {__metrics_path__: '/actuator/unavailable'}"
 [IO.File]::WriteAllText("$dir/prom/target.yml",$broken)
 $receiver=Start-Process node -ArgumentList @(('"'+$PSScriptRoot+'/alert-receiver.mjs"'),('"'+$dir+'/am/token"')) -WindowStyle Hidden -PassThru -RedirectStandardOutput $log -RedirectStandardError "$log.err.log"
 Wait-SportReceipt 'READY'
 $unauth=Invoke-WebRequest http://127.0.0.1:18087/alerts -Method Post -Body '{}' -SkipHttpErrorCheck
 if($unauth.StatusCode -ne 401){throw 'Receiver did not reject unauthorized data'}
 $network=docker network create $name
 if($LASTEXITCODE){throw 'Network failed'}
 $alert=docker run -d --rm --cap-drop ALL --memory 128m --network $name --network-alias notify --mount "type=bind,source=$dir/am,target=/run/alerts,readonly" $am --config.file=/run/alerts/config.yml --cluster.listen-address=
 if($LASTEXITCODE){throw 'Alertmanager failed'}
 $collector=docker run -d --rm --cap-drop ALL --memory 256m --network $name --mount "type=bind,source=$dir/prom,target=/test,readonly" --mount "type=bind,source=$token,target=/run/metrics,readonly" $prom --config.file=/test/config.yml --web.listen-address=127.0.0.1:9090
 if($LASTEXITCODE){throw 'Prometheus failed'}
 Wait-SportReceipt 'TEST_RETRY_503'
 Wait-SportReceipt 'ACCEPT_FIRING'
 Write-Output 'PASS unauthorized request denied, Prometheus firing delivered via Alertmanager after 503 retry'
 [IO.File]::WriteAllText("$dir/prom/target.yml",$broken.Replace('unavailable','prometheus'))
 Wait-SportReceipt 'ACCEPT_RESOLVED'
 $up=docker exec $collector /bin/promtool query instant http://127.0.0.1:9090 'up{job="sporttutor"}'
 if($LASTEXITCODE -or $up -notmatch '=> 1 '){throw 'QA scrape still down'}
 Write-Output 'PASS authenticated QA scrape restored, matching resolved webhook delivered'
}finally{
 foreach($id in @($collector,$alert)){if($id -match '^[0-9a-f]{64}$'){docker stop $id|Out-Null}}
 if($network -match '^[0-9a-f]{64}$'){docker network rm $network|Out-Null}
 if($receiver -and !$receiver.HasExited){Stop-Process -InputObject $receiver}
 $absolute=(Resolve-Path -LiteralPath $dir).Path
 $allowed=(Resolve-Path -LiteralPath "$PSScriptRoot/.secrets").Path
 if((Split-Path $absolute -Parent) -eq $allowed -and (Split-Path $absolute -Leaf) -match '^st-alert-[0-9a-f]{32}$'){Remove-Item -LiteralPath $absolute -Recurse}
}
