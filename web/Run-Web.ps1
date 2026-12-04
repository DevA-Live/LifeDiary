[CmdletBinding()]
param([ValidateSet('Build','Dev','Smoke')][string]$Action='Build',[string]$QaRunDirectory,[string]$RunDirectory,[switch]$SkipTests)
$ErrorActionPreference='Stop'
$source=$PSScriptRoot
if(!$RunDirectory){$RunDirectory=Join-Path $env:TEMP ('LifeDiary-Web-'+[guid]::NewGuid().ToString('N'))}
$RunDirectory=[IO.Path]::GetFullPath($RunDirectory)
if($RunDirectory -match '(?i)OneDrive' -or $RunDirectory.StartsWith($source,[StringComparison]::OrdinalIgnoreCase)){throw 'Use a fresh directory outside OneDrive and this project.'}
if(Test-Path -LiteralPath $RunDirectory){throw 'Run directory must be new; existing files are never replaced.'}
New-Item -ItemType Directory -Path $RunDirectory | Out-Null
foreach($name in @('package.json','pnpm-lock.yaml','index.html','tsconfig.json','vite.config.ts','proxy-smoke.mjs','src')){Copy-Item -LiteralPath (Join-Path $source $name) -Destination $RunDirectory -Recurse}
Set-Content -LiteralPath (Join-Path $RunDirectory 'pnpm-workspace.yaml') -Value "allowBuilds:`n  esbuild@0.25.12: true" -Encoding ASCII
Push-Location $RunDirectory
try {
  Write-Host '[1/3] Installing Web dependencies...'
  & pnpm.cmd install --frozen-lockfile
  if($LASTEXITCODE -ne 0){throw 'Dependency install failed.'}
  if(!$SkipTests){
    Write-Host '[2/3] Running Web tests...'
    & pnpm.cmd test
    if($LASTEXITCODE -ne 0){throw 'Web tests failed.'}
  }else{Write-Host '[2/3] Preparation only: product tests not requested.'}
  Write-Host '[3/3] Building Web...'
  & pnpm.cmd build
  if($LASTEXITCODE -ne 0){throw 'Web build failed.'}
  Write-Output "WEB_RUN_DIRECTORY=$RunDirectory"
  if($Action -in @('Dev','Smoke')){
    $previous=$env:LD_QA_RUN_DIRECTORY
    try {
      if($QaRunDirectory){$env:LD_QA_RUN_DIRECTORY=[IO.Path]::GetFullPath($QaRunDirectory)}else{Remove-Item Env:LD_QA_RUN_DIRECTORY -ErrorAction SilentlyContinue}
      if($Action -eq 'Smoke'){if(!$QaRunDirectory){throw 'Smoke requires QaRunDirectory.'}; & node proxy-smoke.mjs}else{& pnpm.cmd dev}
      if($LASTEXITCODE -ne 0){throw 'Web command failed.'}
    }finally{if($null -eq $previous){Remove-Item Env:LD_QA_RUN_DIRECTORY -ErrorAction SilentlyContinue}else{$env:LD_QA_RUN_DIRECTORY=$previous}}
  }
}finally{Pop-Location}



