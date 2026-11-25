# W1.1 격리 인증 서버 실행·종료

2026-11-25. 실제 localhost HTTPS 서버의 시작 → Smoke → 종료 → 포트/프로세스 소멸을 검증했다. 이 서버는 Android 연동을 준비하기 위한 합성 테스트 도구이며 운영 서버가 아니다. Android 앱은 이번 작업에서 수정하지 않았다.

## 격리 경계

- `backend/src/test/java/.../IsolatedAuthServer.java`와 `IsolatedAuthControl.java`는 test classpath 전용이며 운영 JAR에 들어가지 않는다. H2 dependency도 기존 test scope 그대로다.
- `127.0.0.1`만 바인딩, 기본 포트는 OS가 선택하는 빈 포트(0). 기존 8080·MySQL·Ollama를 시작/종료/교체하지 않는다. LAN이나 인터넷에는 공개하지 않는다.
- 매 실행 새 이름의 인메모리 H2, create-drop. 종료 시 합성 계정/토큰은 사라진다. MySQL 경계 검사는 유지한다.
- 인증 API만 허용한다. 일정/시간표/AI 경로는 테스트 서버에서 404, AI 어댑터는 명시적으로 비활성화한다.
- 메일은 `@example.test` 전용 메모리 수신함이다. 실제 이메일을 발송하지 않는다. 원문 합성 토큰 조회/종료 제어에는 실행별 무작위 제어 키가 필요하다.
- self-signed TLS 인증서는 실행마다 생성하고 7일 유효하다. 제어 클라이언트는 이 인증서만 신뢰하며 호스트 검증을 유지한다. 시스템 인증서 저장소는 수정하지 않는다.
- 빌드와 인증서·제어 키·로그는 OneDrive 밖 새 폴더에만 만든다. 폴더 ACL은 현재 Windows 사용자에게만 상속 권한을 준다. 파일을 삭제하거나 기존 폴더를 덮어쓰지 않는다.

## 준비

Java 21 JDK 및 Maven이 필요하다. 프로젝트 root는 `LifeDiary-current`다. 아래 `-Maven`은 PATH에 등록된 명령 또는 설치한 `mvn.cmd` 전체 경로로 바꿀 수 있다. `-MavenRepo`에는 기존 개발용 Maven cache를 지정할 수 있다. `-Offline`은 필요한 dependency/plugin이 cache에 있는 경우에만 사용한다. 실제 DB 환경변수나 `.env`는 필요하지 않다.

검증에 사용한 도구:

- JDK: `C:/Program Files/Java/jdk-21.0.12.1`
- Maven: `C:/Users/USER/.codex/.chatgpt-projects/g-p-6aa3d595b61c8191878cc86c4dbec1bf/LifeDiary/.tools/apache-maven-3.9.11/bin/mvn.cmd`
- Maven cache: 위 LifeDiary 폴더의 `.tools/m2`. DB가 있는 `.tools/mysql-data`는 접근하지 않는다.

## 실행

PowerShell에서 프로젝트 root를 현재 디렉터리로 두고 실행한다.

```powershell
$jdk = 'C:\Program Files\Java\jdk-21.0.12.1'
& .\scripts\W11-AuthServer.ps1 -Action Start -JavaHome $jdk -Maven 'mvn.cmd'
```

Start는 `pom.xml`과 `backend/src`만 새 임시 디렉터리에 복사하고 50개 테스트와 test classpath 생성을 실행한다. 테스트 실패 시 서버를 시작하지 않는다. `RUN_DIRECTORY=...`와 `QA_RUNNING https://localhost:<port>`가 나오면 준비된 상태다. 선택 사항으로 `-Port 18443`처럼 고정 포트를 지정할 수 있지만 해당 포트가 사용 중이면 다른 서버를 종료하지 않고 실패한다. 새 실행을 원하면 새로운 폴더를 사용한다.

출력된 RUN_DIRECTORY를 이후 명령에 정확히 전달한다.

```powershell
$run = 'Start에서 출력된 RUN_DIRECTORY 전체 경로'
& .\scripts\W11-AuthServer.ps1 -Action Status -RunDirectory $run -JavaHome $jdk
& .\scripts\W11-AuthServer.ps1 -Action Smoke -RunDirectory $run -JavaHome $jdk
& .\scripts\W11-AuthServer.ps1 -Action Stop -RunDirectory $run -JavaHome $jdk
```

Smoke는 HTTPS로 합성 회원가입 → 재발급 → 이전 토큰 거부 → 새 비밀번호로 인증 복구 → 로그인 → `/me` → refresh → 로그아웃 → 기존 access 거부를 검증한다. 무인증 QA 제어 접근 및 일정 경로 차단도 검사한다. 비밀번호와 토큰은 출력하지 않는다.

Stop은 인증서·제어 키·instance 일치 검증 뒤 **이 테스트 서버만** 정상 종료한다. 저장된 PID만 보고 프로세스를 강제 종료하지 않는다. `QA_STOPPED (port closed)`가 성공 기준이다. 이미 종료된 서버에 다시 Stop/Status를 실행하면 연결 실패가 정상이다. 폴더와 인증서/로그는 자동 삭제하지 않는다.

테스트만 실행하고 싶으면 `-Action Test`를 사용한다. 이 동작 역시 새 OneDrive 외부 디렉터리를 만들지만 서버와 인증서는 만들지 않는다. Start 도중 자체 프로세스 시작이 30초를 넘으면 방금 생성한 Process 객체만 종료한다.

## 합성 메일 확인

가입/재발급 API에 사용한 합성 이메일에 대해 아래처럼 조회한다.

```powershell
& .\scripts\W11-AuthServer.ps1 -Action Mail -RunDirectory $run -JavaHome $jdk `
  -Email 'tester@example.test' -Purpose VERIFY_RECOVERY
```

Purpose는 최초 가입 `VERIFY`, 재발급 `VERIFY_RECOVERY`, 비밀번호 재설정 `RESET`이다. Mail 명령만 합성 토큰을 명시적으로 출력한다. 운영 사용자 토큰을 이 도구에 넣거나 출력을 공유 로그에 복사하지 않는다. 테스트 수신함은 최근 전달값만 보관하며 소비/만료 이후에도 최근 값이 보일 수 있다. 유효성 판단은 서버 DB가 한다.

QA 수신함은 `/__qa/mail` endpoint이지만 제어 키 없이는 접근할 수 없다. 제어 키 및 keystore 비밀번호가 있는 `control.properties`, `tls.p12`, `server.args`를 Git에 넣거나 앱에 포함하지 않는다. 공개 인증서 `tls.cer`만 향후 QA Android 신뢰 설정에 사용할 수 있다. 이 설정과 APK 설치는 W2에서 별도 진행한다.

## Android에 제공할 계약

Android 에뮬레이터의 향후 테스트 주소는 `https://10.0.2.2:<port>/`; 인증서 SAN에 이 주소를 포함했다. 물리 휴대폰/LAN 연결과 앱의 인증서 신뢰 설정은 이번 작업에서 검증하지 않았다. TLS 검사를 끄거나 서버 바인딩을 0.0.0.0으로 바꾸어 우회하지 않는다.

- 기존 auth 경로 유지, 추가 경로는 `/api/v2/auth/verify-resend`, `/verify-recovery`.
- 재발급: `{email}` → 202(일반화) 또는 429(한도), 메일 전달 실패 시 503.
- 복구 완료: `{token,password}` → 204. **VERIFY_RECOVERY 토큰은 기존 `/verify`에 넣지 않는다.** 새 비밀번호 설정 후 로그인한다.
- 테스트 서버는 인증 전용이다. 일정 CRUD 동기화, 시간표 호환, 계정별 기기 저장소 전환 검증 용도가 아니다.

## 이번 검증 기록

실행 폴더: `C:/Users/USER/AppData/Local/Temp/LifeDiary-W11-validation-20261125`.

50개 테스트 통과(기존 42 + 신규 8), `QA_RUNNING https://localhost:60142`, `QA_SMOKE_PASS`, `QA_STOPPED (port closed)` 확인. 종료 후 해당 PID가 존재하지 않는 것도 확인했다. 포트는 이번 실행에서만 사용된 값이다. 최종 상태는 **종료됨**이며 재사용하려면 Start로 새 테스트 환경을 만든다.
