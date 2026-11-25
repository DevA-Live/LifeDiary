# W2 — W1 인수 검증

후속 갱신(2026-11-25): W1.1에서 B01 복구 결함을 수정하고 B04 격리 HTTPS/H2 서버의 시작·검증·종료를 확인했다. 기존 42개 + 신규 8개 통과. [W1.1 결과](W11_IMPLEMENTATION_RESULTS.md) 참고. 아래는 수정 전 인수 스냅샷이며 B02/B03과 Android 연동은 여전히 남아 있다.

2026-11-25. 판정: **W1 기존 테스트 통과, W2 전체 연동 착수 조건 미충족**.

사용자 지시인 “W1 검증에서 문제가 발견되면 W2 구현을 무리하게 진행하지 말고 먼저 보고”에 따라 Android/Backend 제품 코드는 변경하지 않았다. W2 설계 초안은 [W2_ANDROID_AUTH_DESIGN](W2_ANDROID_AUTH_DESIGN.md)에 기록했다.

## Git 및 변경사항 확인

- 저장소 루트: `C:/Users/USER/OneDrive/문서/ChatGPT/MAKE.DIARY 2`.
- 브랜치 `master`, 커밋 없음. `git log -1`은 최초 커밋이 없다는 오류를 반환한다.
- `Android-Install/`, `LifeDiary-current/`, `LifeDiary/` 전체가 untracked. 따라서 Git diff로 W1 전후를 검증하거나 W1 커밋으로 되돌릴 수 없다. 별도 초기화·자동 커밋·파일 삭제는 하지 않았다.
- 현재 기능 소스는 `LifeDiary-current`. 다른 `LifeDiary` 복사본을 최신으로 간주하지 않았다.
- W1 결과 문서와 auth 패키지 14개 파일, pom, API 어댑터, 보안 필터, 테스트 설정/테스트를 확인했다. W0 문서는 구현 전 설계 스냅샷이고 W1 결과가 현재 구현 상태다.

## 실제 실행한 검증

OneDrive 밖 임시 디렉터리에 `backend/pom.xml`과 `backend/src`만 복사했다. target, .tools, .env, 실제 DB, 사용자 파일은 복사하지 않았다. 기존 캐시를 사용한 Maven offline `test`를 실행했으며 서버 소켓·MySQL·Ollama·메일 서비스는 실행하지 않았다.

검증 디렉터리:

`C:/Users/USER/AppData/Local/Temp/lifediary-w2-acceptance-d0c25a0c7bf94aa59a89de92004a3653`

초기 sandbox 임시 폴더가 별도 실행에서 보이지 않아 첫 실행 시도는 Maven 진입 전에 중단되었다. 이후 위의 일반 임시 폴더에서 복사와 실행을 함께 수행해 성공했다. 파일 접근 실패를 테스트 성공으로 계산하지 않았다.

| 검증 | 결과 |
|---|---|
| W1 인증·권한 통합 테스트 | 기존 19개 통과 |
| 기존 Backend 회귀 | 23개 통과 |
| 추가 가입 복구 문제 재현 | 1개 통과: 문제 상황이 실제 발생함을 확인하는 characterization test |
| 합계 | 43개, 실패 0, 오류 0, skip 0, Maven exit 0 |
| Android 빌드·기기 회귀 | 미수행. 제품 코드 변경/설치 없음 |
| 실제 TLS·메일·MySQL 통합 | 미수행 |

추가 테스트의 통과는 문제가 해결되었다는 뜻이 아니다. 임시 `AuthIntegrationTest.w2AcceptanceExpiredVerificationHasNoRecoveryPath`가 아래 현재 동작을 검증한다. 보고서 원본은 임시 폴더의 `target/surefire-reports/`, 로그는 `acceptance.log`다. 합성 `example.test` 계정과 H2 인메모리 DB만 사용했다.

## 인수 문제와 위험

### W2-B01 — 만료된 이메일 인증 복구 불가

우선순위 높음 / 합성 데이터로 재현 / W1 결과 문서의 재발급 미구현 항목을 실제 흐름으로 확인.

1. `/auth/register` → 202, VERIFY 메일 1회.
2. 테스트 DB에서 해당 검증 토큰 만료 시각을 과거로 설정.
3. `/auth/verify` → 401.
4. 같은 이메일로 `/auth/register` → 202이지만 추가 VERIFY 발송 없음.
5. `/auth/reset-request` → 202이지만 RESET 발송 없음.
6. `/auth/mobile/login` → 401, 계정은 계속 미검증.

원인: `AuthService.register`는 이미 존재하는 이메일이면 그대로 반환한다. `requestReset`은 verified 계정에만 발송한다. 만료/분실된 검증 메일을 재발급하는 API가 없다. Android에서 '메일 다시 받기'를 만들 계약이 없는 상태다.

선행 조치 제안: 제한된 인증 메일 재발급 계약, 계정 존재를 드러내지 않는 응답, 이전 검증 토큰 처리, 중복/동시 요청, 메일 실패 및 비밀번호 선점 방지 정책을 Backend에서 먼저 확정·테스트한다. 단순히 미검증 계정의 비밀번호를 익명 재가입으로 덮어쓰지 않는다.

### W2-B02 — 시간표 데이터 형식 불일치

우선순위 높음 / 정적 확인 / API로 왕복하면 손실 가능한 구조이며 실제 데이터로 실험하지 않음.

Android `TimetableModels.kt`의 `RoutineInput.times`는 요일별 개별 시간을 저장한다. Backend `RoutineController.Input`과 V2 어댑터는 daysMask 및 단일 startMinute/endMinute만 받는다. 예를 들어 화요일 15:00–16:15, 목요일 16:30–17:15를 하나의 과목으로 보존할 수 없다. 인증을 붙여도 이 불일치는 해결되지 않는다.

선행 조치: 반복 DTO/회차 식별자를 확장해 무손실 왕복을 검증하거나, W2에서 시간표 전송은 명시적으로 보류하고 로컬에 유지한다. 현재 DTO를 그대로 전체 동기화에 사용하지 않는다.

### W2-B03 — 공용 로컬 DB와 계정별 데이터 경계 없음

우선순위 높음 / 정적 확인 / 아직 다중 계정 UI가 없으므로 현재 계정 간 유출이 실행 재현된 것은 아님.

`LocalStore`는 `life-diary.db` singleton이고 documents 기본키는 `(kind,id)`. accountId가 없다. `ScheduleViewModel.save/delete/refresh`는 이 로컬 저장소에서 동작한다. `importServer`의 가져오기 표식도 계정 없는 `kind:id`다.

API 경로 변경이나 로그인 성공만으로 로컬 기록을 로그인한 계정 소유로 간주하면 안 된다. 로그인 직후 자동 업로드, 서버 목록으로 로컬 교체, 로그인마다 DB 초기화는 금지한다. 기기 전용 기록과 계정별 저장소를 분리하는 설계 및 별도 이전 동의가 선행되어야 한다.

### W2-B04 — 실제 Android가 연결할 인증 테스트 서버 없음

현재 Android 기본 주소는 HTTP `10.0.2.2:8080`. W1은 HTTPS만 허용하고, 메일 기본 어댑터는 503으로 실패한다. DB 경계는 인메모리 H2만 허용하지만 H2는 test scope다. W1 JAR를 기존 서버에 덮어써서 인증 테스트 서버로 사용할 수 없다.

이는 W1에서 이미 공개한 제한이다. 격리된 테스트 launcher + TLS + 테스트 전용 메일 수신/합성 계정 장치가 필요하다. 실제 메일 공급자나 외부 서비스 공개가 필수인 것은 아니다. 운영 계정/DB에 연결하거나 HTTPS 검사·인증서를 무시해서 해결하지 않는다.

## Android 의존성과 API 차이

| 기능 | 현재 Android | W2에서 필요한 처리 |
|---|---|---|
| 일정 CRUD | LocalStore, 서버 비접속 | 오프라인 유지. 계정 API 어댑터와 저장소 분리 후 단계 전환 |
| 과거 기록 가져오기 | X-Client-Id + legacy API, 명시적 import | 새 인증 API와 분리. 설치 UUID로 계정 claim 금지, 자동 실행 금지 |
| 시간표 | 로컬 times 배열 | B02 해결 전 업로드 금지 |
| 후기·일기·대화 | DeviceJournal + LocalStore | 계정별 namespace 및 전환 중 응답 격리 필요 |
| AI 요청 | `/api/ai/device/chat`, `/draft` | 별도 인증 클라이언트로 `/api/v2/ai/device/...`, Bearer 필요 |
| 인증 | 없음 | `/api/v2/auth` 클라이언트 신규. X-Client-Id와 인증 혼용 금지 |
| 서버 주소 | 공통 HTTP BuildConfig | 별도 검증된 HTTPS auth origin. legacy 설정 일괄 치환 금지 |

W1 계약: mobile/login 입력 `{email,password}`, 결과 `{accessToken,refreshToken,expiresIn:600}`. mobile/refresh 입력은 `{token}`이며 `refreshToken` 필드명이 아니다. 계정 ID는 `/me`의 `id`로 확인하며 owner 입력으로 전달하지 않는다. access는 opaque 문자열이므로 JWT처럼 decode하지 않는다. 공통 register/verify/reset endpoint는 mobile 경로 아래가 아니다.

## 다음 순서

1. W1 재발급/복구 API 보완 및 격리 테스트 서버 계약 확정.
2. W2 설계의 '기기 전용 기록 유지, 인증 UI/클라이언트 분리' 범위를 적용.
3. accountId/세션 세대 기준 비동기 작업 격리와 credential 저장·폐기를 테스트.
4. 시간표 무손실 계약과 ID mapping/충돌 정책을 확인한 뒤 계정 CRUD/동기화를 별도 전환.

이번 결과는 W2 1단계 인수 검증 및 2단계 초안이다. **3단계 Android 인증 구현은 사용자 지정 중단 조건에 따라 미착수**다. 실제 DB·기존 사용자 데이터·기존 APK·운영 서버는 변경하지 않았다.
