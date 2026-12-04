# Dot-sourced by LifeDiaryManage.ps1. No automatic service actions.
function Load-Settings {
 $next=$defaults.Clone()
 if(Test-Path $configPath){$value=Get-Content -LiteralPath $configPath -Raw|ConvertFrom-Json;foreach($property in $value.PSObject.Properties){$next[$property.Name]=$property.Value}}
 foreach($key in @('WebPort','BackendPort')){if([int]$next[$key] -lt 1 -or [int]$next[$key] -gt 65535){throw "Invalid $key"}}
 $script:config=$next
}
function Save-Settings {New-Item -ItemType Directory -Force $stateRoot|Out-Null;$config|ConvertTo-Json -Depth 8|Set-Content -LiteralPath $configPath -Encoding UTF8}
function Write-NewLogs([string[]]$paths,[hashtable]$seen) {
 foreach($path in $paths){if($path -and (Test-Path -LiteralPath $path)){
  $lines=@(Get-Content -LiteralPath $path -ErrorAction SilentlyContinue);$count=if($seen.ContainsKey($path)){[int]$seen[$path]}else{0}
  if($lines.Count -lt $count){$count=0};for($i=$count;$i -lt $lines.Count;$i++){Write-Host $lines[$i]};$seen[$path]=$lines.Count
 }}
}
function Invoke-Runner([string]$file,[hashtable]$parameters,[string[]]$watchedLogs=@()) {
 New-Item -ItemType Directory -Force $stateRoot|Out-Null
 $tag=[guid]::NewGuid().ToString('N');$out=Join-Path $stateRoot "prepare-$tag.log";$err=Join-Path $stateRoot "prepare-$tag-error.log"
 # Argument data is serialized; settings cannot become executable shell fragments.
 $payload=@{File=$file;Parameters=$parameters}|ConvertTo-Json -Depth 8 -Compress
 $encoded=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($payload))
 $command='$ErrorActionPreference="Stop";$ProgressPreference="SilentlyContinue";try{$data=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String("PAYLOAD"))|ConvertFrom-Json;$parameters=@{};foreach($p in $data.Parameters.PSObject.Properties){$parameters[$p.Name]=$p.Value};& $data.File @parameters;exit 0}catch{Write-Error $_;exit 1}'
 $command=$command.Replace('PAYLOAD',$encoded)
 $shell=(Get-Process -Id $PID).Path
 $process=Start-Process $shell -ArgumentList @('-NoProfile','-NonInteractive','-InputFormat','Text','-OutputFormat','Text','-EncodedCommand',[Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($command))) -WindowStyle Hidden -PassThru -RedirectStandardOutput $out -RedirectStandardError $err
 $seen=@{};$paths=@($out,$err)+$watchedLogs
 Write-Host "Working... live output follows. Log: $out"
 while(!$process.HasExited){Write-NewLogs $paths $seen;Start-Sleep -Milliseconds 250;$process.Refresh()}
 $process.WaitForExit();Write-NewLogs $paths $seen
 if($process.ExitCode -ne 0){throw "Preparation failed (exit $($process.ExitCode)). See $out and $err. Existing settings were retained."}
}
function Web-Prepared {
 $directory=[string]$config.WebDirectory
 return ($directory -and (Test-Path -LiteralPath (Join-Path $directory 'node_modules/vite/bin/vite.js')) -and (Test-Path -LiteralPath (Join-Path $directory 'dist/index.html')) -and (Test-Path -LiteralPath (Join-Path $directory 'vite.config.ts')))
}
function Prepare-Web {
 $directory=Join-Path $env:TEMP ('LifeDiary-Managed-Web-'+[guid]::NewGuid().ToString('N'))
 Write-Host "Preparing Web outside OneDrive: $directory"
 Invoke-Runner (Join-Path $project 'web/Run-Web.ps1') @{Action='Build';RunDirectory=$directory;SkipTests=$true}
 if(!(Test-Path -LiteralPath (Join-Path $directory 'dist/index.html')) -or !(Test-Path -LiteralPath (Join-Path $directory 'node_modules/vite/bin/vite.js'))){throw 'Preparation did not produce a usable Web environment; previous settings retained.'}
 Load-Settings
 $config.WebDirectory=$directory;Save-Settings
 Write-Host "WEB_PREPARED: $directory" -ForegroundColor Green
 Write-Host 'WebDirectory saved and applied immediately. Choose w+ or all+ to start.'
}
function Qa-Running {
 if(!$runtime.QaDirectory){return $false};$path=Join-Path $runtime.QaDirectory 'runtime.json'
 if(!(Test-Path $path)){return $false}
 try{$r=Get-Content $path -Raw|ConvertFrom-Json;$process=Get-CimInstance Win32_Process -Filter "ProcessId=$([int]$r.pid)" -ErrorAction SilentlyContinue
  if(!$process -or !$process.CommandLine){return $false}
  $expected=[IO.Path]::GetFullPath($runtime.QaDirectory).Replace('\','/');if(!$process.CommandLine.Replace('\','/').Contains($expected)){return $false}
  return @((Listeners ([int]$r.port))|Where-Object OwningProcess -eq ([int]$r.pid)).Count -gt 0
 }catch{return $false}
}
function Show-Summary {
 foreach($name in @('Backend','Web','QaWeb')){
  $process=Owned $name
  $configured=if($name -eq 'Backend'){$config.BackendJar -and $config.BackendConfigFile}else{Web-Prepared}
  $status=if($process){'RUNNING'}elseif($configured){'STOPPED'}else{'UNCONFIGURED'}
  Write-Host ('{0,-13} {1,-14} {2}' -f $name,$status,$(if($process){"PID $($process.Id)"}else{''}))
 }
 $qa=if(Qa-Running){'RUNNING'}elseif($config.JavaHome -and $config.Maven){'STOPPED'}else{'UNCONFIGURED'}
 Write-Host ('{0,-13} {1}' -f 'QA Backend',$qa)
 $mysql=Get-Service -Name $config.MySqlService -ErrorAction SilentlyContinue
 $state=if($mysql -and $mysql.Status -eq 'Running'){'RUNNING'}elseif($mysql){'STOPPED'}else{'UNCONFIGURED'}
 Write-Host ('{0,-13} {1} {2}' -f 'MySQL',$state,$(if(!$config.MySqlMappingConfirmed){'(management UNCONFIGURED)'}else{''}))
}
function Test-WebReady([switch]$QaMode) {
 $name=if($QaMode){'QaWeb'}else{'Web'};$record=$runtime[$name]
 if(!(Owned $name)){return $false}
 if($QaMode -and $record.QaDirectory -ne $runtime.QaDirectory){return $false}
 $url=$record.Url;if(!$url){$url=if($QaMode){"https://localhost:$($config.WebPort)"}else{$config.WebUrl}}
 $arguments=@((Join-Path $PSScriptRoot 'LifeDiary-WebProbe.mjs'),$url);if($QaMode){$arguments+=$runtime.QaDirectory}
 $old=$ErrorActionPreference
 try{$ErrorActionPreference='Continue';$output=& node.exe @arguments 2>&1;$ok=$LASTEXITCODE -eq 0}finally{$ErrorActionPreference=$old}
 if($ok){Write-Host "WEB_READY: $url" -ForegroundColor Green;return $true}
 Write-Host ($output|Out-String).Trim();return $false
}
function Wait-WebReady([switch]$QaMode) {
 $name=if($QaMode){'QaWeb'}else{'Web'};$record=$runtime[$name];$seen=@{}
 Write-Host 'Waiting for Web document and Backend proxy...'
 for($i=0;$i -lt 15;$i++){
  Write-NewLogs @($record.Log,$record.ErrorLog) $seen
  if(!(Owned $name)){throw "Web exited. See $($record.ErrorLog)"}
  if(Test-WebReady -QaMode:$QaMode){return};Start-Sleep -Milliseconds 500
 }
 throw 'Web did not become ready; browser was not opened. Inspect the displayed logs.'
}
function Open-Web([switch]$QaMode) {
 Start-Web -QaMode:$QaMode
 $name=if($QaMode){'QaWeb'}else{'Web'};Start-Process $runtime[$name].Url
}
function Start-QaAll {
 if(Qa-Running){Write-Host 'Reusing existing QA Backend; it will not be restarted.'}else{Qa 'Start'}
 Start-Web -QaMode
}
function Stop-QaAll {
 Stop-Owned 'QaWeb'
 if(Owned 'QaWeb'){Write-Host 'Batch stop cancelled; Backend retained.';return}
 Qa 'Stop'
}
function Invoke-QaMenu([string]$command) {
 Load-Settings
 switch($command.Trim().ToLowerInvariant()){
  'b+'{if(Qa-Running){Write-Host 'QA Backend already RUNNING.'}else{Qa 'Start'}}
  'b-'{Qa 'Stop'} 'wb'{Prepare-Web} 'w+'{Start-Web -QaMode} 'w-'{Stop-Owned 'QaWeb'}
  'all+'{Start-QaAll} 'all-'{Stop-QaAll} 's'{Qa 'Status'} 'm'{Qa 'Mail'}
  'c+'{Certificates $true} 'c-'{Certificates $false} 't'{Qa 'Test'}
  'wt'{if(!(Qa-Running)){throw 'Start QA Backend first.'};& (Join-Path $project 'web/Run-Web.ps1') -Action Smoke -QaRunDirectory $runtime.QaDirectory}
  default{Write-Warning "Unknown QA command: $command"}
 }
}

