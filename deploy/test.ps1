$ErrorActionPreference='Stop'
Push-Location "$PSScriptRoot/../frontend"
try {
    if ((Invoke-RestMethod http://127.0.0.1:18080/actuator/health).status -ne 'UP'){throw 'Start QA first'}
    node --test tests/client.mjs
    if ($LASTEXITCODE) {throw 'Client unit checks failed'}
    node --test tests/api.mjs
    if ($LASTEXITCODE) {throw 'Integration checks failed'}
    npm.cmd test
    if ($LASTEXITCODE) {throw 'Browser checks failed'}
} finally { Pop-Location }
