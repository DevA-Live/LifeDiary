# Web 기존 도메인 연동 결과

검증일: 2026-12-04 (Asia/Seoul). 대상: LifeDiary-github / feature/w1-auth.

## 실제 연결 범위

| 화면 | 사용 API (/api/v2 기준) | 구현된 기능 | 제한 |
| --- | --- | --- | --- |
| Dashboard | /sync/pull, /schedules, /diaries, /routines | 오늘/향후 7일 일정, 최근 일기, 루틴 등록 수 및 적용 기간 현황 | Calendar의 미전송 변경은 서버 요약에 포함하지 않음 |
| Calendar | 기존 /sync/push·pull, /schedules | 기존 월간·주간·날짜 선택과 UUID 일정 생성/조회/수정/삭제 유지. 루틴/AI가 만든 기존 API 회차도 같은 달력에서 조회 | 새 일정은 시간 미정. 기존 TIMED/ALL_DAY 기록의 제목·메모 수정 시 시간 정보를 유지. 기존 숫자 ID 일정은 조회 전용 |
| Timetable | /routines, /schedules | 월~일 주간 표, 기준 주 선택, 적용 기간·시간대 표시, 루틴 등록/수정/삭제 | 하나의 루틴은 선택한 요일에 같은 시간. 요일별 다른 시간 슬롯은 별도 계약 구현 필요 |
| Diary | /diaries?q=, /diaries/{date} | 조회/검색/작성/수정/삭제, 직접 선택한 기분, AI 생성 여부 유지, 기존 일기 비교 | 날짜당 1개. 서버 revision·초안 이력 없음 |
| AI Assistant | /ai/chat, /ai/conversations, /ai/conversations/{id}, /ai/diary-draft, /ai/proposals/{id}/confirm | 대화/이력, 근거 사용 동의, 초안 편집·명시적 저장, 일정 제안 승인/거절 | QA 합성 AI. 실제 모델 품질은 검증하지 않음. 기존 일정·후기·같은 날짜 대화를 사용하며 UUID 일정은 자동 참조하지 않음 |
| Routine | /routines, /routines/{id}, /schedules | CRUD, 요일·기간·시간대·자정 넘김, 생성된 회차 수/완료/취소 현황 | 회차별 완료 상태 변경 UI, Web 푸시 알림 미연동 |

## 데이터 보호와 호환성

- 기존 UUID 일정 저장소의 revision, operationId, tombstone, 계정별 outbox는 그대로 사용한다. 별도 일정 입력 시스템이나 자동 데이터 이전을 만들지 않았다.
- 기존 숫자 ID 회차를 legacy: 접두사로 화면에서만 구분한다. UUID 기록으로 복제하거나 자동 이전하지 않는다. 두 서버 저장소를 하나의 저장소로 통합한 것은 아니다.
- 모든 신규 요청은 현재 인증 계정을 재확인하고 기존 쿠키/CSRF 통신과 인증 직렬화 절차를 사용한다. 서버의 인증 principal 기반 소유권 검사를 재사용한다. 클라이언트 입력으로 소유자를 지정하지 않는다.
- 기존 일기·루틴 API에는 멱등성 영수증이 없으므로 실패한 쓰기를 자동 재전송하지 않는다. 네트워크 오류 뒤에는 목록을 확인한 후 사용자가 재시도해야 한다.
- 일기 저장 전 서버 사본을 재조회한다. 기준 사본이 수정되거나 삭제됐으면 쓰기를 막고 현재 입력을 유지한다. 동일 날짜 기존 일기는 비교 후 명시적으로 동의해야 교체할 수 있다.
- 이 재조회와 PUT/DELETE는 원자적 연산이 아니다. 조회와 쓰기 사이의 다른 기기 수정/삭제를 완전히 막지 못한다. 일기·루틴의 revision 및 조건부 쓰기는 미구현이다.
- AI 초안 생성 자체는 일기를 저장하지 않는다. 기분은 자동 확정하지 않는다. 새 메시지가 기존 초안을 버리지 않으며, 다른 대화/새 초안으로 전환할 때 확인한다.
- 저장되지 않은 일기/AI 초안은 컴포넌트 메모리에만 있다. 페이지 새로고침·다른 메뉴 이동·로그아웃 후 복원되지 않는다. 서버 초안 보관·출처 상세 이력·여러 기기 이어 쓰기는 후속 작업이다.
- 루틴 수정/삭제는 기존 Backend 정책대로 향후 미완료 회차를 다시 구성한다. 완료/취소/후기가 있는 기록의 처리는 기존 정책을 유지한다.
- 운영 MySQL, 실제 사용자 기록, Android/iOS, Backend 제품 코드, APK, 관리 도구, Git 커밋/푸시는 변경하지 않았다.
- 수동 수정한 Run-Web.ps1의 esbuild 허용, P2-DomainServer.ps1의 NativeCommandError 처리, vite.config.ts의 127.0.0.1 및 TLS 검증, api.ts의 fetch bind를 유지했다.

## 테스트 결과

- Web: 59/59 PASS (기존 45 + 신규 도메인 14). 계정 변경 차단, CSRF, 실패 쓰기 비재전송, 자정 넘김, 실제 완료 상태 집계, 기존 ID 구분, 일기 충돌·삭제·조회 실패 보호.
- TypeScript 검사 및 Vite build PASS.
- Backend: 격리 서버 준비 과정의 기존 64/64 PASS. 이 작업에서 Backend 테스트/제품 소스는 수정하지 않았다.
- 실제 HTTPS Web 프록시 → HTTPS/H2 Backend 통합 PASS: 일기 CRUD/검색, 루틴 CRUD/자정 넘김/회차 생성·정리, AI 대화·내역·초안 명시적 저장·승인 전 무변경·중복 승인, 계정 IDOR 차단, 기존 UUID push/pull.
- 새 스크립트 web/domain-smoke.mjs는 실제 ApiClient를 사용하며 Vite를 QA WebOrigin 포트에 잠시 실행하고 종료한다. 신뢰하지 않은 인증서 거부, 실제 인증/쿠키, 익명 일기 접근 401도 확인한다. Mock 성공 응답을 쓰지 않는다. AI만 기존 서버의 합성 fixture다.
- 브라우저 클릭/시각 QA, Android/iOS 실기기 실행, 실제 Ollama 응답, MySQL 통합은 이번 검증에 포함하지 않았다.
- 검증 폴더: %TEMP%/LifeDiary-WebDomains-client-20261204 및 %TEMP%/LifeDiary-WebDomains-20261204. 의존성/빌드/로그는 OneDrive 밖에 생성했다. 기존 사용자 QA 서버는 교체하지 않았다.

## 최신 화면 수동 QA

프로젝트 루트의 LifeDiaryManage.cmd를 사용한다. 관리 도구 소스는 변경하지 않았다.

1. 이전 QA Web이 실행 중이면 메뉴 3 → w-로 QA Web만 종료한다. 기존 QA Backend는 그대로 둔다.
2. 메뉴 3 → wb: 최신 Web 소스로 새 외부 실행 폴더를 준비하고 경로를 등록한다.
3. 메뉴 3 → all+: 실행 중인 QA Backend를 재사용하고 Web을 시작한다. 새 Backend를 만들었다면 3 → c+로 해당 QA 인증서를 등록한다.
4. 메뉴 4 → q로 QA Web을 열고 @example.test 합성 계정으로 로그인한다. 신규 H2 서버에는 이전 서버의 합성 계정이 없으므로 필요하면 가입/인증을 다시 한다.
5. Calendar에서 시간 미정 일정 생성→수정→삭제, 월/주/날짜 전환, 재접속 후 반영 및 충돌 보관함을 확인한다.
6. Routine에서 현재 이후 기간의 월/화 23:00~다음날 01:00 루틴을 만든다. Timetable과 Calendar 회차, 제목/기간 변경, 삭제 후 반영을 확인한다.
7. Diary에서 작성→검색→수정→새로고침→삭제를 확인한다. 다른 탭에서 수정/삭제한 후 기존 편집창 저장 시 입력이 유지되고 재확인 메시지가 나오는지 확인한다.
8. AI에서 합성 대화→초안 생성→편집→기분 직접 선택→저장을 확인한다. 같은 날짜에 일기가 있으면 비교 버튼→내용 확인→동의 후 저장한다. 제안 승인 전에는 일정이 생성되지 않는지 확인한다.
9. 다른 합성 계정으로 로그인하여 위 기록이 보이지 않는지 확인한다. 네트워크를 끊었을 때 로딩/실패/빈 목록이 혼동되지 않는지도 확인한다.

## 자동 검증 재실행

기존 P2_DOMAIN_SERVER_RUNBOOK.md에 따라 새 HTTPS/H2 서버를 시작한다. 이번 검증은 WebOrigin=https://localhost:5175를 사용했다. 기존 QA Web 포트와 충돌하지 않는 새 포트를 선택한다.

프로젝트 루트 PowerShell에서 실행한다. qaRun에는 해당 서버가 출력한 RUN_DIRECTORY, webRun에는 아직 존재하지 않는 OneDrive 밖 경로를 넣는다.

~~~powershell
$qaRun = '새 격리 서버의 RUN_DIRECTORY'
$webRun = Join-Path $env:TEMP ('LifeDiary-WebDomains-' + [guid]::NewGuid().ToString('N'))
& ./web/Run-Web.ps1 -Action Build -RunDirectory $webRun
Copy-Item -LiteralPath ./web/domain-smoke.mjs -Destination (Join-Path $webRun 'domain-smoke.mjs')
$previousQa = $env:LD_QA_RUN_DIRECTORY
Push-Location $webRun
try {
    $env:LD_QA_RUN_DIRECTORY = $qaRun
    node domain-smoke.mjs
    if ($LASTEXITCODE -ne 0) { throw 'Domain integration failed.' }
} finally {
    Pop-Location
    $env:LD_QA_RUN_DIRECTORY = $previousQa
}
# 테스트용으로 직접 만든 서버만 해당 RUN_DIRECTORY와 JDK 21 경로로 종료한다.
& ./scripts/P2-DomainServer.ps1 -Action Stop -RunDirectory $qaRun -JavaHome 'C:/Program Files/Java/jdk-21.0.12.1'
~~~

## 변경 파일

- web/src/App.tsx: 실제 도메인 화면으로 라우팅.
- web/src/api.ts: 인증 계정 확인·CSRF를 재사용하는 accountRequest.
- web/src/DomainPages.tsx: Dashboard/Diary/Timetable/Routine/AI 화면과 명시적 저장·승인.
- web/src/domains.ts: 도메인 타입, 조회/작업 상태, 루틴 검증, 일기 저장 전 비교.
- web/src/domains.css: 반응형 화면·폼·시간표.
- web/src/SyncSchedules.tsx, web/src/calendarModel.ts: 기존 캘린더에 숫자 ID 회차의 출처 구분 조회 추가.
- web/src/domains.test.ts, web/domain-smoke.mjs: 신규 회귀 및 HTTPS 프록시 통합 검증.
- docs/testing/WEB_DOMAIN_INTEGRATION.md: 이 결과 및 재현 절차.
