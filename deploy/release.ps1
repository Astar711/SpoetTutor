#requires -Version 7.4
# Review the expanded plan with no secrets. Applying only changes the app container.
[CmdletBinding(SupportsShouldProcess)]
param(
  [Parameter(Mandatory)][ValidatePattern('^[a-z0-9./:_-]+@sha256:[a-f0-9]{64}$')][string]$Image,
  [Parameter(Mandatory)][string]$ConfigDirectory,
  [ValidateRange(1024,65535)][int]$Port=18081,
  [switch]$Apply
)
$ErrorActionPreference='Stop'
$dir=(Resolve-Path -LiteralPath $ConfigDirectory).Path
if(!(Test-Path -LiteralPath (Join-Path $dir 'application-prod.yml') -PathType Leaf)){
  throw 'A mounted application-prod.yml is required'
}
$old=@($env:SPORT_RELEASE_IMAGE,$env:SPORT_CONFIG_DIR,$env:SPORT_APP_PORT)
try {
  $env:SPORT_RELEASE_IMAGE=$Image
  $env:SPORT_CONFIG_DIR=$dir
  $env:SPORT_APP_PORT="$Port"
  $compose=@('compose','-p','sporttutor-prod','-f',"$PSScriptRoot/compose.prod.yaml")
  docker @compose config --quiet
  if($LASTEXITCODE){throw 'Invalid Compose model'}
  Write-Output "Validated image reference and Compose model for port $Port"
  if(!$Apply -or !$PSCmdlet.ShouldProcess($Image,'Replace SportTutor application')){return}
  docker @compose pull app
  if($LASTEXITCODE){throw 'Pull failed. Running container unchanged.'}
  docker @compose up -d --no-deps --pull never app
  if($LASTEXITCODE){throw 'Failed to launch release'}
  for($attempt=0;$attempt -lt 45;$attempt++){
    Start-Sleep -Seconds 2
    try {
      $health=Invoke-RestMethod -Uri "http://127.0.0.1:$Port/actuator/health" -TimeoutSec 2 -MaximumRedirection 0
      if($health.status -eq 'UP'){
        $id=docker @compose ps -q app
        if(!$LASTEXITCODE -and $id -and (docker inspect -f '{{.Config.Image}}' $id) -ceq $Image){
          Write-Output "PASS healthy $Image"
          return
        }
      }
    } catch { continue }
  }
  throw 'Health check failed. Keep traffic drained and use the documented schema-aware rollback.'
} finally {
  $env:SPORT_RELEASE_IMAGE,$env:SPORT_CONFIG_DIR,$env:SPORT_APP_PORT=$old
}
