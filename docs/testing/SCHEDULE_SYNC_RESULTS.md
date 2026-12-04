# 일정 동기화 및 통합 관리 도구 검증 결과 — 2026-11-28

## 구현

- Backend: ScheduleSync/SyncModels/ScheduleSyncController/SyncErrors. 인증 계정별 UUID 일정, revision 조건부 쓰기, 성공 요청 멱등성, 삭제 기록, 증분 pull, 작업 결과 조회. 기존 numeric 일정 API는 변경하지 않음.
- Web: scheduleSync.ts/SyncSchedules.tsx 및 api.ts/App.tsx 연동. 실제 CRUD, 영속 outbox, 계정·origin 분리, 명시적 충돌 해결, 재연결/새로고침, 다중 탭 저장소 잠금. 기존 인증 UI 유지.
- Android: AccountScheduleClient.kt/AccountSyncActivity.kt, 메인 메뉴/manifest 연결. 별도 계정 파일 저장소, AtomicFile, HTTPS, Keystore refresh token, 재연결·foreground 동기화. SQLite 데이터/마이그레이션 없음. QA만 사용자 인증서 신뢰 설정 추가.
- iOS: SharedSchedules.swift 및 AccountRepository/DiaryModel/ContentView 최소 연결. 기존 Keychain 인증, 별도 계정 저장소/outbox 및 충돌 UI. Windows에서 컴파일/실행 미검증.
- 관리: LifeDiaryManage.cmd, scripts/LifeDiaryManage.ps1, Test-LifeDiaryManage.ps1. 일반/QA 메뉴, PID+시작시각 확인, 포트 충돌, STOP 확인, 로그, 인증서, 합성 메일, 테스트. 현재 일반 Backend 배포 설정과 LifeDiary MySQL 서비스 매핑은 미확정이므로 기본 상태에서 실행 차단.

## 검증 결과

| 검증 | 결과 | 범위/한계 |
|---|---|---|
| Backend H2 | 64 실행 / 실패 0 | 기존 55개 + 새 sync 4개 + 테스트 클래스 상속으로 재실행된 기존 도메인 5개. 동시 수정은 정확히 하나 성공/하나 409 확인 |
| Web Vitest | 36 통과 | 기존 인증 23, 읽기 경쟁 5, outbox/재시도/충돌/삭제/저장 실패 8 |
| Web build | 통과 | TypeScript + Vite |
| 실제 HTTPS proxy | 통과 | 실제 ApiClient 쿠키와 mobile Bearer로 생성→수정→조회→삭제, IDOR, 409/410, 동일 작업 재전송, 인증 회귀. 네이티브 실행을 대신하는 증거는 아님 |
| Android | QA APK 빌드, 기존 JVM 테스트 9 통과 | 앱 설치하지 않음. 새 transport/Keystore/파일 outbox의 기기 통합 테스트는 미검증 |
| iOS | 소스 계약 대조 | Xcode/Swift 컴파일 및 기기 테스트 미검증 |
| Manager 안전 검사 | 통과 | mock으로 확인 취소/미확인 서비스/비소유 PID 차단. 실제 운영 서비스 제어하지 않음 |
| Manager QA lifecycle | 통과 | HTTPS/H2 시작·상태, Web 시작·포트 확인·종료, QA 종료·포트 닫힘. 새 CA 확장 포함 인증서로 생성/시작 성공. 신뢰 저장소 설치/제거 자체는 미실행 |

실제 HTTPS 검증에서 servlet 오류 재디스패치로 409가 401이 되는 문제를 발견해 SyncErrors로 해결했다. Android mobile refresh 요청의 `token` 필드와 iOS queryItems 경로 사용을 실제 기존 API 계약에 맞췄다.

수동 수정된 esbuild 허용 설정, Maven/keytool NativeCommandError 처리, Vite 127.0.0.1 프록시/TLS 검증, globalThis.fetch.bind는 보존했다. P2 실행 스크립트에는 QA 인증서 CA 확장만 추가했다.

## 결과 파일과 실행

- 관리 도구: 저장소 루트 `LifeDiaryManage.cmd`; [실행 설명](LIFEDIARY_MANAGE.md).
- 계약/수동 QA: [SCHEDULE_SYNC.md](../contracts/SCHEDULE_SYNC.md).
- 최종 Backend 보고서: `C:/Users/USER/AppData/Local/Temp/LifeDiary-Managed-QA-6b8886dcdec44817a6b8edff9eea0654/target/surefire-reports`.
- Web 빌드: `C:/Users/USER/AppData/Local/Temp/LifeDiary-Web-P2-20261127/dist`.
- Android QA APK: `C:/Users/USER/AppData/Local/Temp/LifeDiary-Android-Sync-20261128/app/build/outputs/apk/qa/app-qa.apk`.
- Android 테스트: 같은 외부 Android 폴더의 `app/build/reports/tests/testQaUnitTest/index.html`.
- Manager 검증 상태/로그: `C:/Users/USER/AppData/Local/Temp/LifeDiary-Manager-Validation-20261128`.

테스트에서 시작한 QA Backend/Web은 종료했다. 실제 MySQL, 기존 서버/APK, 기존 사용자 데이터는 변경하지 않았고 Git commit/push/merge를 하지 않았다. 외부 빌드/로그 폴더는 검증 근거로 보존했다.

## 남은 위험/범위

1. 실제 Android↔Web↔iOS 기기 QA와 iOS 빌드 필요. 네이티브 앱이 완료 검증됐다고 표시하지 않는다.
2. 새 계정 일정 화면의 신규 입력은 날짜 전용이다. TIMED/ALL_DAY 서버 payload는 보존하지만 시간 범위 편집 UI/알림 연결은 아직 없다. 기존 로컬 캘린더 기능은 유지된다.
3. 기존 로컬/numeric 서버 일정은 자동 이전하지 않는다. 사용자의 동의를 받는 별도 가져오기·ID 매핑 절차가 필요하다.
4. 다른 도메인의 공통 sync, pagination, revision 전체 이력, receipt/tombstone 보존·개인정보 삭제 정책은 미구현. 새 일정 API를 기존 일기/후기 FK에 임의 연결하지 않는다.
5. 계정 화면을 연 뒤 오프라인 편집은 큐에 보존하지만 오프라인 cold-start 로그인과 종료된 앱의 백그라운드 동기화는 지원하지 않는다. 브라우저 저장소 자체를 삭제하면 미전송 데이터는 복구되지 않는다.
6. 일반 Backend 배포/MySQL 인증 통합/운영 Web 프록시/물리 기기 TLS는 별도 검증 대상이다. 현재 소스의 H2 경계는 유지된다. 일반 서비스 제어 구현은 실제 서비스에 대해 실행하지 않았다.
