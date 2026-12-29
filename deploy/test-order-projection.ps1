#requires -Version 7.4
# Trusted V39-compatible builds only. Run exclusively on a new disposable lab.
param([Parameter(Mandatory)][string]$BaselineJar, [string]$ApplicationJar, [switch]$Worker)
$ErrorActionPreference = 'Stop'
if (!$Worker) {
    $extra = @()
    if ($ApplicationJar) { $extra = @('-ApplicationJar', $ApplicationJar) }
    & (Join-Path $PSHOME ($IsWindows ? 'pwsh.exe' : 'pwsh')) -NoProfile -File $PSCommandPath -Worker -BaselineJar $BaselineJar @extra
    if ($LASTEXITCODE) { throw 'Order projection comparison failed' }
    return
}
. "$PSScriptRoot/lab.ps1"
$candidate = (Resolve-Path -LiteralPath ($ApplicationJar ? $ApplicationJar : $jar)).Path
$baseline = (Resolve-Path -LiteralPath $BaselineJar).Path
if ($baseline -eq $candidate) { throw 'Two distinct builds required' }
# A1/B1/B2/A2 share a schema. Reject a newer migration before starting any service.
function Assert-ProjectionSchema([string]$Path) {
    $directory = "$PSScriptRoot/../backend/sport-tutor-app/src/main/resources/db/migration"
    $expected = @(Get-ChildItem $directory -File -Name | Where-Object {
        $_ -cmatch '^V(\d+)__.+\.sql$' -and [int]$Matches[1] -le 39
    })
    $archive = [IO.Compression.ZipFile]::OpenRead($Path)
    try {
        $actual = @($archive.Entries | Where-Object {
            $_.FullName -clike 'BOOT-INF/classes/db/migration/V*.sql'
        } | Select-Object -ExpandProperty Name)
        if ($expected.Count -ne 32 -or $actual.Count -ne $expected.Count -or
            (Compare-Object $expected $actual -CaseSensitive)) {
            throw "P1 comparison requires two V39-schema JARs. Check -BaselineJar and -ApplicationJar. Incompatible build: $Path"
        }
    } finally {
        $archive.Dispose()
    }
}
Assert-ProjectionSchema $baseline
Assert-ProjectionSchema $candidate
$lab = New-SportLab 5
$ports = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port
foreach ($port in $lab.Port,$lab.Db,$lab.Redis,$lab.Mq) {
    if ($ports -contains $port) { throw "Lab port $port already in use" }
}
$env:SPORT_PROJECTION_LAB = $lab.Project
$env:SPORT_REMOTE_ENABLED = 'false'
$out = New-Item -ItemType Directory -Path "$PSScriptRoot/../target/projection-$($lab.Project)"
Write-Output "Experiment $($out.FullName)"
Get-FileHash -LiteralPath $baseline,$candidate | Select-Object Hash,Path | ConvertTo-Json |
    Set-Content -LiteralPath "$out/builds.json" -Encoding utf8
function Assert-OrderSample {
    $shape = Invoke-SportLabSql $lab "select concat(count(*),':',sum(state='PENDING'),':',sum(state='CLOSED')) from trade_order"
    if ($shape -ne '301:241:60') { throw "Order sample changed $shape" }
}
try {
    Start-SportLab $lab
    $jar = $baseline
    Start-SportApp $lab 'projection-seed'
    if ((Invoke-SportLabSql $lab 'select count(*) from trade_order') -ne '0') { throw 'Expected a fresh lab' }
    node "$PSScriptRoot/payment/projection.mjs" seed "$out"
    if ($LASTEXITCODE) { throw 'Expected legacy receipt masking' }
    Stop-SportApp $lab
    # The SQL client has its own session zone. Seed DATETIME values in application time.
    $sql = @'
SET time_zone='+08:00';
INSERT INTO trade_order(id,code,buyer,child,product,title,total,discount,venue_fee,cancel_hours,state,expires,created_at)
WITH RECURSIVE seq AS (select 2 n union all select n+1 from seq where n<301)
SELECT n,concat('LAB-',n),2,1,2,'压测十次卡',1300,0,0,2,if(n%5=0,'CLOSED','PENDING'),now()+interval 1 hour,now() FROM seq;
INSERT INTO trade_mock_channel(order_id,reference_id,amount,scenario,state,due)
SELECT id,concat('ATTEMPT-',id),0,'FAIL','FAIL',now() FROM trade_order WHERE id>1 and id%5=1;
INSERT INTO trade_channel_task(reference_id,order_id,cents,state,due)
SELECT concat('PAY-',id),id,130000,if(id%5=2,'CHECK','REVIEW'),now()+interval 1 hour FROM trade_order WHERE id%5 in (2,3);
ANALYZE TABLE trade_order,trade_channel_task,trade_mock_channel;
'@
    Invoke-SportLabSql $lab $sql
    # Restart even between B1 and B2 to give each run the same warm-up.
    foreach ($phase in 'A1','B1','B2','A2') {
        # Each pair exceeds 200 HTTP calls. Respect the signed-in actor quota of 350/min.
        if ($phase -eq 'B2') {
            $delay = 61000 - ([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() % 60000)
            Write-Output "Waiting $delay ms for a fresh quota window"
            Start-Sleep -Milliseconds $delay
        }
        $jar = $phase.StartsWith('A') ? $baseline : $candidate
        Start-SportApp $lab "projection-$phase"
        Assert-OrderSample
        node "$PSScriptRoot/payment/projection.mjs" $phase "$out"
        if ($LASTEXITCODE) { throw "$phase comparison failed" }
        Assert-OrderSample
        Stop-SportApp $lab
    }
    $plan = (Get-Content "$PSScriptRoot/profile-plan.sql" -Raw -Encoding utf8).Replace('@buyer=5','@buyer=2')
    Invoke-SportLabSql $lab $plan | Set-Content "$out/plans.txt" -Encoding utf8
    Write-Output 'PASS retained fields, pending/closed counts and blocked historical payment'
} finally {
    Remove-SportLab $lab
}
