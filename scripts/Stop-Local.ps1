$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$jarPath = [IO.Path]::GetFullPath((Join-Path $root 'backend/target/backend-0.1.0-SNAPSHOT.jar'))
# Some Java launchers spawn a child process, so the saved launcher PID is insufficient.
$servers = Get-CimInstance Win32_Process -Filter "Name = 'java.exe'" | Where-Object {
    $_.CommandLine -and $_.CommandLine.Replace('/', '\').Contains($jarPath)
}
foreach ($server in $servers) {
    Stop-Process -Id $server.ProcessId -ErrorAction SilentlyContinue
    Wait-Process -Id $server.ProcessId -Timeout 15 -ErrorAction SilentlyContinue
}
$mysql = Join-Path $root '.tools/mysql-8.4.11-winx64/bin/mysqladmin.exe'
$portFile = Join-Path $root '.tools/mysql.port'
$databasePort = if(Test-Path $portFile) { [int](Get-Content $portFile) } else { 3307 }
if (!(Get-NetTCPConnection -LocalPort $databasePort -State Listen -ErrorAction SilentlyContinue)) { Write-Output 'Local services stopped.'; return }
$config = Join-Path $root '.tools/mysql-stop.cnf'
try {
    $line = Get-Content (Join-Path $root '.env') | Where-Object { $_.StartsWith('MYSQL_ROOT_PASSWORD=') }
    $password = $line.Substring('MYSQL_ROOT_PASSWORD='.Length)
    Set-Content $config "[client]`nuser=root`npassword=$password`nhost=127.0.0.1" -Encoding ascii
    & $mysql "--defaults-extra-file=$config" "--port=$databasePort" shutdown
    if ($LASTEXITCODE -ne 0) { throw 'MySQL shutdown failed.' }
} finally {
    if (Test-Path $config) { Remove-Item -LiteralPath $config }
}
