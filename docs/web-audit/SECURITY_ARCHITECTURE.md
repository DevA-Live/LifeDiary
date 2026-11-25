# W0/W1 — Security Architecture

2026-11-24. 현재: 정적 조사만 수행. 아래 수명·한도는 승인 대상 설계값이며 구현 사실이나 규정 요구치가 아니다.

## 현재 기반과 유지할 부분

`backend/pom.xml`에는 Web/JPA/Validation이 있고 Spring Security 의존성과 사용자/비밀번호/세션 모델은 없다. `ScheduleController`, `JournalController`, `RoutineController`, `AiController`는 X-Client-Id를 받아 조회 범위를 제한한다. 이 소유권 조회 패턴은 유지할 가치가 있지만 식별 헤더는 인증 수단이 아니다. `DeviceAiController`는 헤더 없이도 입력에 기반한 AI 처리가 가능하다.

`application.properties`의 loopback 바인딩, `OllamaGateway`의 로컬 호스트 제한, 환경변수 기반 DB 비밀번호, Android 기기 내부 저장 및 명시적 AI 변경 승인은 유지한다. 외부 공개를 위해 단순히 바인딩을 0.0.0.0으로 바꾸는 방안은 채택하지 않는다.

## 인증 권장안

### 계정·비밀번호

- 이메일 확인된 계정 + 비밀번호로 시작. 정규화 정책을 고정하고 unique 검사를 DB에서도 수행한다. 이메일 별칭을 추측해 합치지 않는다.
- 비밀번호는 Argon2id + 라이브러리 생성 개별 salt. 최소 후보 m=19MiB, t=2, p=1에서 운영 장비 부하를 측정해 상향. 인코딩 문자열에 알고리즘/파라미터를 포함해 로그인 시 재해시 가능하게 설계. 평문·복호화 가능한 비밀번호 저장 금지. [OWASP Password Storage](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html)
- 제품 정책 초안: 15~128자, Unicode/공백 허용, 임의 trim·절단 금지, 흔한/유출된 비밀번호 차단, 붙여넣기 허용. 사용자 존재 여부가 로그인 실패 메시지·응답 시간으로 쉽게 드러나지 않도록 dummy hash 검증 및 일반화한 응답 사용.

### Access/Refresh 정책

초기 단일 Spring 서비스에는 JWT를 필수로 도입하지 않고 **고엔트로피 opaque token + 서버 세션 저장소**를 우선 제안한다. 매 요청에서 만료·계정 상태·세션 폐기를 확인하므로 로그아웃 즉시 차단이 명료하다. 장기적으로 여러 서비스가 생기면 JWT 도입과 키 회전을 다시 평가한다.

| 항목 | 제안 |
|---|---|
| Access Token | CSPRNG 32바이트 이상, 10분 만료, DB에는 SHA256 해시만 저장 |
| Refresh Token | CSPRNG 32바이트 이상, 매 사용 회전, idle 7일/absolute 30일 |
| 세션 | 계정·기기·token family·발급/만료/폐기·마지막 사용 기록, 사용자별 목록·개별/전체 로그아웃 |
| 회전 | DB 잠금 또는 원자 CAS로 한 번만 성공. 이전 토큰 소비와 새 토큰 저장을 한 트랜잭션으로 처리 |
| 재사용 | 이미 소비된 refresh가 다시 사용되면 그 family 및 연결된 access 폐기, 보안 이벤트 기록, 재로그인 |
| 병렬/유실 | 클라이언트 single-flight 갱신. 응답 유실 시 소비된 refresh를 자동 반복하지 않고 재로그인. W1에서는 재사용 허용 grace window를 두지 않음 |
| 로그아웃 | 서버 토큰/세션 폐기 + 클라이언트 삭제. 오프라인 로그아웃은 즉시 로컬 삭제하되 서버 폐기 미확인 표시 |
| 비밀번호 변경/재설정 | 성공 트랜잭션에서 전체 세션 폐기, 기존 reset 토큰 무효화, 재로그인 요구 |

무작위 토큰 해시는 비밀번호 해시와 다르다. 충분한 엔트로피의 토큰 조회용 SHA256을 사용자 비밀번호 저장 방식에 적용해서는 안 된다. Refresh rotation과 재사용 감지 원칙은 [RFC 9700 §4.14](https://www.rfc-editor.org/rfc/rfc9700.html#section-4.14)에 근거하며, 이 안 자체를 완전한 OAuth 서버 구현으로 부르지 않는다.

### 클라이언트별 저장

- Android: access는 메모리, refresh는 Keystore가 보호하는 키로 암호화한 앱 전용 저장소. 비밀번호 저장 금지. 로그아웃/계정 전환 시 계정별 작업 중지·토큰 삭제. 평문 SharedPreferences에 refresh를 넣지 않는다.
- Web: 같은 origin의 `/api/v2` 권장. access/refresh는 각각 `__Host-ld_access`, `__Host-ld_refresh`, Secure/HttpOnly/SameSite=Lax/Path=/, Domain 없음. HttpOnly 쿠키 대신 localStorage에 장기 토큰 저장하지 않는다. 토큰을 URL에 넣지 않음.
- Browser/Android 인증 진입점을 분리해 브라우저 응답에 refresh JSON을 노출하지 않는다. 쿠키 인증과 Authorization bearer가 동시에 있으면 거부하여 서로 다른 계정이 혼용되지 않게 한다. Android 엔드포인트는 쿠키를 인증 수단으로 사용하지 않는다.

### 변경·재설정

비밀번호 변경은 로그인 + 현재 비밀번호 재확인. 재설정 요청은 계정 존재 여부와 무관한 응답. 검증된 이메일로만 15분 유효 1회용 CSPRNG reset 토큰 전달, 서버에는 해시 저장. 요청 Host가 아닌 고정 allowlist origin으로 링크 생성. GET 링크 열람만으로 소비하지 않고 새 비밀번호 제출 시 원자 소비, 동시 사용 차단. 재설정 페이지는 제3자 스크립트 없음·Referrer-Policy no-referrer·로그 토큰 마스킹. 재설정 후 자동 로그인하지 않음. [OWASP Forgot Password](https://cheatsheetseries.owasp.org/cheatsheets/Forgot_Password_Cheat_Sheet.html)

운영 이메일 전달 수단은 미선정이다. 개발 테스트용 MailSink와 실제 전달 어댑터를 분리하며 이메일 발송 검증 전 운영 재설정 기능을 완료로 표시하지 않는다. 인증코드를 API 응답이나 운영 로그로 대신 제공하지 않는다.

### 시도 제한

초기안: 계정 식별자 HMAC 기준 15분 5회 실패 후 점진 지연, IP 기준 15분 30회, 재설정 계정별 시간당 3회. 가입·메일 검증·AI에도 별도 한도. 영구 계정 잠금으로 타인이 서비스 거부를 유도하지 않게 한다. 여러 인스턴스/재시작에도 유지되는 저장소 사용, 제한 저장소 장애 시 인증·reset 요청은 보수적으로 차단. 최종값은 NAT 공유 사용자/부하 테스트로 조정한다.

## 인가

ownerId는 인증 principal에서만 유도한다. 모든 읽기/쓰기/삭제/목록/검색/내보내기/서명 URL/복구에 `id AND ownerId` 조건 사용. 자식 ID를 바꿔서 다른 부모에 연결할 수 없도록 부모·자식 소유권을 함께 검사한다. 다른 계정 리소스는 일관된 404; 미인증은 401. UUID나 숨긴 UI는 권한 검사를 대신하지 않는다. [OWASP IDOR](https://cheatsheetseries.owasp.org/cheatsheets/Insecure_Direct_Object_Reference_Prevention_Cheat_Sheet.html)

가입 DTO의 role/ownerId/status는 바인딩하지 않는다. 일반 가입자는 USER만 가능. W1에는 관리자 UI를 만들지 않으며 운영자 역할이 필요할 때 별도 계정·MFA·추가 감사·재인증을 요구한다. 소유자 없는 이전 레코드는 NULL owner를 현재 로그인자로 자동 간주하지 않는다.

## Web·통신

- 운영 HTTPS 필수, TLS 종료 프록시 뒤 Backend는 사설/loopback. MySQL/Ollama는 인터넷 비공개. Forwarded 헤더는 신뢰한 프록시만 허용. 배포 환경의 실제 TLS 설정은 이번 조사에서 미검증.
- 기본 같은 origin으로 CORS 필요성을 줄인다. 별도 origin이 필요하면 정확한 HTTPS origin allowlist, credentials 사용 시 wildcard 금지. Origin 검사는 계정 인가를 대신하지 않는다.
- 쿠키 인증의 로그인·갱신·로그아웃·변경 요청은 CSRF 토큰 및 Origin 검증. 익명 CSRF 발급 후 로그인 시 회전. Android bearer 전용 경로만 쿠키 인증을 명시적으로 거부한 조건에서 별도 CSRF 정책 적용. 전체 CSRF 비활성화 금지. [Spring Security CSRF](https://docs.spring.io/spring-security/reference/features/exploits/csrf.html)
- 사용자 일기/노트/AI 답변은 기본 plain text로 렌더링. Markdown 확장 시 raw HTML 차단과 검증된 sanitizer. 파일명·에러 메시지도 동일하게 escape.
- CSP 초안 `default-src 'self'; script-src 'self' 'nonce-...'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'`. 파일 표시 origin은 필요한 것만 추가, unsafe-inline/eval 금지. CSP는 XSS 필터의 대체가 아님.
- 인증 응답·개인 본문은 Cache-Control no-store, Service Worker는 개인정보 API를 무조건 캐시하지 않음. 웹 캐시는 계정별 분리·로그아웃 정리.

## 저장·운영

비공개 bucket, 짧은 서명 URL, 객체마다 소유권 검사, 파일 내용/형식/길이 검사, 악성 파일 격리는 [STORAGE_ARCHITECTURE](STORAGE_ARCHITECTURE.md). 저장 암호화와 TLS를 적용하고 키는 앱 번들/Git가 아닌 비밀 관리 환경에 둔다. 이는 E2EE가 아니며 서버 처리자는 권한 범위 내 평문을 처리한다. AI에 필요한 기록만 전송한다.

운영 앱 DB 계정은 필요한 테이블 SELECT/INSERT/UPDATE/DELETE만, DDL 계정은 별도. 현재 Start-Local의 GRANT ALL은 개발용이며 운영에 재사용하지 않음. 운영 ddl-auto는 validate, 변경은 검토된 migration으로 전환하는 안을 검토한다.

감사 로그: 가입/검증/로그인 성공·실패/제한/토큰 재사용/로그아웃/비밀번호 변경·재설정/인가 거부/소유권 이전/내보내기/삭제. UTC 시각·eventId·내부 userId·sessionId·결과·reasonCode만 기록. 비밀번호·Authorization/Cookie·원문 토큰·reset URL·서명 URL·일기/사진/AI 프롬프트는 금지. IP는 축약/HMAC 등 최소 수집, 보존 초안 90일과 접근 제한 적용. 가짜 민감정보를 넣어 로그 미노출 검사 필요.

DB·객체 백업은 별도 권한·암호화·삭제 이력과 함께 복구 훈련. CI에서 의존성/SBOM·정적 분석·secret scanning, 이미지 점검을 추가하되 현재 취약 버전이 있다고 추정하지 않는다. 실시간 CVE/의존성 전체 검사는 수행하지 않았다.
