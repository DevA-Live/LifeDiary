[CmdletBinding()]
param(
    [ValidateSet('Test','Start','Status','Smoke','Stop','Mail')][string]$Action='Status',
    [string]$RunDirectory,
    [string]$WebOrigin='https://localhost:5173',
    [string]$Maven='mvn.cmd',
    [string]$MavenRepo,
    [string]$JavaHome=$env:JAVA_HOME,
    [ValidateRange(0,65535)][int]$Port=0,
    [switch]$Offline,
    [string]$Email,
    [ValidateSet('VERIFY','VERIFY_RECOVERY','RESET')][string]$Purpose='VERIFY_RECOVERY'
)
$ErrorActionPreference='Stop'
$originUri=[Uri]$WebOrigin
if (!$originUri.IsAbsoluteUri -or $originUri.Scheme -ne 'https' -or $originUri.Host -notin @('localhost','127.0.0.1') -or $originUri.UserInfo -or $originUri.Query -or $originUri.Fragment -or $WebOrigin.EndsWith('/') -or $originUri.AbsolutePath -ne '/') { throw 'WebOrigin must be an exact loopback HTTPS origin, without trailing slash.' }
if (!$JavaHome) { throw 'JavaHome (JDK 21) is required.' }
$java=Join-Path $JavaHome 'bin/java.exe'
if (!(Test-Path -LiteralPath $java)) { throw 'JDK java.exe not found.' }
$env:JAVA_HOME=$JavaHome
$source=Split-Path -Parent $PSScriptRoot
$utf8=[System.Text.UTF8Encoding]::new($false)

if ($Action -in @('Test','Start')) {
    if (!$RunDirectory) { $RunDirectory=Join-Path $env:TEMP ('LifeDiary-P2-'+[guid]::NewGuid().ToString('N')) }
    $RunDirectory=[IO.Path]::GetFullPath($RunDirectory)
    if ($RunDirectory -match '(?i)OneDrive' -or $RunDirectory.StartsWith($source,[StringComparison]::OrdinalIgnoreCase)) { throw 'Use a fresh directory outside OneDrive and the project.' }
    if (Test-Path -LiteralPath $RunDirectory) { throw 'Build/run directory must be new; existing directories are never overwritten.' }
    New-Item -ItemType Directory -Path $RunDirectory | Out-Null
    # This directory contains synthetic QA secrets. Only this Windows user inherits access.
    $identity=[Security.Principal.WindowsIdentity]::GetCurrent()
    $acl=[Security.AccessControl.DirectorySecurity]::new()
    $acl.SetAccessRuleProtection($true,$false)
    $acl.SetOwner($identity.User)
    $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($identity.User,'FullControl','ContainerInherit,ObjectInherit','None','Allow'))
    Set-Acl -LiteralPath $RunDirectory -AclObject $acl
    Copy-Item -LiteralPath (Join-Path $source 'backend/pom.xml') -Destination $RunDirectory
    Copy-Item -LiteralPath (Join-Path $source 'backend/src') -Destination $RunDirectory -Recurse
    $arguments=@('-f',(Join-Path $RunDirectory 'pom.xml'),'test','dependency:build-classpath','-Dmdep.includeScope=test','-Dmdep.outputFile=classpath.txt','-q')
    if ($MavenRepo) { $arguments+="-Dmaven.repo.local=$MavenRepo" }
    if ($Offline) { $arguments+='-o' }
    $ErrorActionPreference = "Continue"
    try {
    & $Maven @arguments *> (Join-Path $RunDirectory 'build.log')
    } finally {
        $ErrorActionPreference = "Stop"
    }
    if ($LASTEXITCODE -ne 0) { throw "Maven failed. See $RunDirectory/build.log" }
    Write-Output "RUN_DIRECTORY=$RunDirectory"
    if ($Action -eq 'Test') { Write-Output 'QA_TESTS_PASSED'; return }

    $rng=[Security.Cryptography.RandomNumberGenerator]::Create()
    function New-QaSecret {
        $bytes=New-Object byte[] 32
        $rng.GetBytes($bytes)
        return ([BitConverter]::ToString($bytes)).Replace('-','').ToLowerInvariant()
    }
    $password=New-QaSecret
    $control=New-QaSecret
    $instance=[guid]::NewGuid().ToString('N')
    [IO.File]::WriteAllText((Join-Path $RunDirectory 'control.properties'),"storePassword=$password`ncontrolKey=$control`ninstance=$instance`nport=$Port`nwebOrigin=$WebOrigin`n",$utf8)
    $env:P2_STORE_PASSWORD=$password
    try {
    $ErrorActionPreference = "Continue"
    try {
        & (Join-Path $JavaHome 'bin/keytool.exe') -genkeypair -alias qa -keyalg RSA -keysize 2048 -validity 7 -storetype PKCS12 -keystore (Join-Path $RunDirectory 'tls.p12') -storepass:env P2_STORE_PASSWORD -dname 'CN=localhost' -ext 'SAN=dns:localhost,ip:127.0.0.1,ip:10.0.2.2' -ext 'BC=ca:true' -noprompt *> (Join-Path $RunDirectory 'certificate.log')
    } finally {
        $ErrorActionPreference = "Stop"
    }
        if ($LASTEXITCODE -ne 0) { throw 'QA certificate creation failed.' }
    $ErrorActionPreference = "Continue"
    try {
        & (Join-Path $JavaHome 'bin/keytool.exe') -exportcert -alias qa -keystore (Join-Path $RunDirectory 'tls.p12') -storepass:env P2_STORE_PASSWORD -file (Join-Path $RunDirectory 'tls.cer') >> (Join-Path $RunDirectory 'certificate.log') 2>&1
    } finally {
        $ErrorActionPreference = "Stop"
    }
        if ($LASTEXITCODE -ne 0) { throw 'QA certificate export failed.' }
    $ErrorActionPreference = "Continue"
    try {
        & (Join-Path $JavaHome 'bin/keytool.exe') -exportcert -rfc -alias qa -keystore (Join-Path $RunDirectory 'tls.p12') -storepass:env P2_STORE_PASSWORD -file (Join-Path $RunDirectory 'tls.pem') >> (Join-Path $RunDirectory 'certificate.log') 2>&1
    } finally {
        $ErrorActionPreference = "Stop"
    }
        if ($LASTEXITCODE -ne 0) { throw 'QA PEM certificate export failed.' }
    } finally { Remove-Item Env:P2_STORE_PASSWORD; $rng.Dispose() }
}

if (!$RunDirectory) { throw 'Pass the exact RUN_DIRECTORY printed by Start.' }
$RunDirectory=[IO.Path]::GetFullPath($RunDirectory)
$dependencies=(Get-Content -LiteralPath (Join-Path $RunDirectory 'classpath.txt') -Raw).Trim()
$classpath="$(Join-Path $RunDirectory 'target/test-classes');$(Join-Path $RunDirectory 'target/classes');$dependencies"
if ($Action -eq 'Start') {
    $argumentFile=Join-Path $RunDirectory 'server.args'
    $lines=@('-cp',('"'+$classpath.Replace('\','/')+'"'),'com.lifediary.auth.IsolatedDomainServer',('"'+$RunDirectory.Replace('\','/')+'"'))
    [IO.File]::WriteAllLines($argumentFile,$lines,$utf8)
    $process=Start-Process -FilePath $java -ArgumentList ('@"'+$argumentFile+'"') -WorkingDirectory $RunDirectory -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $RunDirectory 'server.log') -RedirectStandardError (Join-Path $RunDirectory 'server-error.log')
    $ready=$false
    for ($i=0;$i -lt 120;$i++) {
        if ($process.HasExited) { throw "QA process exited. See $RunDirectory/server.log and server-error.log" }
        if (Test-Path -LiteralPath (Join-Path $RunDirectory 'runtime.json')) { $ready=$true;break }
        Start-Sleep -Milliseconds 250
    }
    if (!$ready) {
        # This is the process object created above, never an arbitrary saved PID.
        if (!$process.HasExited) { $process.Kill(); $process.WaitForExit() }
        throw 'QA startup timed out; its newly created process was stopped.'
    }
    & $java -cp $classpath com.lifediary.auth.IsolatedDomainControl $RunDirectory status
} elseif ($Action -eq 'Mail') {
    if (!$Email -or !$Email.EndsWith('@example.test')) { throw 'Use synthetic @example.test email only.' }
    & $java -cp $classpath com.lifediary.auth.IsolatedDomainControl $RunDirectory mail $Email $Purpose
} else {
    & $java -cp $classpath com.lifediary.auth.IsolatedDomainControl $RunDirectory $Action.ToLowerInvariant()
}
if ($LASTEXITCODE -ne 0) { throw "QA $Action failed; no unrelated process was stopped." }

