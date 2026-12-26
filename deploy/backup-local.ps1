# Local development only. Start the development MySQL first. Keep this private folder off Git.
$ErrorActionPreference='Stop'
if($PSVersionTable.PSVersion -lt [version]'7.4'){throw 'PowerShell 7.4+ required for binary redirection'}
. "$PSScriptRoot/local.ps1"
$folder=Join-Path $PSScriptRoot '.secrets/backups'
New-Item -ItemType Directory -Path $folder -Force | Out-Null
$file=Join-Path $folder ("dev-"+(Get-Date -Format 'yyyyMMdd-HHmmss-fff')+".sql.gz")
if(Test-Path -LiteralPath $file){throw 'Use a new filename'}
docker compose -p sporttutor-dev -f "$PSScriptRoot/compose.yaml" exec -T mysql bash -o pipefail -c 'MYSQL_PWD=$(cat /run/secrets/db_root) mysqldump -uroot --single-transaction --quick --hex-blob --skip-add-drop-table --no-tablespaces --set-gtid-purged=OFF sporttutor | gzip -c' > $file
if ($LASTEXITCODE){throw 'Dump failed. Do not use the partial file.'}
$stream=[IO.File]::OpenRead($file)
try{
 $gzip=[IO.Compression.GZipStream]::new($stream,[IO.Compression.CompressionMode]::Decompress)
 try{$gzip.CopyTo([IO.Stream]::Null)}finally{$gzip.Dispose()}
}finally{$stream.Dispose()}
$hash=(Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash
$hash | Set-Content -LiteralPath "$file.sha256" -Encoding ascii
Write-Output "Verified compressed local dump $file"
