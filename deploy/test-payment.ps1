#requires -Version 7.4
# Launch in a separate pwsh process. Uses two fresh databases and never starts shared QA.
param([string]$BuildRoot=(Split-Path $PSScriptRoot),[switch]$Worker,[switch]$Interactive,[switch]$WithPeer)
$ErrorActionPreference='Stop'
if(!$Worker){
  $opts=@()
  if($Interactive){$opts+='-Interactive'}
  if($WithPeer){$opts+='-WithPeer'}
  & (Join-Path $PSHOME ($IsWindows ? 'pwsh.exe' : 'pwsh')) -NoProfile -File $PSCommandPath -Worker -BuildRoot $BuildRoot @opts
  if($LASTEXITCODE){throw 'Payment lab failed'}
  return
}
. "$PSScriptRoot/lab.ps1"
$jar=(Resolve-Path "$BuildRoot/backend/sport-tutor-app/target/sport-tutor-app-0.1.0-SNAPSHOT.jar").Path
$simJar=(Resolve-Path "$BuildRoot/backend/payment-simulator/target/payment-simulator-0.1.0-SNAPSHOT.jar").Path
$lab=New-SportLab 6
$ports=[Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port
foreach($port in 18086,19091,13315,13311,26384,25678){
  if($ports -contains $port){throw "Lab port $port is occupied"}
}
if($WithPeer -and ($Interactive -or $ports -contains 18087)){throw 'WithPeer requires automated mode and free port 18087'}
$peer=$null
$project=$lab.Project+'-channel'
$compose=@('compose','-p',$project,'-f',"$PSScriptRoot/compose.paylab.yaml")
$env:PAYLAB_PASSWORD=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$env:SPORT_REMOTE_KEY=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$env:SPORT_REMOTE_URL='http://127.0.0.1:19091'
$env:SPORT_REMOTE_ENABLED='true'
$env:PAYLAB_CALLBACK='http://127.0.0.1:18086'
$env:PAYLAB_PORT='19091'
$env:PAYLAB_DB_PORT='13315'
$sim=@{Process=$null}
function Stop-SportChannel {
  if($sim.Process -and !$sim.Process.HasExited){
    Stop-Process -InputObject $sim.Process
    $sim.Process.WaitForExit()
  }
}
function Start-SportChannel([string]$mode) {
  $java=Join-Path $env:JAVA_HOME 'bin/java'
  $settings=@{}
  if($IsWindows){$java+='.exe';$settings.WindowStyle='Hidden'}
  $log="$PSScriptRoot/../logs/channel-$mode.log"
  $isolated=@{
    PAYLAB_KEY=$env:SPORT_REMOTE_KEY; PAYLAB_MODE=$mode; SPORTTUTOR_SECRETS=$null
    SPRING_PROFILES_ACTIVE=$null; SPORT_PRIVACY_KEY=$null; SPORT_MQ_PASSWORD=$null
    SPRING_DATASOURCE_URL=$null; SPRING_FLYWAY_URL=$null; SERVER_PORT=$null
  }
  $sim.Process=Start-Process $java @settings -Environment $isolated -ArgumentList @('-Xmx256m','-jar',('"'+$simJar+'"')) -PassThru -RedirectStandardOutput $log -RedirectStandardError "$log.err.log"
  for($i=0;$i -lt 70;$i++){
    Start-Sleep 1
    if($sim.Process.HasExited){throw "Simulator failed to start, inspect $log"}
    if(Select-String -LiteralPath $log -SimpleMatch 'Started PayLab'){return}
  }
  throw 'Channel startup timeout'
}
function Invoke-SportChannelSql([string]$sql){
  $r=$sql|docker @compose exec -T ledger sh -c 'MYSQL_PWD=$MYSQL_PASSWORD mysql -h127.0.0.1 -upaylab -NB paylab'
  if($LASTEXITCODE){throw 'Channel verification query failed'}
  return $r
}
function Start-SportMerchant([string]$label,$merchant=$lab){
  $secret=$env:PAYLAB_PASSWORD
  $env:PAYLAB_PASSWORD=$null
  try {Start-SportApp $merchant $label} finally {$env:PAYLAB_PASSWORD=$secret}
}
function Test-SportChannel([string]$phase){
  node "$PSScriptRoot/payment/verify.mjs" $phase
  if($LASTEXITCODE){throw "Verification failed in $phase"}
}
try{
  Start-SportLab $lab
  docker @compose up -d --wait
  if($LASTEXITCODE){throw 'Channel database failed'}
  if($Interactive){
    Start-SportChannel 'NORMAL'
    Start-SportMerchant 'paylab'
    $null=Read-Host 'Open http://127.0.0.1:18086/ with local demo accounts. Enter ends this disposable lab'
    return
  }
  Start-SportChannel 'DUPLICATE'
  Start-SportMerchant 'payment'
  Test-SportChannel 'normal'
  if((Invoke-SportChannelSql 'select count(*) from pay_entry where delivered=1') -ne '2'){throw 'Duplicate delivery not acknowledged'}
  if((Invoke-SportLabSql $lab "select count(*) from trade_channel_task where source='CALLBACK'") -ne '2'){throw 'Callback not demonstrated'}
  Stop-SportChannel
  Test-SportChannel 'outage'
  Start-SportChannel 'TIMEOUT'
  Test-SportChannel 'ambiguous'
  if((Invoke-SportChannelSql "select count(*) from pay_entry where reference_id='PAY-3'") -ne '1'){throw 'Expected remote debit before crash'}
  Stop-SportApp $lab
  if((Invoke-SportLabSql $lab "select count(*) from trade_cash where order_id=3") -ne '0'){throw 'Unexpected local receipt before restart'}
  Start-SportMerchant 'payment-restart'
  Test-SportChannel 'restart'
  if((Invoke-SportLabSql $lab "select count(*) from trade_channel_task where state='DONE' and source='QUERY'") -ne '3'){throw 'Recovery count failed'}
  if((Invoke-SportChannelSql "select count(*) from pay_entry where reference_id='PAY-2' and returned=cents") -ne '1'){throw 'Missing late reversal'}
  if((Invoke-SportLabSql $lab "select concat(count(*),':',sum(amount)) from trade_cash where channel='REMOTE'") -ne '3:1950.00'){throw 'Unexpected merchant total'}
  if((Invoke-SportChannelSql "select sum(cents-returned) from pay_entry where reference_id like 'PAY-%'") -ne '195000'){throw 'Channel balance mismatch'}
  $null=Invoke-SportChannelSql "insert into pay_entry(reference_id,order_id,cents,delivered) values('PAY-99999',99999,100,1)"
  $null=Invoke-SportLabSql $lab "insert into trade_cash(reference_id,order_id,amount,channel) values('PAY-99998',99998,1,'REMOTE')"
  Test-SportChannel 'comparison'
  Test-SportChannel 'review'
  if((Invoke-SportLabSql $lab "select count(*) from trade_channel_review where reference_id='PAY-4'") -ne '1'){throw 'Review replay mismatch'}
  # Simulate an exhausted lookup with no matching debit. Manual review cannot initiate a new debit.
  $null=Invoke-SportLabSql $lab "insert into trade_channel_task(reference_id,order_id,cents,state,attempts) values('PAY-5',5,130000,'REVIEW',6)"
  Test-SportChannel 'missing'
  if($WithPeer){
    $peer=[pscustomobject]@{Num=$lab.Num;Service=$null;Port=18087;Db=$lab.Db;Redis=$lab.Redis;Mq=$lab.Mq}
    Start-SportMerchant 'payment-peer' $peer
    Set-SportLab $lab
    Test-SportChannel 'pair'
    if((Invoke-SportChannelSql "select count(*) from pay_entry where order_id between 6 and 13") -ne '8'){throw 'Channel charge count mismatch'}
    if((Invoke-SportLabSql $lab "select count(*) from trade_cash where order_id between 6 and 13") -ne '8'){throw 'Cash count mismatch'}
    if((Invoke-SportLabSql $lab "select count(*) from trade_pass where origin between 6 and 13") -ne '8'){throw 'Pass count mismatch'}
    Write-Output 'PASS two merchant JVMs, 8 signed debits and 8 matched passes'
  }
  Write-Output 'PASS independent stores, callbacks, lost acknowledgement, restart, refunds, signed comparison'
} finally {
  if($peer){Stop-SportApp $peer}
  Stop-SportChannel
  try {Remove-SportLab $lab} finally {
    if($project -match '^sporttutor-lab-[a-f0-9]{32}-channel$'){
      docker @compose down --volumes
      if($LASTEXITCODE){throw 'Channel cleanup failed'}
    }
  }
}
