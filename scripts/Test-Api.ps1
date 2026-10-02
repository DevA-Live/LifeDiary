$ErrorActionPreference = 'Stop'
$url = 'http://127.0.0.1:8080/api/schedules'
$headers = @{ 'X-Client-Id' = [guid]::NewGuid().ToString() }
$other = @{ 'X-Client-Id' = [guid]::NewGuid().ToString() }
$inputData = @{ title = 'Smoke test'; startAt = '2026-09-12T09:00:00Z'; endAt = '2026-09-12T10:00:00Z' }
$created = Invoke-RestMethod $url -Method Post -Headers $headers -ContentType 'application/json' -Body ($inputData | ConvertTo-Json)
try {
    $items = @(Invoke-RestMethod $url -Headers $headers)
    if ($items.Count -ne 1 -or $items[0].id -ne $created.id) { throw 'Create/list failed' }
    $hidden = Invoke-WebRequest $url -Headers $other
    if ($hidden.Content.Trim() -ne '[]') { throw 'Client isolation failed' }
    $inputData.title = 'Updated smoke test'
    $updated = Invoke-RestMethod "$url/$($created.id)" -Method Put -Headers $headers -ContentType 'application/json' -Body ($inputData | ConvertTo-Json)
    if ($updated.title -ne $inputData.title) { throw 'Update failed' }
} finally {
    Invoke-RestMethod "$url/$($created.id)" -Method Delete -Headers $headers | Out-Null
}
if ((Invoke-WebRequest $url -Headers $headers).Content.Trim() -ne '[]') { throw 'Delete failed' }
Write-Output 'PASS: create, list, client isolation, update, delete against running MySQL-backed API.'
