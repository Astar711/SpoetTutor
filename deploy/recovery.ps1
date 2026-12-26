# Consume mysql -NB output in memory only. The ledger is separate from the violation count.
$recoverySql=Get-Content -LiteralPath "$PSScriptRoot/recovery-check.sql" -Raw -Encoding utf8
function Test-SportRecovery([string[]]$baseline,[string[]]$restored){
 if(!$baseline -or !$restored -or $baseline[0] -ne '0' -or $baseline.Count -ne $restored.Count){return $false}
 for($i=0;$i -lt $baseline.Count;$i++){
  if($baseline[$i] -cne $restored[$i] -or ($i -gt 0 -and $baseline[$i] -notmatch '^[a-f0-9]{64}$')){return $false}
 }
 return $true
}
