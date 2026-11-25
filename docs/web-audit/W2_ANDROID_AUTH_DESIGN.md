# W2 — Android 인증 연동 설계 초안

후속 갱신(2026-11-25): W1.1이 `/auth/verify-resend`와 `/auth/verify-recovery` 계약 및 격리 인증 서버를 제공한다. 재발급 토큰 소비에는 새 비밀번호가 필요하다. [계약·검증 결과](W11_IMPLEMENTATION_RESULTS.md), [QA 실행 방법](W11_AUTH_SERVER_RUNBOOK.md)을 우선한다. 아래 미정 항목 중 재발급/격리 서버 부분만 갱신되었고 Android 구현은 시작하지 않았다.

2026-11-25. 구현 전 문서. [W1 인수 검증 문제](W2_ACCEPTANCE_REVIEW.md)가 있어 아직 코드에 반영하지 않았다. W0의 오프라인 저장·계정별 격리와 W1의 opaque token 계약을 따른다.

## 사용자 흐름

- 기본 진입은 기존 캘린더. 로그인 없이 '기기에만 저장'으로 일정 CRUD를 계속 사용한다. 로그인 성공을 동기화 완료로 표시하지 않는다.
- 별도 계정 화면: 로그인 / 회원가입 / 이메일 인증 / 비밀번호 재설정. 기존 캘린더와 편집 중 입력을 유지한다.
- 회원가입: 이메일·비밀번호 입력, 202 이후 인증 안내. 자동 로그인하지 않는다. 인증 재발급 버튼은 W1 계약 확정 전 구현하지 않는다.
- 이메일 인증: 확정된 검증 토큰을 POST로 제출한다. 메일 링크 주소/앱 링크 도메인은 미정이다. 임의 custom scheme을 확정하거나 운영 토큰을 로그/클립보드에 출력하지 않는다. QA에서만 합성 토큰을 입력하는 흐름을 둘 수 있다.
- 로그인: token pair 수신 → refresh 안전 저장 → `/me` 확인 → 계정 세션 활성화. 서버에서 확인하기 전 이메일 문자열이나 클라이언트 입력 ID로 계정 저장소를 선택하지 않는다.
- 재설정: 요청은 일반화된 안내. 토큰과 새 비밀번호 제출 성공 후 로그인 화면으로 돌아간다. reset으로 자동 로그인하지 않는다.
- 변경: 현재 비밀번호와 새 비밀번호 제출. 성공하면 모든 세션이 폐기되므로 인증 정보를 지우고 재로그인을 안내한다.

## 토큰과 네트워크 경계

- `AuthApi`는 인증 요청만, `AccountApiClient`는 인증된 V2 요청만 담당한다. 기존 legacy import용 ApiClient와 base URL/헤더를 분리한다.
- Access Token은 메모리만 보관. Refresh Token은 Android Keystore의 AES-GCM 키로 암호화하여 앱 전용 백업 제외 저장소에 저장한다. 원문 비밀번호는 저장하지 않는다. KeyStore 키가 무효화되면 인증만 초기화하고 기록 DB는 보존한다. Keystore는 키 추출 위험을 낮추지만 기기 침해를 완전히 방어하는 기능은 아니다. [Android Keystore](https://developer.android.com/privacy-and-security/keystore)
- 저장 레코드는 버전, 검증된 서버 origin, accountId, session epoch와 암호문을 함께 관리한다. 원자 쓰기 실패 시 로그인 완료로 표시하지 않는다. 서버 origin 변경 시 토큰을 다른 서버에 보내지 않는다.
- HTTPS/호스트 검증을 유지한다. 테스트 인증서는 QA 전용 신뢰 설정에서만 사용한다. 모든 인증서를 신뢰하는 TrustManager나 hostname verifier를 만들지 않는다. 기존 `allowBackup=false`를 유지하고 토큰 저장소의 복원/기기 이전 제외도 확인한다. [Android Network Security Configuration](https://developer.android.com/privacy-and-security/security-config)
- 인증 토큰·인증 본문·이메일 검증 URL을 로그에 기록하지 않는다. 인증 요청은 cookie jar를 공유하지 않는다. 다른 origin으로 redirect하지 않으며 서버 URL의 허용 스킴/호스트를 검증한다.

## 갱신·만료·경쟁 처리

1. 앱 재시작 시 암호화 refresh를 읽고 한 번 갱신 후 `/me`를 확인한다. 오프라인이면 guest 기록은 계속 사용하고 서버 확인 대기 상태로 둔다.
2. 401 또는 access 만료 시 하나의 mutex/single-flight 갱신 작업을 공유한다. 늦게 도착한 이전 401은 token generation을 비교해 중복 refresh를 만들지 않는다.
3. 갱신 호출에는 자동 네트워크 재시도와 인증 재귀를 끈다. W1은 소비한 refresh를 재사용하면 세션 전체를 폐기한다.
4. 새 refresh를 원자 저장한 뒤 새 access를 공개한다. 요청 중 여부를 안전 저장하는 방안으로 프로세스 종료 후 예전 refresh 자동 재사용을 방지한다. 결과 불명/회전 저장 실패는 보수적으로 재로그인 처리한다.
5. 모든 요청은 시작 시 `(accountId, sessionEpoch)`를 캡처한다. 로그아웃/계정 전환 후 도착한 응답은 저장하거나 화면에 적용하지 않는다. 취소만으로 이 조건을 대신하지 않는다.
6. GET은 갱신 후 1회 재시도 가능. 서버가 인증 거부한 요청과 처리 여부가 불명인 통신 오류를 구분한다. 비멱등 생성/확인 요청은 timeout 뒤 자동 재전송하지 않는다. 현재 W1에는 일반 CRUD 멱등 키가 없다.

상태 구분: guest / authenticating / authenticated / offline-verification-pending / refreshing / reauthentication-required / signed-out. 400 입력 오류, 401 재인증, 403 권한 거부, 429 잠시 후 재시도, 503 인증 서비스 준비/장애를 구분한다. 일반 통신 장애를 비밀번호 오류로 표시하지 않는다.

## 로그아웃 및 로그인 유지

온라인 로그아웃은 서버 폐기 확인 후 토큰을 삭제한다. 확인 실패 또는 오프라인이면 로컬 토큰을 즉시 삭제하고 '이 기기에서는 로그아웃됨, 서버 세션 폐기는 확인되지 않음'을 표시한다. 작업·알림·화면에서 계정 데이터를 분리하고 다른 계정으로 응답이 넘어가지 않게 epoch를 증가시킨다. 만료된 access로 logout이 불가능하면 계약에 따라 단일 refresh 후 폐기하거나 서버 미확인 상태를 안내한다. 숨겨둔 refresh를 계속 보관하며 자동 폐기를 시도하지 않는다.

자동 로그인 실패·로그아웃·비밀번호 재설정은 기존 로컬 기록 삭제 사유가 아니다. 계정 기록 삭제와 로그아웃을 분리한다. 재로그인 이후 동일 계정임을 `/me`로 다시 검증한다.

## 일정 CRUD와 기존 데이터 보존

현재 일반 CRUD는 로컬 전용이다. 이를 서버 전용으로 교체하면 오프라인 사용 요구를 훼손하므로 단계적으로 확장한다.

| 단계 | 동작 |
|---|---|
| W2 인증 기반 | guest DB 그대로 유지, 계정 UI/인증 클라이언트 추가. 로그인만으로 기존 기록 upload/claim/import 하지 않음 |
| 계정 저장소 | 검증된 accountId별 새 로컬 저장소·repository·UI 데이터 범위. guest DB를 새 계정 DB로 rename하지 않음 |
| 계정 CRUD 연결 | accountId+localId→serverId 매핑과 충돌 정책 확정. 계정별 outbox와 로컬 변경을 한 트랜잭션에 저장 |
| 기존 기록 이전 | 별도 동의·합성 dry-run·백업/복구 검증 후 사본 이전, 원본 유지. 실제 이전은 별도 승인 |

guest 기록은 '기기 전용' 영역에 남기며 로그인한 계정의 서버 기록으로 오인시키지 않는다. 계정 DB의 내용은 타 계정 화면에 노출하지 않는다. ID 숫자나 날짜가 같다는 이유로 합치지 않는다. legacy import 경로는 신규 계정 클라이언트로 치환하지 않고 별도 유지/비활성 정책을 정한다. guest 기록을 인증된 AI에 보내는 것은 데이터 전송이므로 사용자가 선택한 문맥과 계정을 확인한 명시적 요청만 허용한다.

시간표 `times[]`와 서버 단일 시간 필드는 호환되지 않는다. 일정 ID 매핑, 루틴 회차·후기 연결, 요일별 시간, 자정 넘김, 같은 날 복수 슬롯이 모두 보존되는 계약 전에는 자동 업로드하지 않는다. W1에는 revision/outbox/tombstone이 없으므로 로그인만으로 양방향 동기화가 완성되었다고 표시하지 않는다.

## 구현 파일 제안 및 테스트 계획

추가 후보: `auth/AuthApi.kt`, `auth/AuthRepository.kt`, `auth/TokenStore.kt`, `auth/KeystoreTokenStore.kt`, `auth/AccountApiClient.kt`, `auth/AuthViewModel.kt`, `auth/AccountScreen.kt`. 초기 변경은 계정 메뉴 추가와 별도 인증 클라이언트에 제한한다. 기존 LocalStore schema 및 일정 저장 경로 변경은 별도 검증 단계로 분리한다.

검증할 항목:

- 계약 DTO, 가입/확인/재발급/재설정 오류 UX, 메일 미설정, 서버 origin 검증
- 동시 401 한 번 갱신, refresh 응답 유실/프로세스 종료/저장 실패, 무한 인증 재시도 차단
- 로그아웃 중 요청 완료, A→B 전환 중 늦은 A 응답 폐기, 토큰 로그·백업 제외
- Keystore 실제 기기/전용 에뮬레이터 암호화·키 무효화·삭제 검증
- guest CRUD, 요일별 시간표, 충돌 알림, 후기·일기·AI 실패 입력 보존 회귀
- 합성 업그레이드 DB 보존, 로그인만으로 원본 귀속·삭제·서버 업로드하지 않음

빌드는 OneDrive 밖 작은 소스 복사본과 별도 Gradle cache/output에서 수행한다. 실제 설치된 applicationId를 대상으로 instrumentation을 돌리지 않는다. 기존 QA applicationIdSuffix를 활용하되 사용자 기기 설치는 임의 실행하지 않는다. 위 항목은 계획이며 이번 턴의 통과 결과가 아니다.
