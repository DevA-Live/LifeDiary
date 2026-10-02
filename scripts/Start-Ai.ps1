$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$exe = Join-Path $root '.tools/ollama/ollama.exe'
if (!(Test-Path -LiteralPath $exe)) { throw 'Local Ollama is missing. See docs/MILESTONE-2-3.md.' }
$env:OLLAMA_HOST = '127.0.0.1:11434'
$env:OLLAMA_NO_CLOUD = '1'
$env:OLLAMA_MODELS = Join-Path $root '.tools/ollama-models'
$env:OLLAMA_CONTEXT_LENGTH = '8192'
if (!(Get-NetTCPConnection -LocalPort 11434 -State Listen -ErrorAction SilentlyContinue)) {
    $process = Start-Process $exe -ArgumentList 'serve' -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $root '.tools/ai.log') -RedirectStandardError (Join-Path $root '.tools/ai-error.log')
    Set-Content (Join-Path $root '.tools/ai.pid') $process.Id
}
Write-Output 'Local AI: http://127.0.0.1:11434 (cloud disabled; no paid API).'

