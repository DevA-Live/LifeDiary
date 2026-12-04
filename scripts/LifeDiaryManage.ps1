[CmdletBinding()]
param([ValidateSet('Menu','Status','Check','SelfTest')][string]$Action='Menu')
$ErrorActionPreference='Stop'
$project=Split-Path $PSScriptRoot -Parent
$stateRoot=Join-Path $env:LOCALAPPDATA 'LifeDiary/Manager'
$configPath=Join-Path $stateRoot 'settings.json'
$statePath=Join-Path $stateRoot 'runtime.json'
$config=@{MySqlService='MySQL84';MySqlMappingConfirmed=$false;BackendJar='';BackendConfigFile='';BackendPort=8080;BackendUrl='https://localhost:8080';WebDirectory='';WebPort=5173;WebUrl='http://localhost:5173';JavaHome=$env:JAVA_HOME;Maven='mvn.cmd';MavenRepo='';MySqlLog=''}
# Discover tools only; never launch services or change autostart while opening the menu.
if(!$config.JavaHome){$jdk=Get-ChildItem (Join-Path $env:ProgramFiles 'Java') -Directory -Filter 'jdk-21*' -ErrorAction SilentlyContinue|Sort-Object Name -Descending|Select-Object -First 1;if($jdk){$config.JavaHome=$jdk.FullName}}
if(!(Get-Command $config.Maven -ErrorAction SilentlyContinue)){
 $legacyTools=Join-Path $env:USERPROFILE '.codex/.chatgpt-projects/g-p-6aa3d595b61c8191878cc86c4dbec1bf/LifeDiary/.tools'
 $mavenCandidate=Join-Path $legacyTools 'apache-maven-3.9.11/bin/mvn.cmd'
 if(Test-Path $mavenCandidate){$config.Maven=$mavenCandidate;$config.MavenRepo=Join-Path $legacyTools 'm2'}
}
$defaults=$config.Clone()
$runtime=@{}
if(Test-Path $configPath){$v=Get-Content $configPath -Raw|ConvertFrom-Json;foreach($p in $v.PSObject.Properties){$config[$p.Name]=$p.Value}}
if(Test-Path $statePath){$v=Get-Content $statePath -Raw|ConvertFrom-Json;foreach($p in $v.PSObject.Properties){$runtime[$p.Name]=$p.Value}}
function Save-State {New-Item -ItemType Directory -Force $stateRoot|Out-Null;$runtime|ConvertTo-Json -Depth 8|Set-Content $statePath -Encoding UTF8}
function Confirm-Stop([string]$name){(Read-Host "Stop/restart shared service $name ? Type STOP") -ceq 'STOP'}
function Listeners([int]$port){@(Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue)}
function Assert-Free([int]$port){$listeners=Listeners $port;if($listeners.Count){throw "Port $port already occupied. No process was stopped."}}
function Owned([string]$name){
 $record=$runtime[$name];if(!$record){return $null}
 $process=Get-Process -Id $record.Pid -ErrorAction SilentlyContinue
 if(!$process -or $process.StartTime.ToUniversalTime().Ticks.ToString() -ne $record.StartTicks){return $null}
 return $process
}
function Status {
 foreach($name in @('Backend','Web','QaWeb')){ $process=Owned $name;$port=if($name -eq 'Backend'){$config.BackendPort}else{$config.WebPort};[pscustomobject]@{Service=$name;ManagedPid=if($process){$process.Id}else{'not running / unmanaged'};Port=$port;Listeners=((Listeners $port).OwningProcess -join ',');Url=if($name -eq 'Backend'){$config.BackendUrl}elseif($name -eq 'QaWeb'){"https://localhost:$($config.WebPort)"}else{$config.WebUrl}}|Format-List }
 Get-Service -Name $config.MySqlService -ErrorAction SilentlyContinue|Select-Object Name,Status,StartType|Format-List
 foreach($port in @(3306,3307)){Write-Output "MySQL candidate port $port PID: $((Listeners $port).OwningProcess -join ',')"}
 if($runtime.QaDirectory){Qa 'Status'}
 Write-Output "Settings: $configPath  Logs: $stateRoot"
}
function Launch([string]$name,[string]$exe,[string[]]$arguments,[string]$directory,[int]$port){
 if(Owned $name){throw "$name already managed and running."};Assert-Free $port
 New-Item -ItemType Directory -Force $stateRoot|Out-Null
 $tag=Get-Date -Format yyyyMMdd-HHmmss-fff
 $out=Join-Path $stateRoot "$name-$tag.log";$err=Join-Path $stateRoot "$name-$tag-error.log"
 $process=Start-Process -FilePath $exe -ArgumentList $arguments -WorkingDirectory $directory -WindowStyle Hidden -PassThru -RedirectStandardOutput $out -RedirectStandardError $err
  $url=if($name -eq 'QaWeb'){"https://localhost:$port"}elseif($name -eq 'Web'){"http://localhost:$port"}else{$config.BackendUrl}
 $runtime[$name]=@{Pid=$process.Id;StartTicks=$process.StartTime.ToUniversalTime().Ticks.ToString();Log=$out;ErrorLog=$err;Port=$port;Url=$url;QaDirectory=$(if($name -eq 'QaWeb'){$runtime.QaDirectory}else{''})};Save-State
 $seen=@{}
 Write-Host "$name starting; PID $($process.Id). Streaming startup logs..."
 for($i=0;$i -lt 60;$i++){
  Write-NewLogs @($out,$err) $seen;$process.Refresh()
  if($process.HasExited){throw "$name exited; see $err"}
  if(@((Listeners $port)|Where-Object OwningProcess -eq $process.Id).Count){Write-Host "$name listening on port $port";return}
  Start-Sleep -Milliseconds 500
 }
 throw "$name did not listen on port $port. Process retained for inspection; see $err."
}
function Stop-Owned([string]$name){
 $process=Owned $name;if(!$process){Write-Output "$name not owned by this manager; no process stopped.";return}
 if(!(Confirm-Stop $name)){return}
 # PID AND creation timestamp guard against PID reuse; never kill by port or executable name.
 $process=Owned $name;if(!$process){return};Stop-Process -Id $process.Id;Wait-Process -Id $process.Id -Timeout 20 -ErrorAction SilentlyContinue
 $runtime.Remove($name);Save-State
}
function Check-Backend {
 if(!$config.BackendJar -or !$config.BackendConfigFile){throw 'Normal Backend requires an explicitly selected deployed JAR and external configuration. Current W1 source remains H2-only; use QA until deployment is approved.'}
 foreach($path in @($config.BackendJar,$config.BackendConfigFile)){if(!(Test-Path -LiteralPath $path -PathType Leaf)){throw 'Configured Backend JAR/config file does not exist.'}}
 if($config.BackendJar.Contains('"') -or $config.BackendConfigFile.Contains('"')){throw 'Invalid configured path.'}
 if(!$config.JavaHome -or !(Test-Path (Join-Path $config.JavaHome 'bin/java.exe'))){throw 'JDK 21 is required.'}
 Assert-Free ([int]$config.BackendPort)
}
function Start-Backend {
 Check-Backend
 # No build, source edits, boundary bypass or schema initialization. Command-line settings
 # override any unsafe schema defaults in an independently selected deployment config.
 $settingsUri=([Uri]([IO.Path]::GetFullPath($config.BackendConfigFile))).AbsoluteUri
 $arguments=@('-jar',('"'+[IO.Path]::GetFullPath($config.BackendJar)+'"'),('"--spring.config.additional-location='+$settingsUri+'"'),'--spring.jpa.hibernate.ddl-auto=validate','--spring.sql.init.mode=never','--spring.flyway.enabled=false','--spring.liquibase.enabled=false','--server.address=127.0.0.1','--server.ssl.enabled=true',('--server.port='+$config.BackendPort))
 Launch 'Backend' (Join-Path $config.JavaHome 'bin/java.exe') $arguments (Split-Path ([IO.Path]::GetFullPath($config.BackendJar))) ([int]$config.BackendPort)
}
function Check-All {
 Check-Backend
 if(!$config.MySqlMappingConfirmed){throw 'Confirm the existing MySQL service mapping before starting all services.'}
 if(!$config.WebDirectory -or !(Test-Path (Join-Path $config.WebDirectory 'node_modules/vite/bin/vite.js'))){throw 'Prepare the external Web directory first.'}
 Assert-Free ([int]$config.WebPort)
}
function Start-All {Check-All;MySql 'Start';Start-Backend;Start-Web}
function Start-Web([switch]$QaMode){
 $name=if($QaMode){'QaWeb'}else{'Web'}
 if($QaMode -and !(Qa-Running)){throw 'QA Backend is not ready. Use QA all+ to start Backend and Web together.'}
 if(Owned $name){Write-Host "$name already running; checking connection.";Wait-WebReady -QaMode:$QaMode;return}
 Assert-Free ([int]$config.WebPort)
 if(!(Web-Prepared)){Write-Host 'Web environment missing: preparing automatically...';Prepare-Web}
 $directory=[string]$config.WebDirectory
 if([IO.Path]::GetFullPath($directory) -match '(?i)OneDrive'){throw 'Web run directory must be outside OneDrive.'}
 $previous=$env:LD_QA_RUN_DIRECTORY
 try{
  if($QaMode){
   $expected="https://localhost:$($config.WebPort)"
   $originLine=Get-Content (Join-Path $runtime.QaDirectory 'control.properties')|Where-Object {$_ -like 'webOrigin=*'}
   if($originLine -ne "webOrigin=$expected"){throw 'WebPort does not match the running QA Backend Origin. Restore its port setting; the Backend was not restarted.'}
   $env:LD_QA_RUN_DIRECTORY=$runtime.QaDirectory
  }else{Remove-Item Env:LD_QA_RUN_DIRECTORY -ErrorAction SilentlyContinue;Write-Host 'Normal Web is a UI shell; production proxy is not configured.'}
  Write-Host "Starting $name on localhost:$($config.WebPort)..."
  Launch $name (Get-Command node.exe).Source @(('"'+(Join-Path $directory 'node_modules/vite/bin/vite.js')+'"'),'--port',[string]$config.WebPort) $directory ([int]$config.WebPort)
  Wait-WebReady -QaMode:$QaMode
 }finally{if($null -eq $previous){Remove-Item Env:LD_QA_RUN_DIRECTORY -ErrorAction SilentlyContinue}else{$env:LD_QA_RUN_DIRECTORY=$previous}}
}function MySql([string]$verb){
 if(!$config.MySqlMappingConfirmed){throw 'MySQL84 exists, but ownership by LifeDiary is unconfirmed (legacy scripts use separate port 3307). Confirm service mapping in settings before managing it.'}
 $service=Get-Service -Name $config.MySqlService
 if($verb -eq 'Start'){if($service.Status -ne 'Running'){Start-Service -Name $service.Name};return}
 if(!(Confirm-Stop $service.Name)){return}
 if($verb -eq 'Restart'){Restart-Service -Name $service.Name}else{Stop-Service -Name $service.Name}
 return $true
 # StartMode is intentionally untouched. No mysql client, SQL, init-file or schema command.
}
function Qa([string]$verb){
 $qaParameters=@{Action=$verb;JavaHome=$config.JavaHome}
 if($verb -in @('Start','Test')){
  if($verb -eq 'Start' -and $runtime.QaDirectory){throw 'QA directory is already registered. Inspect status/stop before creating another.'}
  $directory=Join-Path $env:TEMP ('LifeDiary-Managed-QA-'+[guid]::NewGuid().ToString('N'));$qaParameters.RunDirectory=$directory;$qaParameters.Maven=$config.Maven
  if($config.MavenRepo){$qaParameters.MavenRepo=$config.MavenRepo}
 }else{if(!$runtime.QaDirectory){throw 'No managed QA server.'};$qaParameters.RunDirectory=$runtime.QaDirectory}
 if($verb -eq 'Stop' -and !(Confirm-Stop 'QA Backend')){return}
 if($verb -eq 'Mail'){$qaParameters.Email=Read-Host 'Synthetic email (@example.test)';if($qaParameters.Email -notmatch '^[^@\s]+@example\.test$'){throw 'Synthetic mail only.'};$purpose=Read-Host 'VERIFY / VERIFY_RECOVERY / RESET';if($purpose -notin @('VERIFY','VERIFY_RECOVERY','RESET')){throw 'Invalid purpose'};$qaParameters.Purpose=$purpose}
 if($verb -in @('Start','Test')){
  Write-Host "QA ${verb}: preparing isolated environment and streaming build/server logs..."
  if($verb -eq 'Start'){$qaParameters.WebOrigin="https://localhost:$($config.WebPort)"}
  Invoke-Runner (Join-Path $PSScriptRoot 'P2-DomainServer.ps1') $qaParameters @((Join-Path $qaParameters.RunDirectory 'build.log'),(Join-Path $qaParameters.RunDirectory 'server.log'),(Join-Path $qaParameters.RunDirectory 'server-error.log'))
 }else{& (Join-Path $PSScriptRoot 'P2-DomainServer.ps1') @qaParameters}
 if($verb -eq 'Start'){$runtime.QaDirectory=$directory;Save-State}
 if($verb -eq 'Stop'){$runtime.LastQaDirectory=$runtime.QaDirectory;$runtime.Remove('QaDirectory');Save-State}
}
function Certificates([bool]$install){
 $directory=if($runtime.QaDirectory){$runtime.QaDirectory}else{$runtime.LastQaDirectory};if(!$directory){throw 'No QA certificate known.'}
 $path=Join-Path $directory 'tls.cer';$cert=New-Object Security.Cryptography.X509Certificates.X509Certificate2($path)
 if($cert.Subject -ne 'CN=localhost' -or $cert.Issuer -ne 'CN=localhost' -or ($cert.NotAfter-$cert.NotBefore).TotalDays -gt 8){throw 'Not an expected short-lived QA certificate.'}
 Write-Output "QA certificate thumbprint: $($cert.Thumbprint)"
 if((Read-Host 'Change CurrentUser trust for this exact QA certificate? Type YES') -cne 'YES'){return}
 if($install){Import-Certificate -FilePath $path -CertStoreLocation Cert:\CurrentUser\Root|Out-Null}else{$target='Cert:\CurrentUser\Root\'+$cert.Thumbprint;if(Test-Path $target){Remove-Item -LiteralPath $target}}
}
function Logs {
 $name=Read-Host 'Backend / Web / QaWeb / MySQL / QA';$mode=Read-Host 'recent / errors / live / folder'
 if($mode -eq 'folder'){if(Test-Path $stateRoot){Invoke-Item $stateRoot};return}
 if($name -eq 'MySQL'){
  if(!$config.MySqlLog){throw 'Set MySqlLog to the confirmed existing error-log path. No log/data discovery or SQL is performed.'};$path=$config.MySqlLog
 }elseif($name -eq 'QA'){
  $directory=$runtime.QaDirectory;if(!$directory){$directory=$runtime.LastQaDirectory};if(!$directory){throw 'No QA logs'};$path=Join-Path $directory $(if($mode -eq 'errors'){'server-error.log'}else{'server.log'})
 }else{
  $record=$runtime[$name];if(!$record){throw 'No manager log registered.'};$path=if($mode -eq 'errors'){$record.ErrorLog}else{$record.Log}
 }
 if($mode -eq 'live'){Get-Content -LiteralPath $path -Tail 80 -Wait}else{Get-Content -LiteralPath $path -Tail 80}
}
function Check {
 foreach($name in @('java','node','pnpm.cmd','git')){$c=Get-Command $name -ErrorAction SilentlyContinue;Write-Output "$name : $($c.Source)"}
 Write-Output 'Normal backend: blocked by existing isolated database boundary; no deployment approval.'
 Write-Output 'MySQL84 detected previously; validate mapping before enabling its controls. Legacy 3307 ZIP instance is not managed.'
 Write-Output 'QA ports are assigned by P2 launcher. Web requires external prepared directory and uses port 5173.'
}
. "$PSScriptRoot/LifeDiaryManage.Web.ps1"
if($Action -eq 'SelfTest'){
 foreach($path in @($PSCommandPath,(Join-Path $PSScriptRoot 'LifeDiaryManage.Web.ps1'))){
  $tokens=$null;$errors=$null;[void][Management.Automation.Language.Parser]::ParseFile($path,[ref]$tokens,[ref]$errors)
  if($errors.Count){throw ($errors|Out-String)}
 }
 if(Owned '__nonexistent'){throw 'Unexpected process ownership'}
 Write-Output 'MANAGER_SELF_TEST_PASS';return
}
if($Action -eq 'Status'){Load-Settings;Show-Summary;Status;return}
if($Action -eq 'Check'){Load-Settings;Check;return}
while($true){
 try {
  Load-Settings
  Write-Host "`n========== LifeDiary Manager =========="
  Show-Summary
  Write-Host "`n1. Normal services`n2. Status and logs`n3. Isolated QA`n4. Browser and settings`n0. Exit manager (leave services running)"
  $choice=(Read-Host 'Menu').Trim()
  Load-Settings
  switch($choice){
   '0'{return}
   '1'{
    Write-Host "`nb+ / b- / br  Backend start / stop / restart`nm+ / m- / mr  MySQL start / stop / restart`nw+ / w- / wr  Web start / stop / restart`nall+ / all- / allr  All normal services"
    $normal=(Read-Host 'Normal action').Trim();Load-Settings
    switch($normal){
     'b+'{Start-Backend}'b-'{Stop-Owned 'Backend'}'br'{Stop-Owned 'Backend';if(!(Owned 'Backend')){Start-Backend}}
     'm+'{MySql 'Start'}'m-'{MySql 'Stop'}'mr'{MySql 'Restart'}
     'w+'{Start-Web}'w-'{Stop-Owned 'Web'}'wr'{Stop-Owned 'Web';if(!(Owned 'Web')){Start-Web}}
     'all+'{Start-All}'all-'{Stop-Owned 'Web';Stop-Owned 'Backend';MySql 'Stop'}
     'allr'{if(!$config.BackendJar -or !$config.BackendConfigFile -or !$config.MySqlMappingConfirmed -or !$config.WebDirectory){throw 'Complete normal configuration first.'};Stop-Owned 'Web';Stop-Owned 'Backend';if((Owned 'Web') -or (Owned 'Backend')){throw 'Restart cancelled.'};if(!(MySql 'Restart')){throw 'MySQL restart cancelled.'};Start-Backend;Start-Web}
     default{Write-Warning 'Unknown normal service action.'}
    }
   }
   '2'{Write-Host "`ns  Detailed status`nl  View logs`nf  Open log folder";switch((Read-Host 'Action').Trim()){'s'{Status}'l'{Logs}'f'{if(Test-Path $stateRoot){Invoke-Item $stateRoot}}default{Write-Warning 'Unknown action.'}}}
   '3'{
    Write-Host "`nall+  Start QA Backend + Web (reuse running Backend)`nall-  Stop QA Web + Backend (confirmation required)`nb+ / b-  Backend start / stop`nwb       Prepare/build Web and save directory`nw+ / w-  Web start (auto-prepare) / stop`ns        QA status`nm        Synthetic email token`nc+ / c-  Trust / remove QA certificate`nt        Backend tests`nwt       Web tests"
    Invoke-QaMenu (Read-Host 'QA action')
   }
   '4'{
    Write-Host "`nb  Start/check normal Web, then open browser`nq  Start/check QA Web, then open browser`nc  Environment check`ne  Edit settings (save, then next action reloads)`nr  Reload settings now"
    $other=(Read-Host 'Action').Trim();Load-Settings
    switch($other){
     'b'{Open-Web}'q'{Open-Web -QaMode}'c'{Check}'r'{Write-Host 'Settings reloaded.'}
     'e'{if(!(Test-Path $configPath)){Save-Settings};Start-Process notepad.exe -ArgumentList ('"'+$configPath+'"');Write-Host 'Save edits. Settings reload automatically before the next action; restart is unnecessary.'}
     default{Write-Warning 'Unknown action.'}
    }
   }
   default{Write-Warning 'Unknown menu selection.'}
  }
 }catch{Write-Warning $_.Exception.Message}
}




