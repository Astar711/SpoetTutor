# Single read-only connection in the disposable MySQL. Never select SQL literals, paths or bind values.
param([Parameter(Mandatory)][ValidateSet("baseline","tuned")][string]$ProfileRun)
$ErrorActionPreference='Stop'
$project=(Select-String -Path "$PSScriptRoot/../$ProfileRun.log" -Pattern 'sporttutor-lab-[0-9a-f]{32}'|Select-Object -First 1).Matches[0].Value
if($project -notmatch '^sporttutor-lab-[0-9a-f]{32}$'){throw 'Unknown test project'}
$id=docker ps --filter "label=com.docker.compose.project=$project" --filter "label=com.docker.compose.service=mysql" --no-trunc --format '{{.ID}}'
if($LASTEXITCODE -or $id -notmatch '^[0-9a-f]{64}$'){throw 'Test database not found'}
$sample=@'
select unix_timestamp(now(3)),substring_index(event_name,'/',-1),
count_write,round(sum_timer_write/1e9,4),count_misc,round(sum_timer_misc/1e9,4)
from performance_schema.file_summary_by_event_name where event_name in
('wait/io/file/innodb/innodb_log_file','wait/io/file/sql/binlog','wait/io/file/innodb/innodb_data_file')
union all
select unix_timestamp(now(3)),'commit',count_star,round(sum_timer_wait/1e9,4),0,0
from performance_schema.events_statements_summary_by_digest
where schema_name='sporttutor' and digest_text='COMMIT';
select sleep(1);
'@
# Stop before teardown. Use no default schema so diagnostic sleeps are excluded from application digests.
$path="$PSScriptRoot/../验证记录/$ProfileRun/io.tsv"
($sample+[Environment]::NewLine)*890 | docker exec -i $id sh -c 'MYSQL_PWD=$(cat /run/secrets/db_root) mysql -uroot --unbuffered -NB' | Where-Object {$_ -ne '0'} | Set-Content $path -Encoding utf8
if($LASTEXITCODE){throw 'MySQL I/O sampling failed'}
if(@(Get-Content $path |Where-Object {$_ -match "\scommit\s"}).Count -lt 870){throw 'Insufficient commit snapshots'}
