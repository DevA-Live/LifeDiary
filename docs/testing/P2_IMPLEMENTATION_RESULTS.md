# P2-0 + P2-1 + Web 골격 완료 범위

2026-11-28. 사용량 제한으로 중단된 기존 작업을 단일 에이전트로 이어 마무리했다. 전체 멀티플랫폼 MVP 출시 완료가 아니라 승인된 기반 구축 범위다.

| 작업 | 완료 내용 | 한계 |
|---|---|---|
| P2-0 | 공통 소유권/UUID/revision/operationId, 슬롯/일정/초안/확정/이력 스키마, 출처·승인·충돌·호환성 정책, 합성 예제/검사 | 신규 도메인 API·DB 모델은 미구현 |
| P2-1 | 별도 전체 도메인 HTTPS/H2 launcher/control, 합성 메일·AI, 도메인 회귀/IDOR, 시작·종료 | 운영 MySQL/메일/실제 AI 검증 아님 |
| Web | React/TS/Tailwind, 라우팅·로그인·쿠키/CSRF·세션 복원/갱신/폐기·사이드바·반응형 CSS·7개 기본 경로 | 생활 데이터 페이지는 미연동. 가입/복구 UI는 다음 단계 |
| iOS | cce5c41 통합 및 실제 Swift V2 API/계정 저장소 대응 정적 확인 | Windows Xcode 실행 없음, iOS 수정 없음 |

## 변경 파일

- docs/contracts/: README, EXISTING_AUTH_API, IOS_COMPATIBILITY, JSON schemas 7개, fixtures, contract-validator.mjs, contract.test.mjs.
- backend/src/test/java/com/lifediary/auth/: DomainApiIntegrationTest, IsolatedDomainServer, IsolatedDomainControl, SyntheticDomainAi.
- scripts/P2-DomainServer.ps1.
- docs/testing/: P2_DOMAIN_SERVER_RUNBOOK.md, P2_DOMAIN_TEST_RESULTS.md, 이 결과 문서.
- web/: package/lockfile/tsconfig/Vite 설정, index.html, src(App/auth/api/styles/main 및 api.test), Run-Web.ps1, proxy-smoke.mjs, README, .gitignore.

## 테스트

- 기존 완료 결과 유지: Backend 55/55, 계약 검사 18/18.
- 이번 재개 실행: HTTPS 도메인 Smoke PASS, 실제 Web 프록시 Smoke PASS, Web 인증 8/8 PASS, TypeScript/Vite build PASS.
- 테스트 서버 모두 종료. 세부 근거와 제한은 P2_DOMAIN_TEST_RESULTS.md.

## 실행

프로젝트 루트에서 web/README.md 및 P2_DOMAIN_SERVER_RUNBOOK.md를 따른다. Web Run-Web.ps1은 새 외부 임시 폴더에 의존성·빌드를 만들어 OneDrive 대량 산출물을 피한다. 인증 연결은 P2 서버의 RUN_DIRECTORY를 -QaRunDirectory로 전달한다. 일반 화면 확인은 -Action Dev, 실제 프록시 검사는 -Action Smoke. 브라우저 인증서 신뢰 설정은 별도이며 검사를 해제하지 않는다.

## 다음 단계

P2-2 시간표 슬롯과 P2-3 Diary Draft/Revision 제품 API·격리 스키마 구현 승인 및 호환성 게이트 확정이 먼저다. 이후 AI 출처/승인 저장, 충돌/복구, 계정별 동기화를 연결한다. 실제 기기 기록 이전과 Android 수정은 별도 승인 대상이다. 기존 V2와 신규 계약을 혼동하지 않는다.

Git 상태: feature/w1-auth, HEAD cce5c41. 추가 작업 파일은 미커밋이며 사용자의 검토 대상이다. main 병합·원격 Push·운영 데이터 변경 없음.
