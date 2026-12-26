$ErrorActionPreference='Stop'
& "$PSScriptRoot/init-local.ps1"
$null = New-Item -ItemType Directory -Path "$PSScriptRoot/../logs" -Force
$file = Join-Path $PSScriptRoot '.secrets/local/spring.rabbitmq.password'
if (!(Test-Path $file)) {
    $bytes=New-Object byte[] 32
    $rng=[Security.Cryptography.RandomNumberGenerator]::Create()
    $rng.GetBytes($bytes)
    $rng.Dispose()
    [IO.File]::WriteAllText($file,[BitConverter]::ToString($bytes).Replace('-',''))
}
foreach ($name in @('sport.privacy.key','sport.metrics.token')) {
    $secretPath=Join-Path (Split-Path $file) $name
    if (!(Test-Path -LiteralPath $secretPath)) {
        $bytes=New-Object byte[] 32
        $rng=[Security.Cryptography.RandomNumberGenerator]::Create()
        $rng.GetBytes($bytes)
        $rng.Dispose()
        $out=[IO.File]::Open($secretPath,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
        try {$encoded=[Text.Encoding]::ASCII.GetBytes([BitConverter]::ToString($bytes).Replace('-',''));$out.Write($encoded,0,$encoded.Length)} finally {$out.Dispose()}
    }
}
$env:SPORT_MQ_PASSWORD=[IO.File]::ReadAllText($file)
$env:SPORTTUTOR_SECRETS=(Split-Path $file).Replace('\','/')+'/'
if (!$env:JAVA_HOME -and $env:OS -eq 'Windows_NT') {
    $env:JAVA_HOME=[Environment]::GetEnvironmentVariable('JAVA_HOME','User')
}
if (!$env:JAVA_HOME) {throw 'Set JAVA_HOME to JDK 21'}
$env:PATH=(Join-Path $env:JAVA_HOME 'bin')+[IO.Path]::PathSeparator+$env:PATH
$env:SPRING_PROFILES_ACTIVE='local'
