# Read-only sampling of waiting lock types, never record transaction data, bound keys, or query text.
param([Parameter(Mandatory)][ValidateSet('baseline','tuned')][string]$ProfileRun)
$ErrorActionPreference='Stop'
$project=Select-String -Path "$PSScriptRoot/../$ProfileRun.log" -Pattern 'sporttutor-lab-[0-9a-f]{32}' |Select-Object -First 1
$id=$project.Matches[0].Value
if($id -notmatch '^sporttutor-lab-[a-f0-9]{32}$'){throw "Unknown test project"}
$mysql=docker ps --filter "label=com.docker.compose.project=$id" --filter "label=com.docker.compose.service=mysql" --no-trunc --format '{{.ID}}'
if($LASTEXITCODE -or $mysql -notmatch '^[a-f0-9]{64}$'){throw 'Test database not found'}
$sample=@'
select unix_timestamp(now(3)),coalesce(l.object_name,'-'),coalesce(l.index_name,'-'),coalesce(l.lock_mode,'-'),coalesce(b.lock_mode,'-'),count(w.requesting_thread_id)
from (select 1) base left join performance_schema.data_lock_waits w on true
left join performance_schema.data_locks l on l.engine_lock_id=w.requesting_engine_lock_id and l.engine=w.engine
left join performance_schema.data_locks b on b.engine_lock_id=w.blocking_engine_lock_id and b.engine=w.engine
group by 2,3,4,5;
select sleep(0.25);
'@
$file="$PSScriptRoot/../验证记录/$ProfileRun/locks.tsv"
($sample+[Environment]::NewLine)*480 | docker exec -i $mysql sh -c 'MYSQL_PWD=$(cat /run/secrets/db_root) mysql -uroot --unbuffered -NB sporttutor' | Where-Object {$_ -ne '0'} |Set-Content -LiteralPath $file -Encoding utf8
if($LASTEXITCODE){throw 'Sampling failed'}
Get-Content -LiteralPath $file |ForEach-Object {($_ -split "\s+")[1..4] -join ' '}|Group-Object |Select-Object Count,Name
