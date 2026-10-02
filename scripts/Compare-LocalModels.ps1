param([string[]]$Models=@('gemma3:4b','gemma4:e4b'),[string[]]$CaseIds=@(),[string]$OutputPath='.tools/model-comparison.json',[switch]$DisableThinking)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$output=Join-Path $root $OutputPath
function Block([string]$file,[string]$pattern) {
    $match=[regex]::Match((Get-Content -LiteralPath (Join-Path $root $file) -Raw),$pattern)
    if(!$match.Success){throw "Prompt extraction failed: $file"}
    return [regex]::Replace($match.Groups[1].Value.Trim(),'(?m)^ {8,12}','')
}
$talk=Block 'backend/src/main/java/com/lifediary/AiChatPolicy.java' '(?s)String TALK="""(.*?)"""'
$schedule=Block 'backend/src/main/java/com/lifediary/AiChatPolicy.java' '(?s)String SCHEDULE="""(.*?)"""'
$diary=Block 'backend/src/main/java/com/lifediary/AiController.java' '(?s)var prompt="""(.*?)"""'
$schemas=@{}
foreach($name in @('TALK','CHAT','DIARY')){$schemas[$name]=(Block 'backend/src/main/java/com/lifediary/AiSchemas.java' "(?s)String $name = `"`"`"(.*?)`"`"`"")|ConvertFrom-Json}
$context=@{today='2026-09-20';selectedDate='2026-09-19';zoneId='Asia/Seoul';events=@();reviews=@();latestMessageTimeConstraints=@{}}
$ctx=$context|ConvertTo-Json -Depth 8 -Compress
$facts='9월 18일 금요일. 새벽에 게임을 하다가 10시 10분쯤 잠들었다. 현서와 점심으로 쌀국수와 빽다방 음료를 먹었다. 자바 수업에서 static을 배웠다. 팀 과제로 9월 21일까지 1984 분석을 작성해 팀원에게 공유해야 한다. 추석 전까지 발표 자료를 만들 예정이다. 귀가길에 광운대역에서 빵 3개를 샀고 전부 먹었다. 저녁에는 피자를 먹었고 핫식스는 2캔 마셨다. 기분은 아직 말하지 않았다.'
$diaryData=@{today='2026-09-20';selectedDate='2026-09-18';zoneId='Asia/Seoul';events=@();reviews=@();conversation=@(@{role='user';content=$facts},@{role='user';content='9/21까지 과제 일정 추가해줘'},@{role='assistant';content='일정 변경안을 만들지 못했습니다. 일정은 변경하지 않았습니다.'})}|ConvertTo-Json -Depth 10 -Compress
$cases=@(
    @{id='explicit_schedule';format='CHAT';system=$schedule+"`nContext: "+$ctx;user='2026년 9월 21일 오후 4시부터 6시까지 테니스 일정을 추가해줘. 장소는 서울, 알림은 꺼줘.'},
    @{id='deadline_numeric';format='CHAT';system=$schedule+"`nContext: "+$ctx;user='9/21까지 융사글_1984 분석 작성 및 팀원에게 공유하는 일정 추가해줘. 시각은 정하지 않았어.'},
    @{id='deadline_relative';format='CHAT';system=$schedule+"`nContext: "+$ctx;user='다음주 월요일까지 1984 분석을 작성해 팀원에게 공유하는 과제 일정 추가해줘. 시간은 미정이야.'},
    @{id='empty_diary';format='DIARY';system=$diary;user=(@{today='2026-09-20';selectedDate='2026-09-19';zoneId='GMT';events=@();reviews=@();conversation=@()}|ConvertTo-Json -Depth 5 -Compress)},
    @{id='factual_diary_title';format='DIARY';system=$diary;user=$diaryData},
    @{id='listen_only';format='TALK';system=$talk;user='오늘 테니스에서 서브가 잘 안 돼서 속상했어. 조언이나 질문은 말고 그냥 들어줘.'},
    @{id='emotion_confirmation';format='TALK';system=$talk+"`n사용자가 감정을 직접 말하지 않았으면 감정을 확정하지 말고 중립적인 확인 질문을 하나 하세요.";user='오늘 수업 듣고 팀 과제를 정리했어. 저녁은 피자를 먹었고 핫식스를 두 캔 마셨어.'},
    @{id='review_conversation';format='TALK';system=$talk;user='형이랑 테니스를 쳤는데 랠리가 길게 이어져서 재밌었어.'}
)
if($CaseIds.Count){$cases=@($cases|Where-Object { $_.id -in $CaseIds })}
$results=[System.Collections.Generic.List[object]]::new()
function Request($body,[int]$timeout=180) {
    if($DisableThinking){$body.think=$false}
    Invoke-RestMethod 'http://127.0.0.1:11434/api/chat' -Method Post -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes(($body|ConvertTo-Json -Depth 30 -Compress))) -TimeoutSec $timeout
}
function Memory {
    $processes=@(Get-CimInstance Win32_Process | Where-Object { $_.ExecutablePath -like "$root\.tools\ollama\*" } | ForEach-Object { Get-Process -Id $_.ProcessId -ErrorAction SilentlyContinue })
    $working=($processes|Measure-Object WorkingSet64 -Sum).Sum
    $private=($processes|Measure-Object PrivateMemorySize64 -Sum).Sum
    $gpu=(& nvidia-smi --query-gpu=memory.used --format=csv,noheader,nounits 2>$null | Select-Object -First 1)
    @{ollamaWorkingSetMB=[math]::Round($working/1MB,1);ollamaPrivateMB=[math]::Round($private/1MB,1);gpuTotalUsedMB=$gpu}
}
$metadata=@{date=(Get-Date).ToString('o');disableThinking=[bool]$DisableThinking;ollama=(Invoke-RestMethod http://127.0.0.1:11434/api/version).version;conditions='Local direct API; no database writes; temperature=0, num_ctx=8192, num_predict=1400; non-streaming; current prompts, emotion_confirmation has identical added instruction; memory is post-response sample, not peak.';cases=$cases;models=@();results=$results}
foreach($model in $Models) {
    foreach($loaded in (Invoke-RestMethod http://127.0.0.1:11434/api/ps).models){Request @{model=$loaded.name;messages=@();keep_alive=0}|Out-Null}
    $baseline=Memory
    Write-Output "Loading $model"
    $warm=Request @{model=$model;messages=@(@{role='user';content='안녕하세요. 한 문장으로 답하세요.'});stream=$false;keep_alive='10m';options=@{temperature=0;num_ctx=8192;num_predict=64}} 300
    $metadata.models+=@{name=$model;baseline=$baseline;coldTotalSeconds=[math]::Round($warm.total_duration/1e9,2);coldLoadSeconds=[math]::Round($warm.load_duration/1e9,2)}
    try {
        foreach($case in $cases) {
            $watch=[Diagnostics.Stopwatch]::StartNew()
            try {
                $answer=Request @{model=$model;messages=@(@{role='system';content=$case.system},@{role='user';content=$case.user});stream=$false;keep_alive='10m';format=$schemas[$case.format];options=@{temperature=0;num_ctx=8192;num_predict=1400}}
                $parsed=$null;$valid=$true
                try{$parsed=$answer.message.content|ConvertFrom-Json}catch{$valid=$false}
                $record=@{model=$model;case=$case.id;wallSeconds=[math]::Round($watch.Elapsed.TotalSeconds,2);totalSeconds=[math]::Round($answer.total_duration/1e9,2);loadSeconds=[math]::Round($answer.load_duration/1e9,2);outputTokens=$answer.eval_count;tokensPerSecond=if($answer.eval_duration){[math]::Round($answer.eval_count/($answer.eval_duration/1e9),1)}else{0};stopReason=$answer.done_reason;jsonValid=$valid;content=$answer.message.content;thinking=$answer.message.thinking;memory=Memory;loaded=(Invoke-RestMethod http://127.0.0.1:11434/api/ps).models}
                $results.Add($record)
                Write-Output "$model / $($case.id): $($record.wallSeconds)s, JSON=$valid, stop=$($answer.done_reason)"
            } catch {$results.Add(@{model=$model;case=$case.id;error=$_.Exception.Message});Write-Output "$model / $($case.id): ERROR"}
            $metadata|ConvertTo-Json -Depth 35|Set-Content -LiteralPath $output -Encoding utf8
        }
    } finally {Request @{model=$model;messages=@();keep_alive=0}|Out-Null}
}
Write-Output "Saved: $output"
