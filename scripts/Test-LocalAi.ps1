$ErrorActionPreference = 'Stop'
$headers = @{ 'X-Client-Id' = [guid]::NewGuid().ToString() }
$base = 'http://127.0.0.1:8080/api'
function Request-Json([string]$path,[string]$method='GET',$data=$null) {
    $requestOptions = @{Uri="$base$path";Method=$method;Headers=$headers;TimeoutSec=180}
    if($null -ne $data) { $requestOptions.ContentType='application/json; charset=utf-8';$requestOptions.Body=[Text.Encoding]::UTF8.GetBytes(($data | ConvertTo-Json -Depth 12)) }
    $result = Invoke-RestMethod @requestOptions
    return $result
}
$ctx=@{type='CALENDAR';date='2026-09-16';zoneId='Asia/Seoul'}
try {
    $chat=Request-Json '/ai/chat' 'POST' @{context=$ctx;message='2026년 9월 17일 오후 3시부터 4시까지 테니스 일정을 추가해줘. 카테고리는 운동, 장소는 서울, 알림은 꺼줘.'}
    if(@($chat.proposals).Count -ne 1){throw 'AI did not return one validated proposal.'}
    $proposal=$chat.proposals[0]
    if($proposal.action -ne 'CREATE'){throw 'Wrong proposal action.'}
    $proposedInput=$proposal.inputJson | ConvertFrom-Json
    Write-Output ("Test proposal: " + ($proposedInput | Select-Object title,date,startAt,endAt | ConvertTo-Json -Compress))
    if(([datetime]$proposedInput.date).ToString('yyyy-MM-dd') -ne '2026-09-17' -or ([DateTimeOffset]$proposedInput.startAt).UtcDateTime.Hour -ne 6){throw 'AI date/time conversion failed.'}
    if(@(Request-Json '/schedules').Count -ne 0){throw 'AI modified DB before approval.'}
    Request-Json "/ai/proposals/$($proposal.id)/confirm" 'POST' @{confirmed=$true} | Out-Null
    Request-Json "/ai/proposals/$($proposal.id)/confirm" 'POST' @{confirmed=$true} | Out-Null
    $items=@(Request-Json '/schedules')
    if($items.Count -ne 1){throw 'Confirmation was not idempotent.'}
    Write-Output 'PASS: real local AI calendar proposal, timezone conversion, explicit confirmation, no duplicate.'
} finally {
    foreach($item in @(Request-Json '/schedules')) {if($null -ne $item.id){Request-Json "/schedules/$($item.id)" 'DELETE' | Out-Null}}
}
