param([int]$DatabasePort = 3307)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$mysql = Join-Path $root '.tools/mysql-8.4.11-winx64/bin'
$data = Join-Path $root '.tools/mysql-data'
$envFile = Join-Path $root '.env'
if (!(Test-Path "$mysql/mysqld.exe")) { throw 'Install MySQL 8.4.11 ZIP under .tools first (see README).' }
if (!(Test-Path $envFile)) {
    $dbPassword = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
    $rootPassword = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
    Set-Content $envFile "DB_PASSWORD=$dbPassword`nMYSQL_ROOT_PASSWORD=$rootPassword" -Encoding ascii
}
foreach ($line in Get-Content $envFile) {
    if ($line -match '^(DB_PASSWORD|MYSQL_ROOT_PASSWORD)=(.+)$') { Set-Item "Env:$($matches[1])" $matches[2] }
}
if (!(Test-Path $data)) {
    & "$mysql/mysqld.exe" --initialize-insecure "--datadir=$data" --console
    if ($LASTEXITCODE -ne 0) { throw 'MySQL initialization failed.' }
    $sql = Join-Path $root '.tools/init.sql'
    @"
ALTER USER 'root'@'localhost' IDENTIFIED BY '$env:MYSQL_ROOT_PASSWORD';
CREATE DATABASE IF NOT EXISTS lifediary CHARACTER SET utf8mb4;
CREATE USER IF NOT EXISTS 'lifediary'@'localhost' IDENTIFIED BY '$env:DB_PASSWORD';
GRANT ALL PRIVILEGES ON lifediary.* TO 'lifediary'@'localhost';
"@ | Set-Content $sql -Encoding ascii
}
$env:DB_URL = "jdbc:mysql://127.0.0.1:${DatabasePort}/lifediary?connectionTimeZone=UTC"
Set-Content (Join-Path $root '.tools/mysql.port') $DatabasePort
$listener = Get-NetTCPConnection -LocalPort $DatabasePort -State Listen -ErrorAction SilentlyContinue
if (!$listener) {
    $arguments = @("--datadir=`"$data`"", '--bind-address=127.0.0.1', "--port=$DatabasePort", '--mysqlx=OFF')
    $sql = Join-Path $root '.tools/init.sql'
    if (Test-Path $sql) { $arguments += "--init-file=`"$sql`"" }
    $dbProcess = Start-Process "$mysql/mysqld.exe" -ArgumentList $arguments -WindowStyle Hidden -PassThru
    Set-Content (Join-Path $root '.tools/mysql.pid') $dbProcess.Id
}
$ready = $false
for ($attempt = 0; $attempt -lt 30; $attempt++) {
    & "$mysql/mysqladmin.exe" --host=127.0.0.1 "--port=$DatabasePort" ping --silent 2>$null
    if ($LASTEXITCODE -eq 0) { $ready = $true; break }
    Start-Sleep -Seconds 1
}
if (!$ready) { throw 'MySQL did not become ready. Check .tools/mysql-data/*.err.' }
$sql = Join-Path $root '.tools/init.sql'
if (Test-Path $sql) { Remove-Item -LiteralPath $sql }
$jar = Join-Path $root 'backend/target/backend-0.1.0-SNAPSHOT.jar'
if (!(Test-Path $jar)) { throw 'Build backend first: backend\mvnw.cmd package' }
if (Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue) { throw 'Port 8080 is already in use.' }
$java = if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME/bin/java.exe")) { "$env:JAVA_HOME/bin/java.exe" } else { (Get-Command java).Source }
$server = Start-Process $java -ArgumentList @('-jar', "`"$jar`"") -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $root '.tools/backend.log') -RedirectStandardError (Join-Path $root '.tools/backend-error.log')
Set-Content (Join-Path $root '.tools/backend.pid') $server.Id
Write-Output "MySQL started on 127.0.0.1:$DatabasePort; backend starting on 127.0.0.1:8080. Logs: .tools/backend.log"
