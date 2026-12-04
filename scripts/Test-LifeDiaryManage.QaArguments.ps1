# Exercise real Qa() argument forwarding against a stub script, never a real server.
$ErrorActionPreference='Stop'
. "$PSScriptRoot/LifeDiaryManage.ps1" -Action SelfTest
$script:qaStub=Join-Path $env:TEMP ('LifeDiary-QaArguments-'+[guid]::NewGuid().ToString('N')+'.ps1')
$stub='param($Action,$JavaHome,$RunDirectory,$Email,$Purpose);[pscustomobject]@{Action=$Action;JavaHome=$JavaHome;RunDirectory=$RunDirectory;Email=$Email;Purpose=$Purpose}'
Set-Content -LiteralPath $script:qaStub -Value $stub -Encoding UTF8
function Join-Path($Path,$ChildPath){if($ChildPath -eq 'P2-DomainServer.ps1'){return $script:qaStub};Microsoft.PowerShell.Management\Join-Path $Path $ChildPath}
function Confirm-Stop {$true}
function Save-State {}
function Read-Host($Prompt){if($Prompt -like 'Synthetic*'){return 'fixture@example.test'};return 'VERIFY'}
$config.JavaHome='test-jdk';$runtime=@{}
foreach($verb in @('Status','Smoke','Mail','Stop')){
 $runtime.QaDirectory='isolated-fixture'
 $result=Qa $verb
 if($result.Action -ne $verb -or $result.JavaHome -ne 'test-jdk' -or $result.RunDirectory -ne 'isolated-fixture'){throw "Forwarding failed: $verb"}
 if($verb -eq 'Mail' -and ($result.Email -ne 'fixture@example.test' -or $result.Purpose -ne 'VERIFY')){throw 'Mail arguments missing'}
}
Write-Output 'QA_ARGUMENT_FORWARDING_PASS: Status, Smoke, Mail, Stop; no real server action.'
