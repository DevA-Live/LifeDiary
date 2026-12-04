# P2 통합 테스트 결과

2026-11-28 재개, 단일 에이전트 순차 검증.

## 보존된 결과

- iOS cce5c4165bb80b7cb65473fb190691969776858b fast-forward 통합은 이전 작업에서 완료. 이번에 반복하지 않음.
- Backend 회귀 55/55(기존 50 + 도메인 5), 실패/오류/skip 0. 이전 실행 결과를 유지하고 변경 없는 제품 코드를 다시 빌드하지 않음.
- P2-0 계약 검사 18/18 PASS는 이전 실행에서 확인. 계약은 신규 제품 API 구현이 아님.

## 이번 실행

격리 실행 디렉터리: C:/Users/USER/AppData/Local/Temp/LifeDiary-P2-resume-20261127.

이전 프로세스는 이미 종료된 상태였다. 검증된 test-classpath server.args로 새 프로세스를 시작했다. launcher는 매 실행 무작위 이름의 H2 메모리 DB를 만들며 기존 DB 파일을 열지 않는다. PID 7108, HTTPS localhost:57131. 최초 sandbox 상태 조회는 loopback 권한 제한으로 실패했고, 허용된 로컬 연결로 확인·검증했다. 보안 검사를 끄지 않았다.

- P2-DomainServer.ps1 Smoke → P2_SMOKE_PASS.
- 가입·재발급·복구·모바일 갱신·로그아웃, 일정/후기/일기/루틴 CRUD와 IDOR, AI fixture 대화/초안/제안 소유권, Web 쿠키·CSRF·Origin 검사.
- Web 실제 ApiClient + Vite 프록시 → WEB_PROXY_SMOKE_PASS. 인증서 불신 시 실패, 일곱 SPA 경로 응답, 합성 가입/인증, 로그인/새 클라이언트 세션 복원/갱신/로그아웃, 계정 간 일정 IDOR, CSRF 거절, QA 제어 경로 미프록시 확인.
- Web Vitest 8/8 PASS, TypeScript 및 Vite production build PASS. 테스트한 src 파일 6개는 저장소와 SHA-256 일치.
- proxy-smoke가 Vite를 finally로 종료. P2 Stop → QA_STOPPED (port closed). 이후 테스트 포트 5173/57131의 listener 0, PID 7108 없음.
- Web 실행 스크립트의 Build/Dev/Smoke 옵션과 복사 대상 추가 후 PowerShell 파서 검사 PASS. 새 폴더 설치 전체 wrapper를 재실행한 것은 아니며 내부 테스트/빌드/smoke는 실제 실행했다.

## 한계

브라우저 실제 렌더링·클릭·시각적 반응형, OS 인증서 신뢰 설치, Mac Xcode 재빌드, 실제 Ollama, MySQL, 운영 이메일, 플랫폼 간 동기화는 검증하지 않았다. AI는 합성 fixture이며 모델 품질 검증이 아니다. H2 종료 시 합성 데이터 소멸은 정상이다.

Android/iOS 코드, Backend main, pom, W11 실행기/제어 도구는 HEAD 대비 변경 없음. 운영 DB·사용자 데이터 접근/이전, main 병합, 원격 Push, 새 커밋 없음.
