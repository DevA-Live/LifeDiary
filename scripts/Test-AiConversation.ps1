$ErrorActionPreference = 'Stop'
$headers = @{ 'X-Client-Id' = [guid]::NewGuid().ToString() }
$conversation = $null
$today = [TimeZoneInfo]::ConvertTimeBySystemTimeZoneId([datetime]::UtcNow, 'Korea Standard Time').Date
$sunday = $today.AddDays(7 - (([int]$today.DayOfWeek + 6) % 7) - 1).ToString('yyyy-MM-dd')
foreach ($message in @('형이랑 테니스를 쳤는데 랠리가 길게 이어져서 재밌었어.', '다음 일정은 이번주 일요일 16-18시가 될거같아!', '그 테니스 일정을 이번주 일요일 16-18시로 추가해줘. 알림은 꺼줘.')) {
    $body = @{context=@{type='GENERAL';date=$today.ToString('yyyy-MM-dd');zoneId='Asia/Seoul'};message=$message;conversationId=$conversation} | ConvertTo-Json -Depth 8
    $response = Invoke-RestMethod 'http://127.0.0.1:8080/api/ai/chat' -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body)) -TimeoutSec 180
    $conversation = $response.conversation.id
    Write-Output $response.messages[-1].content
    if ($message -notmatch '추가해줘' -and @($response.proposals).Count -ne 0) { throw 'Conversation unexpectedly produced a schedule proposal.' }
}
$pending = @($response.proposals | Where-Object state -eq 'PENDING')
if ($pending.Count -ne 1 -or $pending[0].action -ne 'CREATE') { throw 'Missing create proposal.' }
$proposed = $pending[0].inputJson | ConvertFrom-Json
if (([datetime]$proposed.date).ToString('yyyy-MM-dd') -ne $sunday -or ([DateTimeOffset]$proposed.startAt).UtcDateTime.Hour -ne 7 -or ([DateTimeOffset]$proposed.endAt).UtcDateTime.Hour -ne 9 -or $proposed.notificationEnabled) { throw 'Incorrect Sunday, time range or notification setting.' }
$events = Invoke-RestMethod 'http://127.0.0.1:8080/api/schedules' -Headers $headers
if (@($events).Count -ne 0) { throw 'Schedule changed without approval.' }
Write-Output "PASS: conversation, explicit create proposal for $sunday 16:00-18:00 KST, no unapproved writes."
