# Life Diary 작업 현황 및 코드 안내

기준: 2026-09-18 소스와 저장된 검증 결과. 문서 작성 중 테스트를 새로 실행한 것은 아니다.

## 작업 현황

| 영역 | 구현 상태 |
|---|---|
| 마일스톤 1 · 10/4 | 달력 월·주·일 보기, 일정 등록·조회·수정·삭제, 날짜·시간·장소·메모·분류·상태 구현 및 에뮬레이터 검증 |
| 마일스톤 2 · 10/18 | 종료 알림 → 감정·Quick Memo 저장, AI 없이 메모 저장, 알림 권한 설정 구현 및 통합 검증 |
| 마일스톤 3 · 11/15 | 문맥 AI·대화 이력, 확인 후 일정 변경, 일기 초안 → 편집 → 저장·조회·검색·삭제 구현 및 통합 검증 |
| 최근 AI 수정 | 대화/변경 요청 분리, 상대 요일·시간 범위 처리, 이전 제안 무효화, 저장 전 완료 안내 방지, 기본 모델 Gemma 3 4B로 변경 |
| 후속 사용자 요청 | 기기 내부 저장 우선 전환. 현재 미구현. 기본 기능은 오프라인으로, AI만 서버 연결하는 방향을 BACKLOG에 기록 |
| 배포 준비 | 실기기·API 36 OS 검증, 인증, 운영 DB 변경 이력, 배포 준비는 미완료 |

마일스톤 완료는 현재 로컬 개발 환경의 구현·검증 기준이다. 출시 가능한 운영 환경 완성을 의미하지 않는다.

## 현재 아키텍처

```text
Android Compose 화면
  → ViewModel (화면 상태와 비동기 작업)
  → Retrofit / HTTP
  → Spring Controller (요청 검증과 업무 처리)
      → Repository / JPA → MySQL (영구 저장)
      → AiGateway → OllamaGateway → Ollama / Gemma 3 4B

Android EndNotifications → AlarmManager → 종료 알림 → 감정·메모 화면
```

- 서버 127.0.0.1:8080, 프로젝트 MySQL 3307, Ollama 11434.
- 에뮬레이터는 10.0.2.2:8080으로 PC 서버에 접근한다. 실제 휴대폰 연결 설정은 별도다.
- 서버·AI를 현재 PC에서 실행하므로 서버 임대료·API 이용료는 없다. 전력·저장 공간·GPU는 사용한다.
- 일반 기록의 원본은 현재 MySQL이다. Android 내부 Room DB는 아직 없다. 기기에는 설치 ID와 알림 예약 정보 등을 보관한다.
- 예약된 알림은 Android가 처리하지만, 기록 조회·저장·수정에는 현재 서버 연결이 필요하다.
- Android는 MySQL이나 Ollama를 직접 호출하지 않는다.

## 디렉토리

```text
LifeDiary/
├─ android/
│  ├─ app/src/main/java/com/lifediary/app/   앱 코드
│  ├─ app/src/main/AndroidManifest.xml      앱·권한·수신기 선언
│  ├─ app/src/debug/AndroidManifest.xml     개발용 설정
│  ├─ app/src/test/                        JVM 단위 테스트
│  ├─ app/src/androidTest/                 에뮬레이터 UI 테스트
│  ├─ app/build.gradle.kts                 앱 빌드·의존성·QA 설정
│  ├─ build.gradle.kts                     플러그인 구성
│  ├─ settings.gradle.kts                  모듈·저장소 구성
│  ├─ gradle.properties                    Gradle 설정
│  └─ gradlew / gradlew.bat / gradle/       Gradle Wrapper
├─ backend/
│  ├─ src/main/java/com/lifediary/          서버 코드
│  ├─ src/main/resources/application.properties
│  ├─ src/test/java/com/lifediary/          서버 테스트
│  ├─ pom.xml                             Java·Spring·의존성·빌드
│  └─ mvnw / mvnw.cmd / .mvn/              Maven Wrapper
├─ scripts/                               실행·종료·실제 API 검사
├─ docs/                                  명세·진척·설계 기록
├─ .tools/                                개발 도구·모델·DB 데이터·로그
├─ .env                                   로컬 DB 비밀번호 (Git 제외)
├─ .gitignore                             비밀·생성물 제외 규칙
├─ .vscode/                               VS Code 설정
├─ docker-compose.yml                     컨테이너 개발 구성
├─ AGENTS.md                              개발 작업 규칙
└─ README.md                              시작 안내와 이력
```

현재 PC는 Docker 대신 scripts의 로컬 실행 방식을 사용한다. .tools/mysql-data에 실제 데이터가 있으므로 도구 캐시라고 생각해 삭제하면 안 된다. 부모 sources는 읽기 전용 참조 자료다.

## Android 파일별 역할

| 파일 | 역할 |
|---|---|
| MainActivity.kt | 앱 진입, 달력 월·주·일 화면, 선택 날짜·탐색, 메뉴, 일정 상세, 기록 화면 연결, 알림 진입 처리 |
| EventEditor.kt | 일정 생성·수정 입력 폼, 날짜·시간 선택, 제목·장소·메모·분류·상태·알림 입력, 저장 전 검증과 취소 확인 |
| Schedules.kt | Category/EventStatus, Schedule/ScheduleInput, ScheduleApi, ScheduleState, ScheduleViewModel을 함께 정의. 조회·저장·삭제와 알림 동기화 처리 |
| CalendarLabels.kt | 선택 날짜/주/월과 현재 시점의 관계에 맞는 화면 제목 계산 |
| EventTimes.kt | 시작 시간 변경 시 기존 일정 길이를 유지하도록 종료 시간 이동 |
| EndNotifications.kt | 알림 채널, 권한 확인, AlarmManager 예약·취소, 예약 보관·복원, 중복/이전 알람 방어, 알림 클릭 진입. EventEndReceiver도 포함 |
| ApiClient.kt | Retrofit·OkHttp 생성, 타임아웃, 설치 UUID를 X-Client-Id 헤더로 전달. 기록 기능에서 사용하며 일정 쪽은 기존 별도 통신 초기화가 남아 있음 |
| JournalModels.kt | 감정·회고·일기·AI 문맥·대화·메시지·제안의 요청/응답 데이터와 Retrofit API 인터페이스 |
| JournalViewModel.kt | JournalState와 회고 저장, 대화 전송·불러오기, 제안 확인·거절, 일기 생성·저장·삭제, 로딩·오류 상태 관리 |
| JournalScreen.kt | 감정·메모, 대화, 제안 카드·확인 창, 일기 목록·검색·상세·초안 편집 화면 |

설정: compileSdk/targetSdk 36, minSdk 26, Kotlin/Compose, JVM 타깃 21. QA 빌드는 패키지에 .qa를 붙여 테스트 설치·제거가 사용자 앱의 데이터에 영향을 주지 않도록 분리한다.

## Backend 파일별 역할

| 파일 | 역할 |
|---|---|
| LifeDiaryApplication.java | Spring Boot 시작점 |
| ScheduleController.java | 일정 CRUD, 입력과 설치 소유권 검증, 응답 데이터 구성, 일정 삭제 시 회고 삭제 |
| JournalController.java | 일정 회고 조회·저장, 날짜별 일기 조회·저장·삭제·검색 |
| AiController.java | 사용자 문맥 구성, AI 호출, 대화/제안 저장, 상대 날짜 처리 연결, 제안 승인·거절, 일기 초안 생성 |
| AiChatPolicy.java | 일반 대화/일정 요청 프롬프트, 한국어 명시적 변경 요청과 거절 표현 구분 |
| AiTimeConstraints.java | 이번/다음 주 요일, 명확한 24시간 범위 계산. 사용자 표현에서 확정한 범위를 제안에 적용하고 검증 |
| AiGateway.java | AI 제공자 인터페이스. TALK(대화), CHAT(일정 제안), DIARY(일기) 응답 유형 구분 |
| OllamaGateway.java | 로컬 AI HTTP 호출, 기본 모델 gemma3:4b, 응답 형식·생성 옵션·타임아웃·연결 오류 처리, 외부 주소 차단 |
| AiSchemas.java | 대화·일정 변경·일기 JSON 응답의 필드 구조 정의 |
| OptionalScheduleTimeMigration.java | 기존 MySQL 일정 시작/종료 컬럼의 NOT NULL을 완화해 날짜만 있는 일정을 지원하는 개발용 호환 처리 |

### 저장 모델과 Repository

Entity는 DB에 저장할 데이터 구조, Repository는 해당 데이터를 검색·저장하는 통로다.

| 모델 / 테이블 | Repository | 내용 |
|---|---|---|
| Schedule / schedules | ScheduleRepository | 제목, 날짜·시간, 장소, 메모, 분류, 상태, 알림 여부, 설치 ID |
| JournalEntry / event_reviews | ReviewRepository | 일정별 감정과 Quick Memo. 설치+일정별 한 개 |
| Diary / diaries | DiaryRepository | 일기 제목·본문·감정·AI 생성 여부. 설치+날짜별 한 개 |
| Conversation / conversations | ConversationRepository | 대화 문맥 유형, 날짜·시간대, 관련 일정 |
| ChatMessage / chat_messages | MessageRepository | 대화별 user/assistant 메시지 |
| AiProposal / ai_proposals | ProposalRepository | 변경 종류·대상·입력, 상태, 만료 시간, 기존 일정 수정 시점. 승인 시 잠금 조회 지원 |

제안 상태: PENDING(대기), APPLIED(반영), CANCELED(거절), SUPERSEDED(후속 메시지로 무효화). 15분 만료도 확인한다.

## 주요 API

| 경로 | 역할 |
|---|---|
| /api/schedules, /api/schedules/{id} | 일정 목록·상세·생성·수정·삭제 |
| /api/schedules/{id}/review | 감정·메모 조회·저장 |
| /api/diaries, /api/diaries/{date} | 일기 목록·검색·조회·저장·삭제 |
| /api/ai/chat | 일반 대화 또는 일정 변경 제안 |
| /api/ai/conversations, /api/ai/conversations/{id} | 저장된 대화 목록·내용 |
| /api/ai/proposals/{id}/confirm | 제안 승인·거절 |
| /api/ai/diary-draft | 미저장 일기 초안 생성 |

## 데이터 처리 원칙

- 시각 있는 일정은 UTC Instant로 저장하고 기기 시간대로 표시한다. 날짜만 있는 일정은 LocalDate를 사용한다.
- 종료 시각은 날짜 겹침 판정에서 제외해 자정에 끝난 일정이 다음 날까지 표시되지 않도록 한다.
- 감정·메모 저장은 AI 실행 여부와 독립적이다. 다만 현재는 저장 서버가 필요하다.
- AI 초안 생성과 최종 일기 저장은 다른 작업이다. 편집 후 사용자가 저장해야 한다.
- AI 제안은 일정 자체가 아니다. 사용자 확인 후에만 CRUD를 실행한다.
- 새 대화 메시지가 처리되면 이전 미확정 제안은 사용할 수 없게 된다. 이미 저장된 일정은 삭제하지 않는다.
- UUID는 설치별 구분 값이며 인증 수단이 아니다.

## 스크립트와 문서

| 파일 | 내용 |
|---|---|
| Start-Local.ps1 | 프로젝트 MySQL 3307과 Spring 8080 실행, 로컬 환경 설정 |
| Stop-Local.ps1 | 프로젝트 서버와 해당 MySQL 종료. Ollama 종료 스크립트는 아님 |
| Start-Ai.ps1 | Ollama 11434 실행. 로컬 모델 경로 지정, 클라우드 비활성화 |
| Test-Api.ps1 | 실제 일정 API 검사 |
| Test-LocalAi.ps1 | 실제 AI 일정 제안, 시간대 변환, 확인 전 미저장, 중복 적용 방지 검사 |
| Test-AiConversation.ps1 | 일상 대화 → 일요일 일정 정보 → 명시적 추가 요청, 정확한 날짜·시간·미저장 검사 |
| SPEC-v0.1.txt | 사용자 기능명세 원문 |
| ROADMAP.md | 마일스톤과 완료 기준 |
| MILESTONE-1.md | 달력·일정 구현 기록 |
| MILESTONE-2-3.md | 알림·회고·AI·일기 구현 및 검증 기록 |
| BACKLOG.md | 후속 기능, 로컬 저장 우선 전환 요구사항 |

## 테스트와 최근 검증

- 서버: ScheduleApiTest 3개(CRUD·소유권·입력), JournalApiTest 4개(회고/일기·AI 승인·과거 제안·충돌), AiTimeConstraintsTest 2개(요일·시간·연도 경계), AiChatPolicyTest 1개(정보 공유/변경 요청 구분). 최근 총 10개 통과.
- Android JVM: CalendarLabelsTest 2개, EventTimesTest 4개, ScheduleDatesTest 1개. 이전 총 7개 통과.
- UI: CalendarFlowTest(CRUD), CalendarNavigationTest(월/주/일), EveningEventsTest(저녁 일정 날짜), CalendarAiFlowTest(AI 확인), JournalFlowTest(알림부터 일기 저장). 이전 5개를 검증했으며 저녁 일정 검사는 선택기 애니메이션 대기를 보강해 개별 재실행했다.
- 9/18 AI 변경 후 CalendarAiFlowTest와 JournalFlowTest 2개를 재실행해 통과했다. 최신 변경 후 전체 UI 5개를 다시 실행한 것은 아니다.
- AVD 이름은 LifeDiary_API36_p8이지만 설치된 OS는 API 37이다. API 36 실제 OS 및 실기기 검증은 별도다.
- 최신 debug 앱은 데이터 삭제 없이 업데이트했다. 배포용 서명·Play 업로드는 진행하지 않았다.

## 현재 한계와 다음 정리

1. 오프라인 데이터 저장은 미구현이다. Room 도입과 기존 MySQL 데이터 이전·백업을 설계해야 한다.
2. AI의 한국어 말투·공감·사실성은 완전하지 않다. 날짜 규칙과 요청 구분은 지원하는 표현 범위가 제한적이다.
3. MainActivity/JournalScreen, Schedules, AiController에 여러 역할이 모여 있다. 화면 단위 분리, 공통 API 설정, 서비스 계층 분리는 후속 개선점이다.
4. 일부 AI 호출이 DB 트랜잭션 안에서 이뤄진다. 동시 사용자가 늘기 전 요청 처리와 DB 저장 범위를 분리할 필요가 있다.
5. JPA update와 개발용 스키마 보정은 운영용 변경 이력 체계가 아니다. 로그인·인증·운영 백업도 아직 없다.
6. Git은 초기화돼 있지만 현재 확인한 main에는 최초 커밋과 원격 저장소가 없다. 파일이 존재하는 것과 GitHub에 백업돼 있는 것은 다르다.
