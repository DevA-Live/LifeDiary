# W1 — Account & Authentication Foundation: 승인된 설계

2026-11-24 갱신. 사용자가 인증 기반 구현을 승인했다. 격리 H2에서 Backend 인증 기반 및 보안 테스트를 구현했고 42개 테스트가 통과했다. 아래 본문은 승인 당시 설계이며 모든 계획 항목이 구현되었다는 뜻이 아니다. **현재 구현·미검증 범위·잔여 위험은 [W1_IMPLEMENTATION_RESULTS](W1_IMPLEMENTATION_RESULTS.md)를 우선 확인한다.** Android 인증 어댑터, 실제 데이터 이전, Web 화면, 운영 배포는 진행하지 않았다.

## 읽을 문서

- [STORAGE_ARCHITECTURE](STORAGE_ARCHITECTURE.md): 현 저장소·클라우드 계층·미디어
- [SYNC_POLICY](SYNC_POLICY.md): 오프라인·양방향 동기화·충돌·회차 호환
- [SECURITY_ARCHITECTURE](SECURITY_ARCHITECTURE.md): 인증·인가·쿠키·웹·운영 정책
- [DATA_LIFECYCLE](DATA_LIFECYCLE.md): 캐시/원본·삭제·복구·내보내기
- [SECURITY_GAP_ANALYSIS](SECURITY_GAP_ANALYSIS.md): 근거·위험도·재현 상태
- [W1_THREAT_MODEL](W1_THREAT_MODEL.md): 자산·경계·위협·수용 기준

## 1. 기존 DB/API 분석 결과

실제 DB를 조회하지 않고 JPA 엔티티·Controller·Repository·Android LocalStore를 읽었다. 서버 도메인은 schedules, weekly_routines, event_reviews, diaries, conversations, messages/proposals 계열이며 설치 UUID clientId로 구분한다. 정확한 운영 테이블 이름·크기·존재 여부는 실 DB에서 검증하지 않았다.

기존 `findByIdAndClientId`와 후기/대화 부모 검사 패턴은 재사용한다. 회원가입·로그인·비밀번호 해시·세션은 미구현이므로 교체할 기존 계정 인증은 없다. clientId를 password처럼 취급하는 호환 모드는 만들지 않는다.

Android 일정/후기/일기/시간표는 로컬 SQLite가 원본이다. 계정 도입 후에도 미로그인 로컬 사용을 유지한다. AI 요청과 이전 서버 가져오기는 별도 네트워크 경로이며, 기존 APK는 새 토큰을 보내지 않으므로 공개 API 인증을 강제하면 그 네트워크 기능은 그대로 호환되지 않는다. 이 영향을 숨기지 않는다.

## 2. 아키텍처 결정안

Spring Boot·JPA·MySQL·기존 도메인 로직을 유지하고 Spring Security 필터/인증 서비스/검증된 owner 접근 계층을 추가한다. 버전 대규모 교체 없이 현 Boot와 호환되는 의존성을 확인한다. 단일 서비스에는 opaque access/refresh와 DB-backed session을 우선한다. 구체 TTL·회전·CSRF는 SECURITY_ARCHITECTURE를 따른다.

### 배포·호환 경계

- 기존 로컬 개발 서버/DB는 loopback에서 보존. 계정 서비스는 별도 개발 프로필·새 격리 DB로 시작하며 legacy DB에 자동 DDL 실행 금지.
- 계정 API는 `/api/v2/**`. 외부 공개 구성은 기본 deny, 인증 public allowlist만 공개. legacy `/api/schedules`, `/api/diaries`, `/api/routines`, `/api/ai/**`를 무인증 경로로 함께 노출하지 않는다.
- 구형 네트워크 API 유지가 필요하면 로컬 개발 인스턴스에서만 사용. 새 서비스로 향하는 구형 APK의 AI/가져오기는 업데이트 안내/실패 처리, 로컬 CRUD는 유지.
- 신규 공개 인스턴스와 구형 인스턴스가 같은 운영 DB를 자동 갱신하게 하지 않는다. 공유해야 한다면 별도 승인된 migration/권한 정책이 필요하다.
- 새 Android 인증 어댑터도 모든 local action을 서버로 옮기지 않는다. 계정별 저장소와 worker 전환 전에는 '로그인하면 자동 동기화' 기능을 노출하지 않는다.

### 제안 API 계약

| 경로(모두 /api/v2 기준) | 접근/보안/동작 |
|---|---|
| POST /auth/register | 제한된 익명, 입력 검증·고정 USER 역할, 확인 이메일 준비 |
| POST /auth/email/verify | 제한된 익명, 1회용 검증 토큰 해시·만료·원자 소비 |
| GET /auth/web/csrf | 익명 웹 CSRF 초기화, 민감 정보 없음 |
| POST /auth/web/login, /auth/mobile/login | CSRF+origin 웹 / bearer 전용 모바일 흐름 분리, 일반화 오류·시도 제한 |
| POST /auth/web/refresh, /auth/mobile/refresh | 회전·재사용 감지, Web은 CSRF 필수, 모바일 쿠키 무시/거부 |
| POST /auth/logout, /auth/logout-all | 인증, 해당/전체 세션 폐기. 브라우저 쿠키 만료 |
| GET /auth/me, /auth/sessions | 인증된 본인 정보와 세션 메타데이터, 토큰 값 반환 금지 |
| DELETE /auth/sessions/{id} | 세션 owner 확인, 다른 계정 세션은 404 |
| POST /auth/password/change | 인증 + 현재 비밀번호, 성공 시 전체 세션 폐기 |
| POST /auth/password/reset-request | 제한된 익명, 존재 여부 무관 응답, 검증 이메일로만 발송 |
| POST /auth/password/reset-confirm | 제한된 익명, 만료/1회 소비, 성공 시 전체 세션 폐기 |
| 도메인 V2 API 및 AI | 인증 필수, owner는 principal에서만, 부모·자식 참조 검사 |
| legacy migration API | 인증 + 별도 증명·재인증·명시적 동의. W1에서 공개 자동 claim 금지 |

메서드/패스의 예외를 좁게 선언한다. `/auth/**` 전체 permitAll로 세션 목록·비밀번호 변경까지 열지 않는다. 일반화된 에러 코드를 사용하고 비밀번호/토큰을 응답·로그에 재출력하지 않는다.

### 스키마 제안 — 이번에는 생성하지 않음

- accounts: UUID, normalizedEmail unique, passwordHash, verifiedAt, status, createdAt, credentialVersion.
- sessions: UUID, userId, deviceLabel, createdAt, lastUsedAt, absoluteExpiresAt, revokedAt, familyId.
- access_credentials: tokenHash unique, sessionId, expiresAt. 요청마다 세션/계정 상태 확인.
- refresh_credentials: tokenHash unique, sessionId/familyId, expiresAt, consumedAt, replacedBy, revokedAt. 소비 기록은 family 만료까지 유지해 재사용 감지.
- one_time_tokens: type(verify/reset), tokenHash, userId, expiry, consumedAt. verify와 reset 토큰의 용도 혼용 금지.
- auth_rate_limits 및 security_events: 비밀값 없는 제한/감사 데이터. 계정 식별키에는 HMAC 등 개인정보 최소화.
- legacy_claims/id_mappings: migrationId, proven namespace, target account, one-time capability hash, mapping, state. 유일성은 DB로 보장.
- V2 도메인 ownerId/revision/deletedAt는 점진 도입. ownerId 없는 legacy 행은 격리하고 현재 로그인자에게 자동 귀속하지 않음.

## 3. 기존 데이터 마이그레이션 — 코드보다 먼저 확정

### A. 현재 APK의 로컬 데이터

1. 사용자 요청과 승인 없이 휴대폰 DB를 PC로 복사하지 않는다. 이번 작업에서는 접근하지 않았다.
2. 동일 applicationId/서명을 유지한 호환 앱에서 기존 SQLite를 그대로 열고, 새 필드는 추가 방식으로 migration한다. 앱 삭제·초기화·drop/recreate 금지.
3. 기존 저장소는 guest namespace로 유지. 처음 로그인한 계정으로 자동 귀속하지 않고 '이 기기의 기록을 이 계정으로 복사' 미리보기(종류·개수·충돌)를 제시한다. 선택과 재인증 후에만 진행.
4. 로컬 트랜잭션으로 migration job과 stable deviceId/원본ID→UUID 매핑 생성. 계정과 job 고정, 동일 payload hash 재전송 허용, 계정 전환 중 작업 정지.
5. 서버에서 새 UUID로 생성하고 관계 매핑(일정↔후기↔루틴↔대화)을 확인. 날짜가 같은 일기는 자동 덮어쓰기하지 않고 비교/사본 보존. 시간표 times를 단일 시간으로 축소하지 않는다.
6. 서버 ACK/개수·관계 검증 전 원본 삭제 금지. 완료 후에도 guest 원본 제거는 별도 사용자 선택이며 전환 실패 시 읽기 가능 상태 유지.
7. 같은 기기의 원본이 다른 계정으로 중복 이전되는 것은 자동 허용하지 않는다. 처음 선택한 소유권 기록을 유지하고 별도 명시적 export/import 경로로 처리한다.

로컬 기기를 소유했다는 사실은 이미 서버에 있는 임의 clientId 레코드의 소유권 증명이 아니다. 이 과정은 사용자가 제공한 로컬 데이터를 새로 복사하는 것이지 타 서버 자료를 가져오는 권한 부여가 아니다.

### B. 이전 MySQL 기록

- 설치 UUID만 입력하면 계정을 연결하는 endpoint를 만들지 않는다. 기존 UUID에는 신원 증명이 없으므로 안전한 무인증 자동 claim은 불가능하다.
- 초기 개인 개발 환경에서는 운영자가 사용자의 별도 승인 아래 식별한 범위만 대상으로, 계정·원본 namespace·기한을 묶은 짧은 1회 capability를 오프라인으로 발급하는 방안을 제안한다. capability도 DB에는 hash만 저장하고 claim은 재인증·원자 소비·unique mapping으로 보호한다.
- 검증할 수 없는 원본은 미귀속 상태로 보존한다. 임의 사용자에게 붙이거나 삭제하지 않는다. 운영자 판단/증빙 절차가 마련되지 않으면 이 경로는 비활성화한다.
- 과거 서버→기기 import된 항목은 source origin mapping으로 중복을 식별하고, 제목/날짜만으로 합치지 않는다.
- 실제 추출·백업·이전은 테스트와 별도의 사용자 승인 필요. 기존 서버 원본은 cutover 검증과 별도 정리 승인 전 삭제하지 않는다.

### C. 롤백

합성 DB로 migration을 먼저 검증. 실제 적용은 사용자 승인 후 암호화 백업·복구 검증·읽기 전용 cutover로 시작한다. 새 서비스 장애 시 guest/local CRUD를 유지하고 동기화만 중지한다. 이미 revision/계정 필드가 추가된 데이터에 구버전 서버 쓰기를 허용하지 않는다. 안전한 롤백은 신규 API 트래픽 중지와 읽기 전용 격리이며 무조건 schema downgrade가 아니다.

## 4. 위협 모델

[W1_THREAT_MODEL](W1_THREAT_MODEL.md) 참조. 가장 먼저 막을 것은 헤더 사칭, 계정 전환 시 outbox 오귀속, legacy claim 사칭, refresh 재사용이다. 외부 공개는 HTTPS/권한/메일/감사/복구 검증이 끝난 뒤 별도 승인한다.

## 5. 승인 후 구현 순서와 완료 기준

| 순서 | 구현 범위 | 통과 기준 |
|---|---|---|
| W1-A | 격리 테스트 DB, migration 파일, 계정·hash·메일 인터페이스 | 기존 DB 비접근, 알고리즘/파라미터 검사, 비밀번호 원문 미저장 |
| W1-B | 가입·메일 확인·로그인·시도 제한 | 일반화 응답, 동시 가입 unique, 제한 재시작/동시성 검증 |
| W1-C | access/refresh·세션·로그아웃·회전 | 만료·재사용·동시 회전·세션 owner·전체 폐기 검증 |
| W1-D | 변경/reset·감사·민감정보 마스킹 | reset 만료/중복/위조 Host 거부, 평문/토큰 로그 미노출 |
| W1-E | V2 owner 어댑터·default deny·CSRF/CORS | A/B 계정의 목록·상세·쓰기·삭제·부모 참조·AI에 대한 인증/인가 행렬 통과 |
| W1-F | migration dry-run/매핑 및 Android 인증 어댑터 | 원본 보존, 실패 후 재개, account switch, 기존 APK 로컬 CRUD 회귀 |
| 이후 W2 | 실제 동기화·Web 화면·객체 저장소 | W0 계약에 따른 별도 승인·검증. W1 로그인만으로 동기화 완료 표시 금지 |

### 테스트 계획

새 합성 계정 A/B, mock 메일/AI, 임시 DB만 사용. H2 단위/서비스 테스트에 더해 격리 MySQL 통합 테스트에서 unique·lock·rotation 경합을 확인한다. 실제 사용자 DB 연결 문자열이 들어오면 테스트 실행을 거부하는 환경 검사를 둔다.

필수 행렬: 무인증 401, 다른 계정 객체 404, role/owner 주입 거부, clientId 위조 무효, access 만료, refresh reuse family 폐기, logout 즉시 차단, reset 재사용/경합, CSRF 누락/외부 origin, 정확한 CORS, 로그 가짜 비밀 미노출, 회원탈퇴·정지계정 토큰 거부. 서버 장애/토큰 저장소 장애 시 fail closed도 검사한다.

Android 회귀: 오프라인 일정 CRUD, 같은 이름 묶음·요일별 시간표, 숨김 설정, 충돌 경고, 종료 알림·리마인드, 후기·일기, AI 실패 시 입력 보존, 기존 가져오기 중복 방지. 가짜 데이터로 앱 업데이트/SQLite migration 실패 복구/계정 전환 후 타계정 화면·알림 누출을 검사한다. 실기기 원본 추출이나 초기화는 하지 않는다.

코드 테스트 통과 후에도 HTTPS 종료점·쿠키 속성·이메일 실제 전달·운영 비밀 관리·백업 복구는 별도 운영 게이트다. 외부 서비스 계약/비용은 자동 승인된 것이 아니다.

## 6. 사용자 승인 요청

승인 대상은 **새 격리 DB에서 Spring Security 기반 opaque token 인증을 구현하고, guest 로컬 기록을 유지하며, legacy 자동 claim을 막는 W1-A~F 계획**이다. 코드/스키마 변경, 테스트용 DB 생성은 이 승인 후에만 진행한다. 실제 계정·사용자 데이터 이전과 외부 공개는 포함하지 않는다.

이메일 공급자·공개 도메인·운영 예산은 아직 미정이다. 승인 후 개발은 가짜 메일 어댑터로 시작할 수 있지만, 운영 재설정·회원가입 이메일 검증 완료라고 표시할 수 없다. 세션 수명 및 데이터 보존 기간은 제안값으로 설정화하고 운영 전 확정한다.

**승인 후 구현 결과:** Backend 기반과 H2 테스트는 완료했다. MySQL 통합 검증, migration 도구, Android 인증 어댑터 및 운영 환경 작업은 남아 있다. 실제 데이터 이전과 Web 구현에는 별도 승인이 필요하다.
