# Mock-only safety checks: this file must never call service mutation commands.
$ErrorActionPreference='Stop'
. "$PSScriptRoot/LifeDiaryManage.ps1" -Action SelfTest
$script:mutations=0
function Start-Service { $script:mutations++;throw 'Unexpected Start-Service' }
function Stop-Service { $script:mutations++;throw 'Unexpected Stop-Service' }
function Restart-Service { $script:mutations++;throw 'Unexpected Restart-Service' }
function Stop-Process { $script:mutations++;throw 'Unexpected Stop-Process' }
function Read-Host { 'NO' }
function Get-Service { [pscustomobject]@{Name='SyntheticService';Status='Running'} }
$config.BackendJar="";$config.BackendConfigFile=""
$config.MySqlMappingConfirmed=$false
$rejected=$false;try{MySql 'Start'}catch{$rejected=$true};if(!$rejected){throw 'Unconfirmed MySQL mapping accepted'}
$config.MySqlMappingConfirmed=$true
MySql 'Stop';MySql 'Restart'
Stop-Owned '__not_registered'
$rejected=$false;try{Start-Backend}catch{$rejected=$true};if(!$rejected){throw 'W1 deployment boundary bypassed'}
if($script:mutations -ne 0){throw 'Mutation occurred'}
Write-Output 'MANAGER_SAFETY_TESTS_PASS: unconfirmed mapping denied; cancelled shared stops/restart; unowned PID protected; W1 boundary preserved.'

