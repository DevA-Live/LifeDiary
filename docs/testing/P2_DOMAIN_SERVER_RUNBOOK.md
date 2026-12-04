# P2 전체 도메인 격리 HTTPS/H2 서버

2026-11-27. 기존 W11 인증 전용 서버와 별도 test-classpath 실행기다. 제품 Java/DB 스키마/Android/iOS/W11 실행기는 변경하지 않는다.

## 범위와 경계

- 새 실행마다 무작위 이름의 H2 인메모리 DB, create-drop. 실제 MySQL URL은 기존 IsolatedDatabaseBoundary가 거절한다.
- 127.0.0.1만 바인딩. 인증 API와 기존 /api/v2 일정·후기·일기·루틴·AI API를 사용한다.
- 기존 AuthSecurity의 HTTPS·Origin·CSRF·쿠키·소유권 검증은 그대로 작동한다.
- 메일은 @example.test 합성 계정의 메모리 수신함이다. 실제 이메일 전달은 없다.
- AI는 명시적인 SyntheticDomainAi fixture다. 서버 API·근거 검증·승인·소유권 검사 테스트이며 실제 Ollama/모델 품질 검증이 아니다.
- 새 Diary Draft/Revision·시간표 슬롯·sync API는 아직 구현되지 않았다. 여기서 기존 /diaries와 /routines가 성공한다고 새 계약 구현을 의미하지 않는다.
- /__qa/status, /mail, /stop은 실행별 제어 키를 요구하며 테스트 클래스에만 있다. 프런트엔드로 제어 키를 전달하거나 /__qa를 프록시하지 않는다.
- 키·인증서·빌드·로그는 OneDrive 밖 새 폴더. 기존 폴더 재사용/삭제 없음. 종료하면 합성 기록은 사라진다.

## 실행과 종료

PowerShell의 LifeDiary-github 프로젝트 루트에서 실행한다. JDK 21과 Maven이 필요하다.

```powershell
$jdk = 'C:/Program Files/Java/jdk-21.0.12.1'
& ./scripts/P2-DomainServer.ps1 -Action Start -JavaHome $jdk -Maven 'mvn.cmd'
# 출력된 RUN_DIRECTORY 값을 그대로 사용
$run = '출력된 전체 경로'
& ./scripts/P2-DomainServer.ps1 -Action Status -RunDirectory $run -JavaHome $jdk
& ./scripts/P2-DomainServer.ps1 -Action Smoke -RunDirectory $run -JavaHome $jdk
& ./scripts/P2-DomainServer.ps1 -Action Stop -RunDirectory $run -JavaHome $jdk
```

Start는 소스/pom을 새 임시 폴더로 복사하고 기존 50개+신규 5개 테스트를 실행한 뒤 test classpath·TLS 인증서를 생성한다. 테스트 실패 시 서버를 시작하지 않는다. `-Action Test`는 테스트만 실행한다. `-Offline -MavenRepo <cache>`는 의존성이 이미 캐시된 경우에만 쓴다.

기본 WebOrigin은 https://localhost:5173이며 `-WebOrigin`으로 정확한 loopback HTTPS origin을 지정할 수 있다. 경로·쿼리·외부 호스트·HTTP는 거절한다. Backend 포트는 기본 0(자동 할당), `-Port`로 지정 가능하며 기존 서비스 포트를 재사용하기 위해 종료하지 않는다.

Smoke는 생성된 인증서만 신뢰하고 HTTPS 호스트 이름 검증을 유지한다. 시스템 인증서 저장소를 수정하지 않는다. 실패 시 TLS 검증을 끄지 말고 경로/호스트/인증서를 확인한다.

## Web 연결

Web 개발 서버는 같은 QA 실행 폴더의 tls.p12/storePassword를 서버 설정에서만 읽고, Backend 프록시는 tls.cer 또는 tls.pem으로 CA를 명시해 검증한다. `/api`만 프록시한다. 프런트엔드 번들/VITE 환경 변수에 비밀번호·제어 키를 포함하지 않는다.

브라우저는 자체 신뢰 저장소를 사용하므로 별도 인증서 신뢰 설정이 필요할 수 있다. CLI 인증서 검증 통과를 브라우저 신뢰 설정 완료로 보고하지 않는다. 공용 네트워크/운영 환경에 이 개발 서버를 공개하지 않는다.

## 합성 계정 이메일 인증

회원가입 API에 @example.test 주소를 사용한 뒤 로컬 제어 도구로 토큰을 확인한다.

```powershell
& ./scripts/P2-DomainServer.ps1 -Action Mail -RunDirectory $run -JavaHome $jdk -Email 'tester@example.test' -Purpose VERIFY
```

최초 인증은 `/api/v2/auth/verify`에 `{token}`. 재발급은 `/verify-resend` 이후 Purpose VERIFY_RECOVERY를 조회하고 `/verify-recovery`에 `{token,password}`로 새 비밀번호를 설정한다. Mail만 합성 토큰을 명시적으로 출력하므로 공유 로그에 복사하지 않는다. Web 로그인 UI는 이메일 인증을 완료한 합성 계정을 사용한다.

## 테스트 내용

- 기존 W1.1 인증/복구/회전/CSRF 및 기존 도메인 회귀 50개 유지.
- 신규 5개: 일정·후기·일기 소유권 CRUD, 루틴 소유권, 서버·기기 AI/대화 소유권 및 근거 없는 초안 거절, 제안 승인 전 무변경/타 계정 승인 차단/중복 승인, QA Origin 제한.
- 실 HTTP Smoke: TLS 검증, 가입·재발급·복구·모바일 로그인·갱신·폐기, 계정별 도메인 CRUD·IDOR, Web 쿠키·CSRF·Origin·갱신·로그아웃.
- H2 검증은 MySQL 동시성/스키마 이행/영속 백업 복구를 증명하지 않는다.

## 파일

- backend/src/test/java/com/lifediary/auth/IsolatedDomainServer.java
- backend/src/test/java/com/lifediary/auth/IsolatedDomainControl.java
- backend/src/test/java/com/lifediary/auth/SyntheticDomainAi.java
- backend/src/test/java/com/lifediary/auth/DomainApiIntegrationTest.java
- scripts/P2-DomainServer.ps1

검증 결과와 실행 종료 상태는 P2_DOMAIN_TEST_RESULTS.md에 기록한다.
