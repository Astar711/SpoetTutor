# Capture the same cumulative file I/O counters near minute 12 on each disposable lab.
param([Parameter(Mandatory)][ValidateSet('baseline','tuned')][string]$ProfileRun)
$ErrorActionPreference='Stop'
$dir="$PSScriptRoot/../验证记录/$ProfileRun"
$since=(Get-Content "$dir/probes.jsonl" -First 1|ConvertFrom-Json).ms
while([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()-$since -lt 718000){Start-Sleep 1}
$project=(Select-String -Path "$PSScriptRoot/../$ProfileRun.log" -Pattern 'sporttutor-lab-[0-9a-f]{32}'|Select-Object -First 1).Matches[0].Value
if($project -notmatch '^sporttutor-lab-[0-9a-f]{32}$'){throw 'Not a lab project'}
$id=docker ps --filter "label=com.docker.compose.project=$project" --filter "label=com.docker.compose.service=mysql" --no-trunc --format '{{.ID}}'
if($id -notmatch '^[0-9a-f]{64}$'){throw 'Bad target'}
@'
select event_name,count_star,round(sum_timer_wait/1e9),round(max_timer_wait/1e9,1),count_misc,round(sum_timer_misc/1e9),round(max_timer_misc/1e9,1) from performance_schema.file_summary_by_event_name where count_star>0 order by sum_timer_wait desc limit 12;
select event_name,count_star,round(sum_timer_wait/1e9),round(max_timer_wait/1e9,1) from performance_schema.events_waits_summary_global_by_event_name where count_star>0 order by sum_timer_wait desc limit 10;
select @@sync_binlog,@@innodb_flush_log_at_trx_commit,@@innodb_buffer_pool_size,@@innodb_redo_log_capacity;
'@|docker exec -i $id sh -c 'MYSQL_PWD=$(cat /run/secrets/db_root) mysql -uroot -NB sporttutor'|Tee-Object -FilePath "$dir/storage.tsv"
if($LASTEXITCODE){throw 'Cannot read file statistics'}
