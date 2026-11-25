# Life Diary

## W1.1 인증 안정화 · 2026-11-25

만료된 이메일 인증의 재발급·새 비밀번호 기반 복구를 추가했습니다. 기존 42개 + 신규 8개 테스트 통과, 별도 localhost HTTPS/H2 서버의 시작·인증 smoke·종료를 검증했습니다. [W1.1 결과 및 잔여 위험](docs/web-audit/W11_IMPLEMENTATION_RESULTS.md), [격리 서버 실행 방법](docs/web-audit/W11_AUTH_SERVER_RUNBOOK.md). Android·기존 DB·설치된 APK는 변경하지 않았고 W2는 시작하지 않았습니다. 기존 서버 대신 새 빌드를 배포하지 마세요.

## W1 인증 기반 · 2026-11-24

격리 H2 테스트 환경에 계정·로그인·토큰 회전/폐기·계정별 권한 검증을 추가했습니다. Maven verify 42개 테스트 통과. [구현 결과·API·미해결 위험](docs/web-audit/W1_IMPLEMENTATION_RESULTS.md)을 확인하세요. **이 Backend 빌드는 실제 DB 연결을 차단하며 운영 배포용이 아닙니다. 기존 서버를 교체하지 마세요.** Android 소스·기기 데이터는 변경하지 않았으며 Web·실제 이전·휴대폰 로그인 연동은 별도 단계입니다.

## 안정화 · 2026-10-15

미전송 AI 메시지의 나가기 확인과 초안 생성 전 입력 보호를 추가했습니다. 메모 리마인드는 최신 일정 상태와 예약 목록을 대조해 완료·취소·삭제된 일정의 알림을 막고, 가까운 100개 예약만 유지합니다. [수정·검증·남은 범위](docs/STABILIZATION.md)를 참고하세요. 11/29 안정화 전체 완료와 배포 검증은 아직 남아 있습니다.

## 11/15 마일스톤 검증 완료 · 2026-10-13

기기 기록 기반 AI 대화 → 일기 초안 미리보기 → 편집·저장 → 대화 이력 재열기를 실제 로컬 Gemma 4 E4B와 에뮬레이터에서 확인했습니다. 일정별 감정·일기 문맥을 분리하고, AI 대기 중 수정한 일정의 오래된 변경안을 차단합니다. 연결 실패 시 입력을 보존합니다. 백엔드 23개·Android 단위 7개·기기 테스트 4개 통과. [검증과 한계](docs/MILESTONE-3-OFFLINE.md). 다음 목표는 11/29 안정화·설정 정리입니다.

## 10/18 마일스톤 검증 완료 · 2026-10-06

서버 없이 실제 종료 알림 → 감정·후기 저장·수정 흐름을 확인했습니다. 후기 작성·삭제·취소된 일정의 오래된 알림을 차단하고, 앱 재시작 시 기기 DB 기준으로 예약을 복원합니다. Android 빌드·단위 테스트 7개·통합 테스트 3개 통과. [검증 기록](docs/MILESTONE-2-OFFLINE.md).

## 기기 저장·Gemma 4 업데이트 · 2026-09-28

일정·주간 시간표·후기·일기·대화는 기기 SQLite에 저장합니다. 일반 기록은 서버 없이 사용할 수 있으며 AI 요청 때만 Spring → 로컬 Gemma 4 E4B로 연결합니다. 처음 업데이트한 뒤 메뉴의 **기존 서버 기록 가져오기**로 이전 기록을 복사하세요. 서버 원본과 기존 기기 기록은 덮어쓰지 않습니다.

자정 넘는 반복 일정, 일정 메모 리마인드, 나중에 수정 가능한 일정 후기, 근거 없는 일기 생성 차단을 추가했습니다. 상세 구조와 검증은 [OFFLINE-AI-UPDATE.md](docs/OFFLINE-AI-UPDATE.md)를 참고하세요. 아래 날짜별 문서는 이전 구현 기록입니다.

## 수동 주간 시간표 · 2026-09-20

캘린더 우측의 시간표에서 터치·길게 드래그로 시간을 선택하고, 복수 요일·반복 기간을 지정할 수 있습니다. 미래 회차는 캘린더에 생성됩니다. 기존 블록 이동·편집 및 반복 삭제도 지원합니다. 사용법과 보존 규칙은 [TIMETABLE.md](docs/TIMETABLE.md)를 참고하세요. AI 모델은 Gemma 3 4B를 유지하며 Gemma 4 E4B는 검토 후보입니다.

## 마일스톤 2·3 업데이트 · 2026-09-17

종료 알림, 감정·메모 저장, 로컬 AI 대화, 확인 후 일정 변경, AI 일기 초안과 편집·저장·조회 기능을 추가했습니다. 구현·검증 현황은 [MILESTONE-2-3.md](docs/MILESTONE-2-3.md)를 참고하세요.

이 PC는 `scripts/Start-Local.ps1`로 MySQL(3307)과 Spring(8080)을, `scripts/Start-Ai.ps1`로 로컬 AI(11434)를 실행합니다. API 요금은 없고 클라우드 호출도 하지 않습니다. 아래는 이전 구축 기록이므로 현재 상태는 이 업데이트와 마일스톤 문서를 우선합니다.

## 마일스톤 1 업데이트 · 2026-09-15

Calendar 기본 화면, 월/주/일 보기와 사이드 메뉴, 날짜별 목록, 날짜·시간 선택기를 사용하는 일정 등록/상세/수정/삭제, 카테고리·장소·메모, 완료·취소 상태를 구현했습니다. 날짜만 있는 일정도 저장할 수 있습니다.

상세한 범위·시간 규칙·검증 기록은 [MILESTONE-1.md](docs/MILESTONE-1.md), 기준 명세는 [SPEC-v0.1.txt](docs/SPEC-v0.1.txt)를 참고하세요. 아래 9월 12일 검증 결과는 초기 구축 당시 기록입니다. Android SDK는 이후 설치되어 앱 빌드와 에뮬레이터 테스트가 가능합니다.

기존 MySQL 데이터는 보존하며, 첫 서버 실행 시 시간 필수 제약만 호환되게 변경합니다. 변경 전 백업은 `.tools/before-milestone1.sql`에 있습니다. 현재 알림·Mood·AI·Diary 구현은 위 마일스톤 2·3 문서를 참고하세요.

현재 AVD 이름은 `LifeDiary_API36_p8`이지만 실제 운영체제는 API 37입니다. 앱은 compileSdk/targetSdk 36입니다.

Android Kotlin / Jetpack Compose(API 36) → Java 21 / Spring Boot → MySQL 8.4.

기존 Phase 1 ZIP을 현재 작업공간과 다운로드·바탕화면·문서의 확인한 위치에서 찾지 못해 이전 대화의 요구사항으로 새로 작성했습니다. 부모의 sources 폴더는 수정하지 않았습니다.

## 현재 검증 결과 (2026-09-12)

- Java 21.0.12.1 확인, 프로젝트 Git 초기화 완료.
- Spring Boot 3.5.16 컴파일 및 JAR 패키징 성공.
- 백엔드 테스트 2개 통과: CRUD/설치별 분리, 입력 검증. 테스트 DB는 H2입니다.
- 실제 MySQL 8.4.11 + Spring 서버 실행 성공. HTTP 요청으로 생성·조회·수정·삭제와 설치별 분리 검증 통과.
- Android 소스와 Gradle Wrapper 생성 완료. assembleDebug는 Android SDK 미설치로 중단되었습니다. APK 생성, 에뮬레이터 실행, 앱 CRUD는 아직 검증하지 못했습니다.
- Docker는 확인되지 않아 이 PC에서는 프로젝트 내부 MySQL ZIP으로 실행했습니다. Docker Compose 설정도 제공합니다.
- Git 작성자 이름·이메일이 설정되어 있지 않아 최초 커밋은 만들지 않았습니다. GitHub 원격 저장소도 아직 없습니다.

## 폴더

- `android/`: Compose 일정 목록/추가/수정/삭제, ViewModel/StateFlow, Retrofit
- `backend/`: 일정 API, JPA, Validation, 테스트, Maven Wrapper
- `scripts/`: 로컬 시작/종료와 실제 API 검사
- `.tools/`: 이 PC의 Maven, Gradle, MySQL, 데이터, 로그 (Git 제외)
- `.env`: 자동 생성된 로컬 DB 암호 (Git 제외)

## 이 PC에서 서버 다시 실행

VS Code에서 이 README가 있는 LifeDiary 폴더를 여세요. PowerShell 터미널에서:

```powershell
.\scripts\Start-Local.ps1
.\scripts\Test-Api.ps1
```

이미 실행 중이면 다시 시작하지 않아도 됩니다. 서버 로그는 `.tools/backend.log`, MySQL 로그는 `.tools/mysql-data/*.err`입니다. 종료는:

```powershell
.\scripts\Stop-Local.ps1
```

백엔드를 수정한 뒤에는 서버를 종료하고 빌드한 다음 다시 시작하세요:

```powershell
cd backend
.\mvnw.cmd package
cd ..
.\scripts\Start-Local.ps1
```

이 작업에서 사용한 로컬 Maven과 캐시를 재사용하려면 루트에서:

```powershell
.\.tools\apache-maven-3.9.11\bin\mvn.cmd '-Dmaven.repo.local=.tools/m2' -f backend\pom.xml package
```

## Android 실행 — 다음 단계

1. Android Studio를 설치하고 첫 실행 안내에서 Android SDK와 Emulator를 설치합니다. Google SDK 라이선스는 직접 확인하고 동의하세요.
2. SDK Manager에서 Android 16 / API 36, Build-Tools 35.0.0, Platform-Tools를 설치합니다.
3. Android Studio에서 `android` 폴더를 열고 Gradle 동기화를 진행합니다. JDK는 설치된 Java 21을 사용합니다.
4. Device Manager에서 API 36 에뮬레이터를 만들고 실행합니다.
5. MySQL과 서버가 실행된 상태에서 앱을 실행합니다.
6. 일정 추가 → 새로고침 → 수정 → 삭제를 확인합니다.

명령줄 빌드:

```powershell
cd android
.\gradlew.bat assembleDebug
```

SDK 위치를 못 찾으면 Android Studio에서 연 뒤 생성된 `local.properties`의 `sdk.dir`를 확인하세요. 에뮬레이터는 `http://10.0.2.2:8080/`으로 PC 서버에 연결합니다. 실기기는 별도 연결 설정이 필요합니다. HTTP 허용은 debug 앱에만 적용됩니다.

## 다른 PC / Docker

Java 21과 Docker를 설치하고 루트 `.env`에 `DB_PASSWORD`, `MYSQL_ROOT_PASSWORD`를 각기 다른 임의의 암호로 설정하세요. 로컬 MySQL과 Docker MySQL을 동시에 실행하지 마세요(3306 포트 충돌).

```powershell
docker compose up -d --wait db
$env:DB_PASSWORD = '본인이 설정한 DB_PASSWORD'
cd backend
.\mvnw.cmd spring-boot:run
```

Docker의 `.env`는 Spring에 자동 적용되지 않으므로 위 환경변수 설정이 필요합니다. 로컬 ZIP 실행 스크립트는 `.env`를 읽습니다.

## API

모든 요청에 `X-Client-Id: UUID` 헤더가 필요합니다.

| 메서드 | 경로 | 결과 |
|---|---|---|
| GET | /api/schedules | 시작 시간순 목록 |
| POST | /api/schedules | 생성, 201 |
| PUT | /api/schedules/{id} | 수정, 200 |
| DELETE | /api/schedules/{id} | 삭제, 204 |

POST/PUT JSON:

```json
{"title":"공부","startAt":"2026-09-12T09:00:00Z","endAt":"2026-09-12T10:00:00Z"}
```

제목은 공백 제외 필수이며 최대 200자입니다. 종료를 지정하면 시작 이후여야 합니다. 시간은 UTC Instant로 저장하고 앱에서 기기 시간대로 표시합니다. 시간이 없으면 `date`(YYYY-MM-DD)가 필수입니다. 장소(300자), 메모(4,000자), 카테고리, 상태, 알림 요청 설정도 지원합니다. `GET /api/schedules/{id}`로 상세를 조회합니다. 다른 설치의 일정에 대한 조회·수정·삭제는 404를 반환합니다.

`X-Client-Id`는 임시 분리 수단이며 인증이 아닙니다. 현재 서버는 로컬 개발용으로 127.0.0.1에만 바인딩합니다. 외부 배포 전 인증과 DB 마이그레이션을 추가해야 합니다. 현재 스키마 생성은 개발용 JPA update입니다.

## 버전 선택 근거

기존 ZIP이 없어 재구성하면서 실제 저장소에서 다운로드와 빌드를 확인할 수 있는 버전을 고정했습니다.
- [Spring Boot 3.5 Java 호환성](https://docs.spring.io/spring-boot/3.5/system-requirements.html)
- [AGP 8.10 / API 36 / Gradle 8.11.1 호환성](https://developer.android.com/build/releases/agp-8-10-0-release-notes)
- [MySQL 8.4 공식 배포](https://dev.mysql.com/downloads/mysql/8.4.html)

알림·감정·AI·일기 최신 API와 실행 제한은 마일스톤 2·3 문서를 참고하세요.
