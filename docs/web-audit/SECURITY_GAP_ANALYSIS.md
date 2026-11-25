# W0 — Security Gap Analysis

이 문서는 W1 구현 전 스냅샷이다. 이후 승인된 격리 환경 인증 구현과 테스트 결과, 남은 위험은 [W1_IMPLEMENTATION_RESULTS](W1_IMPLEMENTATION_RESULTS.md)를 참고한다. 운영 환경의 gap이 모두 해소되었다는 뜻은 아니다.

2026-11-24 / 정적 감사. 소스는 `LifeDiary-current`, Android versionCode 2 / 0.1.1. 기존 W0 별도 보고서는 발견하지 못했다. 실제 DB·계정·첨부·인증 로그를 열지 않았으며 공격 요청, 서버 실행, 동적 재현, CVE 스캔을 수행하지 않았다.

위험도는 현재 loopback 개발 환경과 향후 인터넷 노출을 구분한다. '코드 확인'은 실행 재현 성공이 아니다. P0=외부 공개 전 차단 필수, P1=공개/동기화 출시 전 해결, P2=후속 강화. 현재 사진·여행·웹 기능이 없다는 이유로 그 기능의 취약점이 이미 악용 가능하다고 주장하지 않는다.

## 근거 파일

프로젝트 루트 기준 경로 및 메서드:

- E1 `backend/pom.xml`: Web/JPA/Validation, 인증 보안 의존성 부재.
- E2 `backend/src/main/java/com/lifediary/ScheduleController.java`: list/create/find/update/delete, X-Client-Id와 findByIdAndClientId.
- E3 같은 디렉터리 `JournalController.java`: owned/diary/saveDiary/deleteDiary, client 기반 소유권 조건.
- E4 같은 디렉터리 `RoutineController.java`: owned/generate 및 단일 시간 DTO; `AiController.java`: ownedConversation, conversation, confirm 경로의 client 검사 및 부모 확인.
- E5 같은 디렉터리 `DeviceAiController.java`: chat/draft, 인증 principal 없이 모델 호출. 본문 항목 수/문자 길이 제한은 일부 있음.
- E6 `backend/src/main/resources/application.properties`: server.address=127.0.0.1, ddl-auto=update, include-message=always.
- E7 `android/app/src/main/java/com/lifediary/app/ApiClient.kt`와 `Schedules.kt`: 설치 UUID 생성·헤더, importServer의 로컬 transaction/imported 표시.
- E8 같은 디렉터리 `LocalStore.kt`: nextId, documents, remove, saveRoutineGroup. `DeviceJournal.kt`: 로컬 제안 승인/삭제.
- E9 `android/app/src/main/AndroidManifest.xml`, `src/debug/AndroidManifest.xml`, `android/app/build.gradle.kts`: allowBackup=false, 개발 빌드 cleartext 허용, HTTP API URL.
- E10 `scripts/Start-Local.ps1`: 신규 개발 DB GRANT ALL 및 임시 SQL. `docker-compose.yml`: MySQL loopback 포트와 볼륨.
- E11 `backend/src/main/java/com/lifediary/OllamaGateway.java`: localhost 제한·timeout·출력 길이 제한·stream=false.
- E12 `backend/src/test/java/com/lifediary/{ScheduleApiTest,JournalApiTest,RoutineApiTest}.java`: client 범위 테스트는 있으나 사용자 인증 테스트 아님. 이번 감사에서는 재실행하지 않음.

## 위험·재현 가능성

| ID | 현재 관찰 | 위험도/조건 | 재현 가능성과 검증 상태 | 권장 조치 |
|---|---|---|---|---|
| G01 | 요청자가 정한 X-Client-Id를 신뢰 (E1–E4,E7) | 외부 공개 시 Critical/P0: 아는 client UUID를 사칭하면 기록 읽기·변경 가능. 지금은 loopback에 국한되어 원격 도달성 미확인 | 코드 경로 확인. 격리 환경의 합성 A 레코드를 만들고 A UUID를 B 요청에 넣는 실험으로 재현 가능성이 높음. 실제 실행 안 함 | principal 기반 owner 검사, public legacy 경로 차단. UUID 자체를 비밀 토큰으로 승격하지 않음 |
| G02 | /api/ai/device는 인증 없이 모델 처리 (E5,E11) | 외부 노출 시 High/P0: 자원 고갈/서비스 남용. 서버의 다른 사용자 데이터를 조회한다는 뜻은 아님 | 합성 payload를 무인증 전송해 모델 gateway 호출 여부를 mock 검증하도록 계획. 실제 요청 없음 | 계정 인증, 계정/IP 한도, 동시 작업/본문 바이트 제한 |
| G03 | 개발 HTTP 및 cleartext 허용 (E9) | LAN/인터넷 사용 시 High/P0: 본문·식별자 도청 위험. 실제 도청 미확인 | 정적 설정 확인; 추후 합성 네트워크로 HTTPS 강제·downgrade 차단 검증 | 운영 HTTPS, release cleartext 차단. loopback 개발 예외를 운영에 복사하지 않음 |
| G04 | 로컬 DB에 계정 구획 없음, import는 client ID/로컬 ID 기준 (E7,E8) | 계정 기능을 그대로 붙이면 High/P1: 계정 전환 누출·오귀속 가능 | 현재 로그인 기능이 없어 현재 계정 교차 재현은 불가. 합성 게스트→A→B 이전 테스트 계획 | 게스트/계정 저장소 분리, 증명된 서버 이전, account-scoped mapping |
| G05 | outbox·서버 revision·tombstone 없음 (E8 및 엔티티) | 양방향 동기화 추가 시 High/P1: 기록 유실·삭제 부활 | 단일 기기 정상 동작을 동기화 취약점 악용으로 간주하지 않음. 두 기기 충돌/중복 실험 필요 | 동기화 계약·멱등 처리·삭제 원장 |
| G06 | 개발 DB 광범위 권한/자동 DDL (E6,E10) | 운영 재사용 시 High/P1: 앱 침해 시 피해 범위 확대·스키마 사고 | 스크립트만 확인. 실제 DB GRANT/계정 권한은 조회하지 않음 | 운영 최소 권한, 별도 migration 계정, validate |
| G07 | 앱 수준 SQLite 암호화/사용자 내보내기/복구 기능 부재 (E8,E9) | 기기 접근·삭제 시 Medium/P1: 기밀성/복구 위험. OS 암호화 상태는 미검증 | 표준 SQLiteOpenHelper 사용 확인. 기기 잠금/탈옥 공격·파일 추출 미실행 | 민감 캐시/토큰 보호, 명시적 백업·복구 및 계정 잠금 정책 |
| G08 | include-message=always, 민감정보 감사·마스킹 체계 미발견 (E6) | 외부 배포 시 Medium/P1: 내부 오류 상세 노출 가능 | 실제 비밀 유출 확인 아님. 가짜 비밀값을 넣은 예외·HTTP 로그 검증 필요 | 공통 오류 응답, 내용 없는 보안 감사, 프록시/라이브러리 로그 마스킹 |
| G09 | 웹/파일 업로드 미구현 | 미래 공격면/P1: CSRF/XSS/파일 권한 문제 방지 설계 필요 | 현재 해당 취약점 재현 불가 | 비공개 저장소, CSRF/CSP, 업로드 격리·검사 |
| G10 | 기존 테스트는 client 분리만 검증, 의존성 전체 취약점 검사 미수행 (E12) | 검증 공백/P1 | 취약 라이브러리가 있다고 판정하지 않음 | 합성 계정 인증·IDOR·회전·로그 검사 및 SBOM/SCA |
| G11 | Android 시간표 times 목록 vs Backend 단일 시간 (E4,E8) | 동기화 도입 시 High/P1 무결성 위험 | 스키마 차이 코드 확인. 왕복 호환 테스트 미실행 | V2 DTO 및 회차 ID, 다운그레이드 쓰기 차단 |

## 보존할 통제

일정 ID만 바꾸면 무조건 다른 설치의 데이터가 반환되는 구조는 아니다. findByIdAndClientId, 후기 부모 소유권, 대화 부모 확인 등이 있다. 문제는 그 client 값의 진위를 증명하지 않는다는 점이다. 인증 도입 후 이 조건을 verified userId로 전환하고 부모/자식 검사를 재사용한다.

SQLite import transaction, 이미 가져온 레코드 표시, AI 제안의 명시적 승인, 로컬 모델 호스트 제한, loopback DB/서버 설정도 유지한다. OWASP의 객체 권한 검사는 식별자 난독화와 별개다. [OWASP IDOR](https://cheatsheetseries.owasp.org/cheatsheets/Insecure_Direct_Object_Reference_Prevention_Cheat_Sheet.html)

## 검증·출시 판정

현재 결과는 **외부 공개 및 계정 동기화 승인 불가, 기존 로컬 기능 유지 가능**이다. 이는 설치된 앱에 악성코드가 있다는 판정이 아니다. W1 합성 테스트와 운영 TLS/메일/비밀 관리/복구 검증을 모두 수행한 뒤 별도 출시 판단한다. 코드 보안, 인프라 보안, 운영 복구 세 축이 필요하며 로그인 화면 구현만으로 완료 처리하지 않는다.
