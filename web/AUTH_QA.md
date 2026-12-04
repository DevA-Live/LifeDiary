# Web 인증 구현 및 수동 QA

2026-11-28. 기존 W1.1 API·쿠키·CSRF·HTTPS 계약 유지. 신규 Backend API/스키마, Android/iOS, 운영 환경 변경 없음.

## 결과

회원가입 /register, 최초 인증 /verify, 인증 재발송 /verify-resend, 새 비밀번호를 설정하는 인증 복구 /verify-recovery, 재설정 요청 /reset-request, 재설정 /reset, 비밀번호 변경 /account/password, 세션 관리 /account/sessions를 구현했다. 기존 로그인 도움말 링크 및 계정 메뉴와 통합했다. 토큰은 URL이나 브라우저 저장소에 저장하지 않으며 메일 토큰을 직접 입력한다.

비밀번호 확인·15~128자 입력, 처리 중 재제출 방지, 토큰 종류/만료 안내, 일반화된 메일 요청 성공 안내, 메일 미설정/429 오류를 처리한다. 비밀번호 변경·복구 후 세션 상태를 다시 확인하고 다른 탭에도 알린다. 개별 세션 및 전체 세션 종료를 지원한다. 현재 세션 ID를 제공하지 않는 기존 계약 때문에 특정 행을 '이 브라우저'라고 추정하지 않는다.

호환성 수정: 가입·메일 요청 API의 202 빈 응답을 기존 ApiClient가 JSON 응답이 아니라고 거절했다. 빈 202를 정상 처리하도록 보완했다. 204 및 일반 JSON 응답 검증은 유지한다. 비밀번호/토큰 변경 요청의 401은 무조건 재전송하지 않는다.

수동 수정 보존: Run-Web.ps1, P2-DomainServer.ps1, vite.config.ts는 작업 전후 SHA-256 동일. api.ts는 신규 인증 메서드와 202 처리/오류 안내만 추가하고 globalThis.fetch.bind(globalThis) 및 기존 async serialized 구현을 유지했다.

변경: src/AuthPages.tsx, src/auth-pages.css, src/auth-actions.test.tsx 신규. src/api.ts, src/auth.tsx, src/App.tsx, proxy-smoke.mjs 수정. 실행 스크립트/의존성/lockfile 변경 없음.

## 실행 검증

- Vitest 23/23: 기존 8 + 신규 15. 신규 화면은 SSR 구조 검사이며 브라우저 클릭 테스트는 아님.
- TypeScript 검사 + Vite production build PASS.
- 실제 HTTPS/H2 + Vite proxy + 실제 ApiClient: 회원가입, 최초 인증, 재발송/인증 복구, 비밀번호 변경/재설정, 구 비밀번호 및 재사용 토큰 거절, 429, 세션 목록/개별 폐기/전체 폐기, 타 계정 세션 접근 거절 PASS.
- 로그인/복원/갱신/로그아웃·CSRF·계정 데이터 격리 smoke 유지 PASS. TLS CA/호스트 검증 유지.
- H2는 신규 실행의 합성 데이터만 사용. 실제 이메일 발송 없음. QA 서버 정상 종료, Vite는 finally에서 종료.
- Backend 제품 코드가 바뀌지 않아 기존 55개 전체 검사를 반복하지 않았다. 실제 브라우저 조작과 Android/iOS 실행은 수동/별도 QA 대상.

## 수동 QA

1. 기존 P2 실행 절차로 격리 서버를 시작하고 `web/Run-Web.ps1 -Action Dev -QaRunDirectory <RUN_DIRECTORY>` 실행. 기존에 구성한 브라우저 HTTPS 인증서 신뢰를 유지한다. 실제 계정은 사용하지 않는다.
2. 로그인 화면의 회원가입에서 새 `@example.test` 주소, 15자 이상 비밀번호와 확인을 입력한다. 성공 안내에서 계정 존재/메일 실제 전달을 단정하지 않는지 확인한다.
3. 로컬 테스트 메일 토큰 확인:

```powershell
./scripts/P2-DomainServer.ps1 -Action Mail -RunDirectory $qa -JavaHome $jdk -Email '직접_가입한@example.test' -Purpose VERIFY
```

4. 이메일 인증에 VERIFY 토큰 입력 후 로그인. 같은 토큰 재사용은 거절되어야 한다.
5. 다른 미인증 합성 계정에서 재발송 후 Purpose VERIFY_RECOVERY 토큰을 조회한다. 최초 인증 화면에서는 거절되고, 인증 복구에서 새 비밀번호와 함께 사용하면 성공해야 한다. 연속 재발송은 제한 안내가 나와야 한다.
6. 계정 메뉴 → 비밀번호 변경. 불일치 확인값/짧은 비밀번호/잘못된 현재 비밀번호를 검사한다. 성공 후 다시 로그인해야 하며 구 비밀번호는 거절되어야 한다.
7. 비밀번호 찾기에서 재설정 요청 후 Purpose RESET 토큰 조회. 재설정 화면에서 새 비밀번호 입력. 재사용 토큰은 거절되어야 한다.
8. 서로 다른 브라우저 프로필에서 같은 합성 계정으로 로그인. 세션 화면에서 개별 종료 및 전체 종료를 확인한다. 다른 프로필은 다음 인증 API 요청에서 로그인이 필요해야 한다.
9. 네트워크 오류 시 성공으로 표시하지 않는지, 비밀번호/토큰이 주소창·localStorage에 남지 않는지 확인한다. 화면 이동 후 늦은 요청으로 다른 화면의 입력이 바뀌지 않아야 한다.
10. Web 터미널 Ctrl+C, P2 스크립트 Stop으로 테스트 서버 종료. H2 합성 데이터는 종료 시 사라진다.

합성 토큰도 공유 로그에 붙이지 않는다. 운영 이메일 발송과 자동 인증 링크 URL 계약은 이번에 추가하지 않았다.
