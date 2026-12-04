# Focused manager regression tests; every service/process action is mocked.
$ErrorActionPreference='Stop'
. "$PSScriptRoot/LifeDiaryManage.ps1" -Action SelfTest
$testRoot=Join-Path $env:TEMP ('LifeDiary-Manager-Unit-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory $testRoot|Out-Null
$stateRoot=$testRoot;$configPath=Join-Path $testRoot 'settings.json';$statePath=Join-Path $testRoot 'runtime.json';$runtime=@{}
function Assert-Manager($condition,[string]$message){if(!$condition){throw $message}}
& {
 function Load-Settings {}
 $script:prepared=0
 function Prepare-Web {$script:prepared++}
 Invoke-QaMenu 'wb'
 Assert-Manager ($script:prepared -eq 1) 'wb dispatch missing'
}
& {
 $config.WebDirectory='previous';Save-Settings
 function Invoke-Runner($file,$parameters,$watchedLogs){
  foreach($relative in @('dist/index.html','node_modules/vite/bin/vite.js','vite.config.ts')){$path=Join-Path $parameters.RunDirectory $relative;New-Item -ItemType Directory -Force (Split-Path $path)|Out-Null;Set-Content $path 'fixture'}
  $disk=Get-Content $configPath -Raw|ConvertFrom-Json;$disk.MySqlLog='changed while preparing';$disk|ConvertTo-Json|Set-Content $configPath
  Assert-Manager ($parameters.SkipTests -eq $true) 'Preparation must skip product tests'
 }
 Prepare-Web
 $disk=Get-Content $configPath -Raw|ConvertFrom-Json
 Assert-Manager ($disk.WebDirectory -eq $config.WebDirectory -and (Web-Prepared)) 'Prepared directory not persisted/applied'
 Assert-Manager ($config.MySqlLog -eq 'changed while preparing') 'Concurrent settings edit lost'
 $before=$disk.WebDirectory
 function Invoke-Runner {throw 'synthetic build failure'}
 $failed=$false;try{Prepare-Web}catch{$failed=$true}
 Assert-Manager ($failed -and (Get-Content $configPath -Raw|ConvertFrom-Json).WebDirectory -eq $before) 'Failed build overwrote settings'
}
& {
 $script:events=@();$script:ready=$false
 function Qa-Running {$true};function Owned {$null};function Assert-Free {}
 function Web-Prepared {$script:ready}
 function Prepare-Web {$script:events+='prepare';$script:ready=$true;$config.WebDirectory=$testRoot}
 function Launch {$script:events+='launch'}
 function Wait-WebReady {$script:events+='ready'}
 $runtime.QaDirectory=$testRoot;Set-Content (Join-Path $testRoot 'control.properties') "webOrigin=https://localhost:$($config.WebPort)"
 Start-Web -QaMode
 Assert-Manager (($script:events -join ',') -eq 'prepare,launch,ready') 'w+ must auto-prepare before launch/readiness'
}
& {
 $script:events=@()
 function Qa-Running {$true};function Qa {throw 'Existing Backend must not restart'};function Start-Web {$script:events+='web'}
 Start-QaAll
 Assert-Manager (($script:events -join ',') -eq 'web') 'Combined start failed to reuse Backend'
 function Qa-Running {$false};function Qa($verb){$script:events+=$verb}
 $script:events=@();Start-QaAll
 Assert-Manager (($script:events -join ',') -eq 'Start,web') 'Combined start order wrong'
}
& {
 function Stop-Owned {};function Owned {[pscustomobject]@{Id=123}};function Qa {throw 'Backend stopped after Web cancellation'}
 Stop-QaAll
 function Owned {$null};$script:stops=@();function Stop-Owned {$script:stops+='web'};function Qa($verb){$script:stops+=$verb}
 Stop-QaAll
 Assert-Manager (($script:stops -join ',') -eq 'web,Stop') 'Combined stop order wrong'
}
& {
 $script:opened=$false;function Start-Process {$script:opened=$true};function Start-Web {throw 'not ready'}
 try{Open-Web -QaMode}catch{}
 Assert-Manager (!$script:opened) 'Browser opened before readiness'
 function Start-Web {$runtime.QaWeb=@{Url='https://localhost:5173'}}
 Open-Web -QaMode
 Assert-Manager $script:opened 'Ready Web did not open browser'
}
& {
 $config.WebDirectory='one';Save-Settings
 $disk=Get-Content $configPath -Raw|ConvertFrom-Json;$disk.WebDirectory='two';$disk|ConvertTo-Json|Set-Content $configPath
 Load-Settings
 Assert-Manager ($config.WebDirectory -eq 'two') 'Settings require restart'
}
Write-Output 'MANAGER_WEB_REGRESSION_PASS: wb dispatch, prepare/save/reload, failed-build retention, automatic preparation, combined start/stop, cancellation and browser gating.'
