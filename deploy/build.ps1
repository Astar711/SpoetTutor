# Build in a clean workspace, with no process locking the target JAR.
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
Push-Location "$root/frontend"
try {
    npm.cmd ci --no-fund --no-audit
    if ($LASTEXITCODE) {throw 'npm ci failed'}
    foreach ($target in @('build','student','coach')) {
        npm.cmd run $target
        if ($LASTEXITCODE) {throw "Frontend build failed for $target"}
    }
    Set-Location "$root/backend"
    if (!$env:JAVA_HOME) {$env:JAVA_HOME=[Environment]::GetEnvironmentVariable('JAVA_HOME','User')}
    .\mvnw.cmd -B -ntp clean verify
    if ($LASTEXITCODE) {throw 'Backend build failed'}
} finally {Pop-Location}
