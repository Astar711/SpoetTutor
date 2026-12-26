$ErrorActionPreference='Stop'
Push-Location "$PSScriptRoot/../frontend"
try {
    if ((Invoke-RestMethod http://127.0.0.1:18080/actuator/health).status -ne 'UP'){throw 'Start QA first'}
    node --test tests/client.mjs
    if ($LASTEXITCODE) {throw 'Client unit checks failed'}
    node --test tests/api.mjs
    if ($LASTEXITCODE) {throw 'Integration checks failed'}
    # Login and registration share the QA IP's fixed 60-second bucket with the HTTP suite.
    # Start browser fixtures in a fresh window without changing service quotas.
    $delay = 61000 - ([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() % 60000)
    Write-Output "Waiting $delay ms for the next login quota window"
    Start-Sleep -Milliseconds $delay
    if($env:OS -eq "Windows_NT"){ npm.cmd test } else { npm test }
    if ($LASTEXITCODE) {throw 'Browser checks failed'}
} finally { Pop-Location }
