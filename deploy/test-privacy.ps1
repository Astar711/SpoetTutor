# Aggregate checks only. The API suite creates synthetic records and must have finished first.
$ErrorActionPreference='Stop'
. "$PSScriptRoot/local.ps1"
$sql=@'
select
 (select count(*) from member_child where length(contact)>0),
 (select count(*) from member_child where length(caution)>0),
 (select count(*) from teaching_record where photo is not null),
 (select count(*) from booking_slot where place is not null),
 (select count(*) from member_child where length(contact)>0 and (protected_data<>(select active_version from member_key_check where id=1) or coalesce(ord(from_base64(contact)),0)<>(select active_version from member_key_check where id=1))),
 (select count(*) from member_child where length(caution)>0 and (protected_data<>(select active_version from member_key_check where id=1) or coalesce(ord(from_base64(caution)),0)<>(select active_version from member_key_check where id=1))),
 (select count(*) from teaching_record where photo is not null and (protected_photo<>(select active_version from member_key_check where id=1) or ord(photo)<>(select active_version from member_key_check where id=1))),
 (select count(*) from booking_slot where place is not null and (protected_place<>(select active_version from member_key_check where id=1) or coalesce(ord(from_base64(place)),0)<>(select active_version from member_key_check where id=1)));
'@
$result=$sql | docker compose -p sporttutor-qa -f "$PSScriptRoot/compose.yaml" exec -T mysql sh -c 'MYSQL_PWD=$(cat /run/secrets/db_app) mysql -h127.0.0.1 -ust_app -NB sporttutor'
if($LASTEXITCODE -or !$result){throw 'Cannot verify QA privacy migration'}
$counts=($result.Trim() -split '\s+') -as [int[]]
if($counts.Count -ne 8 -or ($counts[0..3] -le 0).Count -ne 0 -or ($counts[4..7] -ne 0).Count -ne 0){throw 'Missing test fixtures or unexpected unprotected storage'}
Write-Output "PASS protected field and version markers, contact / caution / photo / private venue counts $($counts[0..3] -join ' / ')."
