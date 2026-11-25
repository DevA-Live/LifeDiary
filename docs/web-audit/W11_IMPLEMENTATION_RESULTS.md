# W1.1 안정화 결과

2026-11-25. W2_ACCEPTANCE_REVIEW와 W2_ANDROID_AUTH_DESIGN을 현재 코드와 대조하고, 승인 범위인 이메일 인증 복구와 격리 인증 서버 준비를 구현했다. **W2 Android 구현은 시작하지 않았다.**

## 해결한 결함과 API 정책

인증 만료 이후 재가입/재설정 어느 쪽으로도 복구하지 못하던 W2-B01을 해결했다. 기존 `/register`는 중복 가입 시 계속 202를 반환하며 비밀번호/verified 상태를 변경하지 않고 메일도 자동 재발송하지 않는다. 클라이언트는 가입 안내에서 별도 인증 재발급을 제공해야 한다.

| 경로 | 입력 | 동작 |
|---|---|---|
| POST `/api/v2/auth/verify-resend` | `{email}` | 활성·미인증 계정에 VERIFY_RECOVERY 전달. 계정 없음/인증 완료/비활성은 발송 없이 같은 202 |
| POST `/api/v2/auth/verify-recovery` | `{token,password}` | 유효한 복구 토큰으로 새 비밀번호 설정 + verified 전환, 모든 세션/일회성 토큰 폐기. 204 이후 재로그인 |
| 기존 POST `/verify` | `{token}` | 최초 가입 VERIFY 전용 유지. 재발급 복구 토큰을 이 경로로 소비하는 것은 거부 |

재발급 토큰 수명은 24시간. 발급 시 기존 VERIFY/VERIFY_RECOVERY를 무효화하며, 소비는 1회만 가능하다. 계정 행 잠금 뒤 토큰을 다시 확인하여 동시 소비를 막는다. 메일 전달 예외 발생 시 DB 트랜잭션을 rollback하므로 이전 토큰이 아직 만료 전이었다면 계속 사용할 수 있다.

단순히 이메일을 제시하는 익명 가입 재시도로 비밀번호를 변경하지 않는다. 이메일을 다른 사람이 먼저 가입해 둔 경우에도 소유자가 재발급 메일로 복구하면서 **새 비밀번호를 설정해야** 인증이 완료된다. 과거 가입자가 알고 있는 비밀번호가 인증된 계정에 남지 않게 하는 정책이다. 원래 비밀번호를 잊었어도 이메일 접근 권한으로 미인증 계정을 복구할 수 있다. 계정 삭제·다시 생성이나 사용자 데이터 이전은 하지 않는다.

재발급 제한: 작업별 IP당 60회/15분, 정규화 이메일당 5회/15분, 이메일당 1회/60초. 실제 발송 여부와 관계없이 제한한다. cooldown에서 거절된 요청도 15분 예산을 소비한다. 제한 초과는 429다. 미인증 계정이라는 이유로 일반 로그인 제한이나 email 검증을 우회하지 않는다. 감사에는 고정 이벤트 코드만 추가했다.

## 테스트 결과

OneDrive 밖 소스 복사본과 인메모리 H2에서 Maven test 수행: **50개 통과, 실패 0, 오류 0, skip 0**. 기존 42개 테스트는 삭제·비활성화하지 않았다.

신규 8개:

1. 만료 → 중복 가입 → 재발급 → 새 비밀번호로 복구 및 로그인, 구 비밀번호/재사용 거부.
2. 재발급 시 이전 최초/복구 토큰 모두 거부, 새 복구 토큰 자체 만료 후 다시 복구 가능.
3. 없는/인증된/비활성 계정의 동일 응답 및 발송 없음.
4. 60초 cooldown과 15분 누적 제한.
5. 메일 전달 실패 시 이전 인증 토큰 보존 및 새 토큰 rollback.
6. 동시 복구에서 단 하나의 성공.
7. 동시 재발급에서 202 하나·429 하나 및 메일 한 번.
8. 짧은 비밀번호, 토큰 용도 혼용, 외부 Origin 거부 및 민감정보 로그 미노출.

기존 동시 중복 가입/비밀번호 보존, token rotation/replay, 계정별 IDOR 방어, 비밀번호 재설정, 기존 일정·일기·루틴·AI 회귀도 통과했다.

실제 localhost HTTPS smoke에서 인증서/hostname 검증을 유지한 상태로 가입·재발급·복구·로그인·refresh·logout을 검증했다. 서버 종료 후 포트 및 PID 소멸 확인. 테스트 서버는 최종 종료 상태이며 백그라운드에 남겨두지 않았다. MySQL·실제 메일·Ollama·설치된 APK는 사용하지 않았다.

## 수정 파일

- `backend/src/main/java/com/lifediary/auth/AuthService.java`: 재발급/복구·기존 토큰 무효화·새 비밀번호 정책.
- `backend/src/main/java/com/lifediary/auth/AuthController.java`: 새 endpoint와 한도.
- `backend/src/main/java/com/lifediary/auth/AuthSecurity.java`: 익명 허용 인증 endpoint 정확 목록 갱신.
- `backend/src/test/java/com/lifediary/auth/AuthIntegrationTest.java`: 신규 8개 회귀.
- `backend/src/test/java/com/lifediary/auth/IsolatedAuthServer.java`: localhost TLS/H2/합성 메일 전용 launcher.
- `backend/src/test/java/com/lifediary/auth/IsolatedAuthControl.java`: 인증서 검증 제어·smoke·종료·합성 메일 조회.
- `scripts/W11-AuthServer.ps1`: OneDrive 외부 복사/빌드, 사용자 전용 ACL, TLS 생성, 시작/상태/검증/종료.
- 이 결과 문서와 [실행·종료 Runbook](W11_AUTH_SERVER_RUNBOOK.md), 기존 인수/설계 문서 및 README 상태 안내.

작업 전 Android 및 Backend main Java 파일 94개의 SHA-256을 확보해 비교했다. 변경된 기존 main 파일은 위 auth 3개뿐이다. **Android 변경 0**, 일정·시간표 모델 및 LocalStore 수정 0. 기존 로컬 DB 마이그레이션, 사용자 데이터 삭제, 실제 MySQL 접근/변경, 서버/APK 교체 없음.

## Git 상태와 커밋 가능성

상위 저장소는 여전히 `master`의 최초 커밋 이전 상태이고 `LifeDiary-current`, `LifeDiary`, `Android-Install`이 untracked다. 따라서 W1과 W1.1을 기존 커밋 기준으로 자동 분리할 수 없다. W1.1 변경 목록은 위 작업 전 해시/변경 내역을 기준으로 보고했다.

`git add --dry-run -- LifeDiary-current`는 성공했다. 실제 스테이징은 하지 않았고 index는 비어 있다. 기본 sandbox에서는 `.git/index.lock` 생성 권한 부족으로 첫 dry-run이 실패했지만, 승인 검토를 거친 동일 dry-run에서 성공했다. 이는 Git 데이터 손상이나 commit 오류 재현이 아니다. `.gitignore`의 target/.tools/.env/*.log 제외도 확인했다.

**선택한 최신 소스만 최초 커밋할 수 있는 상태**다. 최종 커밋 전 변경 후보를 검토하고 별도 승인받아야 한다. 전체 폴더를 `git add .`로 추가하여 오래된 복사본과 APK까지 섞지 않는다. 기록된 과거 W1 스냅샷이 없으므로 현재 상태를 최초 기준점으로 삼고, 존재하지 않는 W1 커밋을 만들었다고 보고하지 않는다. 사용자 이름/이메일, 원격 권한, 실제 commit/push 성공 여부는 아직 검증하지 않았다.

임시 테스트 비밀키·인증서·메일·classpath·빌드 산출물은 프로젝트 밖에 있다. 광범위한 과거 파일 전체의 secret scan 완료를 주장하지 않는다. 커밋·푸시는 수행하지 않았다.

## 잔여 위험과 범위 밖

- 실제 메일 어댑터는 여전히 미설정이다. 테스트 메일과 localhost TLS 검증이 운영 SMTP/TLS 배포 완료를 뜻하지 않는다. 메일 전달의 DB commit 전후 실패를 완전히 다루려면 outbox가 필요하다.
- 존재하지 않는/완료 계정은 202이지만 실제 전달 장애 계정은 503일 수 있다. 응답 시간 및 장애 응답 차이에 따른 계정 상태 추측은 잔여 위험이다. 운영 전 비동기 발송/응답 정책을 검토한다.
- 인증 재발급은 메일 소유권을 증명하기 전에 기존 링크를 무효화하므로 타인이 반복 요청하면 불편을 줄 수 있다. 한도는 이를 완화하지만 근본적인 분산 서비스 거부 방어는 아니다.
- H2 기반 검증만 수행했다. MySQL concurrency/정식 schema migration/복구, production rate/retention/부하, 유출 비밀번호 목록, 의존성 보안 점검은 별도 작업이다.
- 격리 서버 제어 키는 같은 Windows 계정의 로컬 프로세스로부터 보호하는 경계가 아니다. 합성 데이터 전용이며 키/토큰/실행 폴더를 공유하지 않는다. self-signed 인증서는 QA 신뢰 설정이 필요하다.
- W2-B02 시간표 DTO 불일치, W2-B03 계정 없는 로컬 DB는 이번에 변경하지 않았다. W2-B04 중 격리 서버 준비는 완료했으나 Android 인증서 신뢰/네트워크/로그인 UI는 미구현·미검증이다.

W1.1 승인 범위의 안정화는 완료했다. W2를 자동 시작하거나 실제 사용자 데이터 이전·외부 공개를 진행하지 않는다.
