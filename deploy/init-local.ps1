# Generate local development credentials once, before the first Compose start.
$ErrorActionPreference = 'Stop'
$root = Join-Path $PSScriptRoot '.secrets'
$files = @('admin/root', 'local/spring.datasource.password', 'local/spring.flyway.password')
if (Test-Path -LiteralPath $root) {
    foreach ($name in $files) {
        if (!(Test-Path -LiteralPath (Join-Path $root $name) -PathType Leaf)) {
            throw 'Incomplete secrets. Restore the original credentials for this volume.'
        }
    }
    Write-Output 'Keeping existing credentials.'
    return
}
New-Item -ItemType Directory -Path $root | Out-Null
if ($env:OS -eq 'Windows_NT') {
    $sid = [System.Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    icacls.exe $root /inheritance:r /grant:r "*${sid}:(OI)(CI)F" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Cannot restrict secret directory access.' }
} else {
    chmod 700 -- $root
    if ($LASTEXITCODE) {throw 'Cannot restrict secret directory access.'}
}
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try {
    foreach ($name in $files) {
        $path = Join-Path $root $name
        [System.IO.Directory]::CreateDirectory([System.IO.Path]::GetDirectoryName($path)) | Out-Null
        $bytes = New-Object byte[] 32
        $rng.GetBytes($bytes)
        $secret = [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
        [System.IO.File]::WriteAllText($path, $secret, [System.Text.Encoding]::ASCII)
    }
} finally {
    $rng.Dispose()
}
