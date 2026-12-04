# 기존 W1.1 인증 API

2026-11-27. AuthController/AuthSecurity/AuthService 정적 확인 기준. 신규 API를 추가하지 않는다.

공통 prefix: /api/v2/auth

| Method / suffix | Request | Success |
|---|---|---|
| POST /register | email,password | 202, 중복도 동일. 자동 재발급 아님 |
| POST /verify | token | 204, 최초 VERIFY 전용 |
| POST /verify-resend | email | 202, VERIFY_RECOVERY 재발급 |
| POST /verify-recovery | token,password | 204, 새 비밀번호+이메일 인증 |
| POST /reset-request | email | 202 |
| POST /reset | token,password | 204 |
| GET /web/csrf | 없음 | token,headerName |
| POST /web/login | email,password | 204 + HttpOnly 쿠키 |
| POST /web/refresh | Refresh 쿠키 | 204 + 회전 쿠키 |
| GET /me | 인증 | id,email,verified |
| GET /sessions | 인증 | id,channel,createdAt,lastUsedAt,expiresAt,revoked 배열 |
| DELETE /sessions/{id} | 인증 | 204 |
| POST /logout | 인증 | 204 |
| POST /logout-all | 인증 | 204 |
| POST /password | currentPassword,newPassword | 204 |
| POST /mobile/login | email,password | accessToken,refreshToken,expiresIn |
| POST /mobile/refresh | token | 토큰 쌍 |

Web은 Mobile 토큰 API를 쓰지 않는다. credentials:include, 정확한 HTTPS Origin, unsafe 요청의 CSRF header가 필요하다. 익명 가입도 Origin을 가진 브라우저 요청이면 CSRF 대상이다. __Host-ld_access/__Host-ld_refresh는 Secure/HttpOnly/SameSite=Lax/Path=/, Access 600초, Refresh cookie 604800초다. 실제 세션 만료는 서버 판단이 우선한다. opaque token을 JWT로 decode하지 않는다.

CSRF 발급→로그인→/me. 새로고침은 /me→401이면 조율된 refresh 한 번→/me. 네트워크 오류와 로그아웃을 구분한다. 403에 무한 refresh하지 않는다. 탭별 회전 경쟁·refresh 응답 유실은 재인증 필요 상태로 처리한다. 토큰/비밀번호를 로그·브라우저 영속 저장소에 넣지 않는다.

가입·복구·변경 새 비밀번호는 15–128자. 로그인 입력의 최소 길이와 혼동하지 않는다. email 최대254, token 최대128. 429 제한·503 MAIL_NOT_CONFIGURED를 성공으로 표시하지 않는다. VERIFY_RECOVERY 토큰은 /verify가 아니라 /verify-recovery에서 소비한다.

기존 도메인 prefix /api/v2:
- schedules GET/POST, schedules/{id} GET/PUT/DELETE
- schedules/{id}/review GET/PUT
- diaries GET(q), diaries/{date} GET/PUT/DELETE
- routines GET/POST, routines/{id} PUT/DELETE
- ai/conversations GET, ai/conversations/{id} GET, ai/chat POST
- ai/proposals/{id}/confirm POST, ai/diary-draft POST
- ai/device/chat POST, ai/device/draft POST

이 API의 DTO는 현재 컨트롤러 기준이며 신규 P2 JSON Schema로 바꾸지 않는다. 기존 W1.1 단독 QA 서버는 인증 전용이고 P2 전체 도메인 테스트 서버와 구분한다.
