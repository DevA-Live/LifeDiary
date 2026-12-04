# LifeDiaryManage.cmd

저장소 루트의 `LifeDiaryManage.cmd`를 실행한다. CMD는 PowerShell 진입점이며 실행만으로 서비스를 시작하거나 중단하지 않는다. Git 작업, DB 초기화/삭제/SQL/자동 마이그레이션은 하지 않는다.

## 메뉴

1. 일반 서비스: Backend/MySQL/Web 시작·종료·재시작, 일괄 메뉴.
2. 상태/로그: 관리 PID 및 시작시각, 실제 포트 점유 PID, URL, 최근/오류/실시간 로그, 로그 폴더.
3. QA: HTTPS/H2 시작·종료·상태, 외부 실행 디렉터리 자동 생성, Web 준비/시작/종료, 합성 이메일 토큰 조회, 현재 사용자 QA 인증서 등록·제거, Backend/Web 테스트.
4. 브라우저, 개발환경 점검, 설정 파일 생성/열기. 0은 관리 도구만 종료하며 서비스를 중단하지 않는다.

공유 서비스 종료/재시작은 `STOP`을 직접 입력해야 한다. 포트 점유 시 임의 프로세스를 죽이지 않는다. 관리 PID와 프로세스 생성시각이 모두 일치해야 종료한다. Windows 서비스 자동 시작 설정은 변경하지 않는다.

## 확인된 환경과 제한

- `MySQL84`: 조사 당시 Running / Auto. 기존 Start-Local.ps1은 별도의 ZIP MySQL 3307을 사용하므로 동일 DB라고 단정할 수 없다. MySqlMappingConfirmed 기본값은 false다. 사용자가 서비스 매핑을 확인한 뒤 true로 설정해야 실제 Windows 서비스 제어가 가능하다. 서비스 제어에는 관리자 권한이 필요할 수 있다. 구현/테스트 중 운영 서비스를 조작하거나 SQL에 접근하지 않았다.
- 현재 Backend에는 H2 메모리 DB만 허용하는 IsolatedDatabaseBoundary가 있다. **현재 설정에서는 일반 Backend/전체 시작이 차단된다.** 실행 함수 자체는 BackendJar와 BackendConfigFile로 명시적으로 선택한 기존 배포 아티팩트를 실행하도록 구현했다. JDK·파일·포트를 사전 확인하고 HTTPS/loopback 및 ddl-auto=validate, SQL init/Flyway/Liquibase 비활성화를 강제한다. 소스의 H2 안전장치를 제거하거나 MySQL로 연결하지 않았다. 현재 소스를 운영 실행 가능한 아티팩트라고 간주하면 안 된다. 별도 배포 승인과 외부 TLS·환경 설정이 선행돼야 하며 운영 실행은 미검증이다. 기존 Start-Local.ps1의 초기화 코드는 호출하지 않는다.
- 일반 Web은 개발 UI 셸이며 운영 HTTPS 프록시는 아직 없다. 계정 API 검증은 QA Web을 사용한다.
- 기존 프로세스는 자동 인수/종료하지 않는다. 관리 도구가 만든 Web만 제어한다. 3307 ZIP DB 실행/종료 기능은 아직 제공하지 않는다.
- 따라서 모든 일반 서비스를 즉시 제어할 수 있는 완성된 운영 관리 도구로 간주하면 안 된다.

## 설정과 QA 실행

설정은 `%LOCALAPPDATA%\LifeDiary\Manager\settings.json`, 상태/로그는 같은 폴더에 저장된다. 비밀번호나 인증 토큰을 이 파일에 넣지 않는다. 최초 실행은 파일을 만들지 않으며 설정 메뉴 또는 실제 작업에서만 필요한 파일을 만든다.

1. `4 → c` 환경 점검. JDK 21과 Maven을 자동 발견하지 못하면 `4 → e`에서 JavaHome/Maven/MavenRepo를 설정하고 저장한다. 다음 메뉴 동작에서 즉시 다시 읽는다.
2. `3 → b+`로 QA Backend를 시작한다. 프로젝트 밖 TEMP 새 폴더에 소스/빌드/H2/7일 인증서를 준비한다. 기존 QA 디렉터리는 덮어쓰지 않는다.
3. `3 → wb`로 외부 Web 실행 디렉터리를 준비한다. 기존 Run-Web.ps1의 esbuild 허용 설정을 재사용한다.
4. `3 → w+`로 QA Web 시작. `3 → c+`는 표시된 인증서 지문을 확인한 뒤 현재 사용자 신뢰 저장소에 해당 인증서만 등록한다. 자동 등록하지 않는다.
5. `4 → q`로 https://localhost:5173 열기. `3 → m`에서 합성 이메일과 VERIFY/VERIFY_RECOVERY/RESET을 선택한다. 토큰은 화면에만 표시되므로 공유/로그 수집하지 않는다.
6. 끝나면 `3 → w-`, `3 → b-`, 필요하면 `3 → c-`. H2 계정/데이터는 종료 시 사라지지만 기존 기기 기록은 영향받지 않는다. 실행 폴더는 자동 삭제하지 않는다.

MySQL 로그는 확인한 기존 오류 로그 경로를 MySqlLog에 설정해야 읽을 수 있다. 도구는 DB 파일이나 로그를 찾아 데이터 디렉터리를 훑지 않는다. QA 서버 로그와 Web stdout/stderr는 각 로그 메뉴에서 볼 수 있다.

## 검증

`powershell -File scripts/Test-LifeDiaryManage.ps1`은 서비스 호출을 mock으로 대체해 미확인 MySQL 차단, STOP 확인 취소, 비소유 PID 보호, 일반 Backend 차단을 확인한다. 인증서 신뢰 저장소 변경과 실제 MySQL 서비스 제어는 자동 테스트하지 않는다. 실제 격리 QA lifecycle 결과는 SCHEDULE_SYNC_RESULTS.md 참고.


## 수동 QA 결함 수정 (2026-11-28)

`wb` 안내만 존재하고 실제 switch 분기가 누락돼 있던 결함을 수정했다.

- `3 → wb`: 외부 TEMP에 의존성 설치/빌드, 산출물 확인 후 settings.json의 WebDirectory 저장 및 즉시 반영. 실패하면 기존 설정을 유지한다.
- `3 → w+`: 실행 환경이 없으면 위 준비를 자동 수행한다. 실행 중이면 재시작하지 않고 연결만 확인한다.
- `3 → all+`: 기존 QA Backend 재사용 또는 새 시작 후 Web 자동 준비/시작. `3 → all-`: Web부터 종료하고 Backend 종료 확인. Web 종료를 취소하면 Backend도 유지한다.
- 설치/빌드/시작 로그를 실시간 표시하고 파일에도 보존한다. 준비 과정에서는 제품 테스트를 재실행하지 않는다. 명시적인 `t`/`wt` 테스트 메뉴는 유지된다.
- 메인 화면은 일반 Backend/Web, QA Backend/Web, MySQL의 RUNNING/STOPPED/UNCONFIGURED 상태를 구분한다. 관리 대상 미확인 MySQL은 실행 상태와 별개로 management UNCONFIGURED를 표시한다.
- `4 → q`: QA Web 시작/준비 및 HTML + HTTPS Backend 프록시 연결 확인이 성공해야 브라우저를 연다. TLS 검증을 해제하지 않으며 브라우저 인증서 신뢰 등록은 기존 `c+` 확인 절차를 사용한다.
- 설정 편집 후 저장하면 다음 동작에서 자동 반영된다. `4 → r`로 즉시 재조회도 가능하다. 이미 실행 중인 서비스는 설정 변경만으로 재시작하지 않는다.
- 수정 전부터 열려 있던 관리 도구 창은 코드를 다시 읽기 위해 한 번 종료(0) 후 새로 열어야 한다. 이는 서비스를 중단하지 않는다. 이후 설정 편집에는 도구 재시작이 필요 없다.

### 이번 검증 범위

관리 도구 전용 안전 테스트 및 `Test-LifeDiaryManage.Web.ps1` 회귀 테스트 통과: wb 분기, 준비 성공/실패, 설정 저장/갱신, 자동 준비, QA 일괄 시작/종료 순서와 취소, 브라우저 연결 확인 전 차단. 실제 자식 PowerShell 로그 출력도 확인했다.

빈 WebDirectory에서 실제 `w+` 자동 준비 및 시작 성공. Web 페이지와 `/api/v2/auth/web/csrf`를 인증서 검증을 유지한 채 확인했다. `all+` 재실행은 기존 Backend/Web을 재사용했다. 기존 QA Backend는 포트 61746/PID 30212를 유지했고 MySQL은 그대로 뒀다. 새 QA Web은 포트 5173/PID 10144에서 실행 중이다(프로세스 ID는 재실행 시 달라진다).

기존 실행 중인 QA Backend/운영 서비스 종료를 피하기 위해 일괄 종료는 mock으로만 검증했다. 제품 코드 수정, 전체 코드 리뷰, Backend/Android/iOS/제품 테스트 재실행은 하지 않았다. Web 환경 준비에 필요한 빌드만 수행했다.
