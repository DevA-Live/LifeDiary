# LifeDiary Web 기본 골격

React + TypeScript + Tailwind. 기존 W1.1 Web 쿠키 인증을 사용한다. Calendar/Timetable/Diary/AI/Routine은 미연동 기본 화면이며 실제 데이터나 저장 성공을 모사하지 않는다. Android/iOS 기록 자동 동기화는 미구현이다.

## 인증 기능 추가 (2026-11-28)

회원가입·이메일 인증/재발송·인증 복구·비밀번호 변경/재설정·세션 관리가 기존 W1.1 API로 연결됐다. 신규 검사 결과와 수동 절차는 [AUTH_QA.md](AUTH_QA.md)를 따른다. 아래 8개 테스트 기록은 골격 단계의 이전 결과이며 현재 관련 테스트는 23개다.

## 실행

PowerShell에서 LifeDiary-github 루트 기준:

```powershell
# Node 및 pnpm 필요. 의존성과 빌드 파일은 OneDrive 밖 새 폴더에 생성된다.
./web/Run-Web.ps1 -Action Build
# API 없는 화면 확인: http://localhost:5173 (인증 미연결로 표시)
./web/Run-Web.ps1 -Action Dev
```

로그인 연결에는 먼저 `docs/testing/P2_DOMAIN_SERVER_RUNBOOK.md` 절차로 격리 Backend를 시작한다. 해당 실행의 RUN_DIRECTORY를 사용한다.

```powershell
$qa = 'P2 Start에서 출력한 RUN_DIRECTORY'
./web/Run-Web.ps1 -Action Dev -QaRunDirectory $qa
# https://localhost:5173 — 인증 완료된 @example.test 합성 계정만 사용
```

WebOrigin은 https://localhost:5173이어야 한다. 브라우저가 QA 인증서를 신뢰하도록 테스트 환경에 별도 설정해야 한다. TLS 경고 무시나 인증서 검사 해제는 사용하지 않는다. 인증서 신뢰 설정은 자동으로 시스템에 설치하지 않았다.

Web 종료: 실행한 터미널에서 Ctrl+C. Backend 종료는 P2 스크립트의 Stop을 별도로 실행한다. 테스트 서버 종료 시 H2 합성 데이터는 사라진다.

## 실제 HTTPS 프록시 검사

```powershell
./web/Run-Web.ps1 -Action Smoke -QaRunDirectory $qa
```

Smoke는 Vite를 잠깐 시작하고 실제 src/api.ts를 사용해 합성 가입·인증, 로그인, 세션 복원, 갱신, 로그아웃, CSRF 거절, 계정 간 IDOR를 검사한 뒤 Vite를 종료한다. 인증서 CA와 호스트 검증은 유지한다. Backend는 호출자가 종료한다. 기존 실행 중인 5173 포트를 강제 종료하지 않는다.

`proxy-smoke.mjs`는 Node에서만 실행한다. QA 제어 키·인증서 비밀번호는 서버 설정에서만 읽으며 브라우저 번들에 포함하지 않는다. /api만 프록시하고 /__qa는 전달하지 않는다. 등록·인증 API 호출은 테스트 도구 안에 있으며 회원가입 화면 구현을 뜻하지 않는다.

## 검증 결과 (2026-11-28)

- Vitest 인증 클라이언트 테스트 8/8 PASS.
- TypeScript 검사 및 Vite production build PASS.
- 실제 HTTPS 프록시 smoke PASS: 실제 ApiClient, 로그인/새 클라이언트 세션 복원/갱신/로그아웃, CSRF 및 계정 IDOR.
- 일곱 URL의 SPA 진입 HTML 응답 확인. 브라우저 클릭·시각적 반응형·브라우저 인증서 신뢰는 이번에 실행 검증하지 않음.
- 인증 토큰은 쿠키로 처리하며 localStorage나 번들에 저장하지 않음. 세션 변경 후 늦은 응답을 차단하고 갱신을 단일화한다.
- 실제 AI 모델·운영 MySQL·Android/iOS 양방향 동기화는 미검증.

테스트/빌드 작업 폴더: C:/Users/USER/AppData/Local/Temp/LifeDiary-Web-P2-20261127. 이 위치는 산출물이며 개발 소스는 저장소의 web/이다.

