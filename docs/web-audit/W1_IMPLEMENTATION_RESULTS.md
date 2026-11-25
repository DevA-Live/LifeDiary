# W1 인증 기반 구현 결과

기준일: 2026-11-24. 대상: `LifeDiary-current/backend`.

## 승인 범위와 데이터 보호

이번 작업은 계정·인증 기반을 **격리된 테스트 환경에 구현**한 것이다. 실제 사용자 DB, Android SQLite, 이메일 계정, 휴대폰 데이터에는 접근하지 않았다. MySQL·기존 Backend·Ollama를 시작하거나 교체하지 않았으며 외부 공개·실제 데이터 이전·Web 화면·Android 로그인 화면은 진행하지 않았다.

`IsolatedDatabaseBoundary`는 데이터소스 빈 생성 전에 인메모리 H2 URL만 허용한다. 파일 H2, TCP H2, MySQL, INIT 확장 및 별도 JNDI 데이터소스는 거부한다. 테스트 클래스는 각각 `w1`, `diary`, `journal`, `routines`라는 새 H2 메모리 DB를 사용하고 `create-drop`으로 합성 스키마를 만든다. 실제 스키마를 수정하는 migration은 실행하지 않는다. H2는 test scope이므로 생성한 JAR는 현재 운영 배포용이 아니다.

**기존 서버에 새 JAR를 덮어쓰면 안 된다.** 새 빌드는 HTTP와 구형 무인증 `/api/...` 접근을 거부한다. 이 영향은 구현 전에 보고했다. 설치된 Android 앱과 기존 실행 서버는 그대로 두었다. Android 코드·빌드 설정 40개는 W0 조사 시점 SHA-256과 모두 일치한다. 이번에는 APK 빌드·설치·실기기 회귀를 수행하지 않았고, Android 인증 연동이 완료되었다고 표시하지 않는다.

## 구현 내용

| 영역 | 현재 구현 |
|---|---|
| 가입·이메일 검증 | 정규화된 이메일 unique, 일반화된 202 응답, 24시간 단일 사용 검증 토큰. 메일 인터페이스 제공, 테스트에서만 가짜 발송 |
| 비밀번호 | Argon2id: memory 19,456 KiB, iterations 2, parallelism 1, salt 16 bytes, hash 32 bytes. 신규/변경 15~128자 |
| 로그인 | 검증·활성 계정만 허용. 없는 이메일도 dummy hash 검증. 클라이언트 role/verified/userId로 권한을 부여하지 않음 |
| Access | 무작위 32 bytes opaque token, 유효기간 10분. 원문 대신 SHA-256 저장. 매 요청 계정 활성·세션 폐기·만료 검사 |
| Refresh | 무작위 32 bytes, 매 사용 회전. 유효기간 최대 7일, 세션 절대 수명 30일. 이미 소비한 토큰 재사용 시 해당 세션 전체 폐기 |
| 로그아웃 | 현재 세션 또는 모든 세션 즉시 폐기. 세션 조회·본인 세션 개별 폐기 |
| 변경·재설정 | 현재 비밀번호 확인 후 변경. 재설정 토큰 15분/단일 사용. 완료 시 모든 세션 및 미사용 일회성 토큰 폐기 |
| 경쟁 요청 | 계정 행 비관적 잠금, 잠금 후 토큰·계정 재조회. 동시 refresh/reset 단일 소비 |
| 시도 제한 | DB 행 잠금으로 IP·정규화 이메일 기준 제한. 식별자는 HMAC-SHA256. 로그인 이메일당 10회/15분, 작업별 IP당 60회/15분. 성공한 시도도 횟수에 포함 |
| 감사 | 고정 이벤트 코드·결과·시각·선택적 계정/세션 UUID만 저장. 비밀번호·원문 토큰·이메일·본문·IP 원문 미저장 |
| 데이터 권한 | `/api/v2` 어댑터가 인증 principal의 계정 UUID를 기존 도메인 서비스에 전달. `X-Client-Id` 또는 JSON 소유자 ID 무시 |
| 기본 차단 | 익명 허용 인증 endpoint 외 V2 인증 필요. legacy API와 관리자 경로는 로그인한 사용자도 거부 |
| 웹 보호 | `__Host-ld_access`, `__Host-ld_refresh`: Secure/HttpOnly/SameSite=Lax/Path=/, Domain 없음. Origin 정확 비교, CSRF 검사. Bearer와 쿠키 동시 사용 거부 |
| 오류·로그 | 인증 DTO의 toString 비식별화, 고정 오류 코드, binding error/stacktrace 응답 제외. SQL 오류·bind 로그 억제. 민감값 테스트 수행 |

세션·토큰 수명은 현재 코드 상수다. 운영 정책 확정과 설정화는 배포 전 작업이다. 보안 관리자 역할이나 관리자 API는 추가하지 않았다.

## API 계약

공통 prefix: `/api/v2/auth`. JSON 요청에는 아래 필드만 의미가 있다.

| Method / path | 입력 / 결과 |
|---|---|
| POST `/register` | `{email,password}` → 202. 실제 확인 메일 전송 설정 필요 |
| POST `/verify` | `{token}` → 204 |
| POST `/mobile/login` | `{email,password}` → `{accessToken,refreshToken,expiresIn}` |
| POST `/mobile/refresh` | `{token: refreshToken}` → 새 token pair |
| GET `/web/csrf` | CSRF 쿠키와 `{token,headerName}`. Access/Refresh를 응답 본문으로 노출하지 않음 |
| POST `/web/login` | `{email,password}` + Origin/CSRF → 204 및 인증 쿠키 |
| POST `/web/refresh` | Refresh 쿠키 + Origin/CSRF → 204 및 새 인증 쿠키 |
| GET `/me`, `/sessions` | 본인 계정 또는 본인 세션 목록 |
| DELETE `/sessions/{id}` | 본인 세션만 폐기; 타 계정은 404 |
| POST `/logout`, `/logout-all` | 현재/전체 세션 폐기; 웹 쿠키 삭제 |
| POST `/password` | `{currentPassword,newPassword}` → 204, 모든 세션 폐기 |
| POST `/reset-request` | `{email}` → 202, 계정 유무와 관계없이 빈 응답 |
| POST `/reset` | `{token,password}` → 204, 모든 세션 폐기 |

모바일 후속 요청은 `Authorization: Bearer <accessToken>`. 웹은 같은 HTTPS origin의 쿠키로 인증한다. 웹 변경 요청에는 설정한 Origin과 `X-XSRF-TOKEN`이 필요하다. CSRF 쿠키는 자바스크립트가 읽을 수 있지만 인증 쿠키는 HttpOnly다. 교차 origin CORS 허용은 열지 않았다. 추후 Web 배포에서 같은 origin reverse proxy 구성을 우선한다. 현재 reverse proxy/TLS 서버는 구축하지 않았다.

데이터 endpoint: `/api/v2/schedules`, `/diaries`, `/routines`, 일정별 `/review`, `/ai/conversations`, `/ai/chat`, `/ai/proposals/{id}/confirm`, `/ai/diary-draft`, `/ai/device/chat`, `/ai/device/draft`. 기존 비즈니스 검증과 소유권 검사 로직을 재사용한다. 여행·사진·파일·노트북 동기화 API는 이번에 구현하지 않았다.

## 코드 구조

`backend/src/main/java/com/lifediary/auth/`:

- `AuthModels`, `AuthRepositories`: 계정·세션·토큰·일회용 토큰·감사·시도 제한 저장 구조. 인증 엔티티를 API 응답으로 직렬화하지 않는다.
- `AuthService`: 가입, 검증, 로그인, 회전, 폐기, 비밀번호 처리와 트랜잭션.
- `TokenSecrets`: 암호학적 난수와 token digest.
- `AuthSecurity`: HTTPS·Origin·CSRF·인증 필터·기본 접근 차단·Argon2 설정.
- `AuthController`, `AuthErrors`, `AuthFailure`: 외부 계약과 민감정보 없는 오류 응답.
- `AuthThrottle`, `AuthAuditService`: 요청 제한과 보안 이벤트.
- `AuthMail`: 이메일 전달 경계. 기본 구현은 503으로 실패하며 실제 발송하지 않는다.
- `AccountDataController`, `AccountAiController`: 인증 계정에서 기존 일정·기록·AI 로직으로 연결.
- `IsolatedDatabaseBoundary`: 실제 DB 연결을 막는 W1 실행 경계.

테스트: `backend/src/test/java/com/lifediary/auth/AuthIntegrationTest.java`와 합성 설정 `backend/src/test/resources/application.properties`. 기존 세 API 테스트의 filter를 끈 것은 **도메인 회귀 테스트 유지용**이며, 인증 통과의 근거로 사용하지 않는다. 새 인증 테스트는 실제 Spring Security filter chain을 통과한다.

## 테스트 결과

2026-11-24 최종 `mvn verify` 종료 코드 **0**. **42개 통과, 실패 0, 오류 0, skip 0**: 새 인증·보안 통합 테스트 19개 + 기존 Backend 회귀 23개. JAR 패키징도 완료했다. MockMvc는 TLS 소켓을 열지 않고 secure request를 시뮬레이션한다. AI/메일은 mock, 계정은 `example.test` 합성 주소만 사용한다.

검증 항목:

- 가입·이메일 확인·미확인 로그인 거부·비밀번호 hash·권한 주입 무효·민감값 로그 미노출
- Access/Refresh/세션 만료, 정지 계정 거부, 현재/전체 세션 로그아웃 및 개별 폐기
- Refresh 회전·재사용 시 family 폐기·동시 refresh 단일 성공
- 비밀번호 변경·reset 만료·단일 사용·동시 reset·전체 세션 폐기
- 로그인 제한·동시 제한·동시 중복 가입 시 기존 비밀번호 보존
- 다른 계정 일정 상세/수정/삭제/후기·일기·루틴·대화/제안 참조 차단
- legacy API·익명 API·HTTP 차단, Origin/CSRF/쿠키·Bearer 분리, 실제 CSRF 쿠키 왕복
- 메일 전달 실패 시 가입 rollback, 비격리 DB URL 거부
- 기존 backend 일정·일기·루틴·AI 정책/날짜/기기 AI 단위 회귀

재실행은 Java 21 + Maven에서 프로젝트 루트 기준 `mvn -f backend/pom.xml verify`. Maven 저장소 경로를 지정해야 하는 환경이면 `-Dmaven.repo.local=<개발용 Maven cache>`를 추가한다. `.env`나 기존 DB/AI 서버 실행은 필요 없다. 테스트 보고서는 `backend/target/surefire-reports/`, 합성 로그는 `backend/w1-test.log`에 생성되며 Git ignore 대상이다. 실패 시 MockMvc가 합성 요청을 출력할 수 있으므로 테스트에 실제 토큰을 넣지 않는다.

## 미해결 위험 및 공개 전 필수 조건

| 위험도 | 항목 | 재현 가능성 / 검증 상태 | 다음 조치 |
|---|---|---|---|
| 높음: 배포 차단 | 실제 MySQL 통합·버전별 schema migration·복구 미검증 | H2의 unique/lock/동시성만 재현. MySQL 및 다중 서버 검증 없음 | 별도 격리 MySQL에서 migration/rollback/lock 검증. 실제 데이터 이전은 별도 승인 |
| 높음: 배포 차단 | 메일·HTTPS 인프라 없음 | 메일 없을 때 503/rollback 검증. 실제 전달/TLS/브라우저 검증 없음 | 비용·공급자·도메인 승인, 링크를 고정 origin으로 생성, 실제 발송·TLS·프록시 로그 검증 |
| 높음: 호환성 | 기존 APK가 인증 V2를 사용하지 않음 | 소스 검사로 legacy endpoint 사용 확인. 새 서버 교체 시 HTTP/인증 차단 | 기존 서버 유지. 별도 Android 인증 어댑터·Keystore·계정 전환 격리와 회귀 후 전환 |
| 중간 | 이메일 존재 timing 추측·검증 메일 재발급 UX | 응답 본문 일반화. 실제 SMTP 지연 측정과 timing 균등화, 미검증 가입 재발급 미구현 | outbox 발송·일반화 응답·제한된 검증 재발급 설계 |
| 중간 | 비밀번호 유출 목록 검사 없음 | 15~128자/Argon2만 구현. 알려진 유출 비밀번호도 길이가 맞으면 허용될 수 있음 | 무료 로컬 blocklist와 테스트 추가, MFA/복구 정책 검토 |
| 중간 | 요청/계정/감사/토큰 저장 용량 고갈 | Content-Length 1 MiB 검사만 존재. chunked 본문 전량 제한·분산 방어·retention 없음 | 프록시/서블릿 실제 읽기 제한, 만료 데이터 정리, IP/계정 정책 부하 검증 |
| 중간 | 회전 응답 유실 후 재로그인 | 이전 refresh 재사용은 공격 여부와 무관하게 family 폐기; 테스트로 재현 | 클라이언트 refresh 직렬화, 실패 UX. 임의 grace 재사용 허용 금지 |
| 중간 | 장애·운영 감시 미검증 | 토큰 저장소 의존. DB 장애/재시작/대량 부하/메일 중복 전송 복구 시나리오 미검증 | 장애 주입, outbox, 감사 보존·경보, 보안 의존성 검사·백업 복구 |
| 범위 외 | Web XSS·계정 전환·파일/여행 소유권·동기화·탈퇴 | 해당 클라이언트/API/서비스가 이번 단계에 없음 | 구현 전 W0 정책에 따라 별도 설계·승인·테스트 |

`AUTH_RATE_SECRET` 및 `AUTH_WEB_ORIGIN`은 운영 기본값을 두지 않는다. 테스트에 공개된 문자열은 테스트 전용이며 운영에 재사용하면 안 된다. 운영 secret 관리·회전·DB 최소 권한·감사 저장소 권한·취약점 스캔이 완료된 것으로 간주하지 않는다.

## 기존 데이터 마이그레이션 방안 유지

기기 데이터는 guest 로컬 원본으로 보존한다. 향후 로그인과 데이터 이전 동의를 분리하고, 기기·계정·원본 ID 매핑 및 멱등 업로드를 도입한다. 기존 설치 UUID는 인증 증거가 아니므로 클라이언트가 해당 UUID를 제시하는 것만으로 서버 데이터를 가져오는 endpoint는 만들지 않았다. 서버 기존 기록은 미귀속으로 보존하며 별도 신원 확인·백업·승인 없는 일괄 귀속을 금지한다.

상세 설계는 `W1_IMPLEMENTATION_PLAN.md`의 마이그레이션 절을 따른다. 이번에는 실제 이전뿐 아니라 Android 인증 어댑터 및 데이터 migration dry-run 도구도 구현하지 않았다. 웹/동기화와 관련된 승인 범위를 확장하지 않았다.
