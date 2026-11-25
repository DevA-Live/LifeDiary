# W0 — Synchronization Policy

2026-11-24 / 현재 구현 조사와 권장 정책 분리 / 구현 및 실제 계정 검증 없음.

## 현재 상태

- `LocalStore.kt`: 로컬 Long ID는 `1_000_000_000 + sequence`. 서로 다른 기기에서 동일 값이 생길 수 있어 전역 ID로 사용할 수 없다.
- `Schedules.kt#importServer`: 이전 서버 데이터를 가져와 `imported(kind:id)` 표시 후 기존 로컬 레코드는 덮어쓰지 않는 일회성 복사. 양방향 동기화, 소유 계정 연결, 삭제 전파 기능은 아니다.
- `DeviceJournal.kt`: 대화·일기는 기기에 저장하고 AI 제안은 사용자가 확인하면 로컬 적용. 일부 제안에 스냅샷/15분 만료가 있으나 일반 데이터 충돌 제어는 아님.
- 엔티티 일부에 updatedAt이 있으나 전반적인 `@Version`, 서버 change cursor, tombstone, outbox, idempotency 처리 없음.
- Android `RoutineTime` 목록은 요일별 다른 시간·복수 시간대를 표현하지만 Backend `WeeklyRoutine`/`RoutineController.Input`는 daysMask + 단일 start/end만 표현한다. 기존 API로 새 시간표를 왕복시키면 손실 위험이 있다.
- Diary는 기기 date 키, 서버 `(clientId,date)` 유일성. 여러 기기의 같은 날 일기를 조용히 덮어쓰면 안 된다.

## 권장 동기화 계약

작은 JSON 데이터와 미디어를 분리한다. 서버가 계정별 권한·revision·변경 순서를 판정하고 Android는 오프라인 편집을 보존한다.

| 데이터 | 초기/일상 동작 |
|---|---|
| 최근 30일 기록, 진행 중 일정·프로젝트 | 로그인/앱 복귀 시 우선 pull, 로컬 저장 후 즉시 push 시도. 연결 시 수 초 이내 목표이나 SLA는 아님 |
| 과거 기록 | 제목·날짜·종류·revision·삭제 상태 등 메타데이터부터 페이지 단위 동기화. 본문은 열람 시 또는 오프라인 고정 시 받음 |
| 원본 이미지·영상 | 자동 전체 동기화 금지. 썸네일 우선, 원본은 사용자 요청/오프라인 고정 후 받음 |
| 아직 업로드하지 않은 기록 | 가장 높은 보존 우선순위. 로그인 실패·용량 초과·앱 재시작으로 버리지 않음 |

### 식별자와 버전

- 서버/새 클라이언트 식별자는 UUID. 이전 localId와 연결하는 `(accountId, deviceId, kind, localId) → serverId` 매핑 사용. 숫자 ID 또는 일정 이름만으로 합치지 않음.
- 요청의 ownerId는 받지 않거나 무시하며 principal에서 결정한다. 생성 시 서버 revision=1, 갱신은 baseRevision 또는 If-Match 필수. DB 원자 비교 후 revision 증가.
- 변경 로그 순서는 서버 커밋 순서를 반영하는 계정별 cursor. 기기 시계/updatedAt만으로 누락 없는 증분 동기화를 구현하지 않는다.
- 기존 앱 구조는 repository 어댑터와 추가 동기화 메타데이터로 확장. 단순 로그인 구현만으로 이 계약이 완성됐다고 표시하지 않음.

### Outbox와 재시도

로컬 데이터 변경과 outbox 삽입을 하나의 SQLite 트랜잭션으로 수행. 각 작업은 `operationId, accountId, deviceId, entityId, operation, baseRevision, payloadHash, state` 포함. 기기 재부팅 뒤 재개할 durable worker가 필요하다.

서버는 `(accountId, operationId)` unique와 요청 hash를 검증한다. 같은 키+같은 본문은 최초 결과 재전달, 같은 키+다른 본문은 409. 적용/중복 기록 저장은 같은 트랜잭션. 계정 소유권 검사는 중복 응답 반환 전에도 수행한다.

동일 레코드 작업은 순서 보장, 부모 생성 ACK 후 자식/첨부 업로드. 401은 토큰 갱신 한 번 후 보류, 403은 재전송 중단, 409는 충돌 큐, 429는 Retry-After, 5xx/네트워크는 지수 backoff+jitter. 무한 빠른 반복 금지. 로그아웃 시 해당 계정 worker와 업로드를 중지한다.

### Pull·충돌·삭제

- 페이지의 레코드 적용과 cursor 저장을 로컬 트랜잭션으로 묶는다. Web은 SSE/폴링을 갱신 힌트로 사용할 수 있으나 누락 복구는 cursor pull이 담당한다.
- 서버 최신 revision과 baseRevision 불일치 → 409 + 권한 검증된 최신 스냅샷. 마지막 저장 우선 방식으로 본문을 폐기하지 않는다.
- 일정 시간·금액·일기 본문·반복 규칙은 사용자 비교 선택 또는 양쪽 사본 보존. 서로 다른 필드 자동 병합은 동일 base 스냅샷이 있고 충돌 없음이 입증될 때만 허용.
- 삭제 대 수정 충돌도 자동 부활/자동 삭제 금지. 삭제 tombstone과 로컬 수정 사본을 모두 보존해 사용자 결정 대기.
- 오프라인 생성→삭제는 서버 미전송임이 확실하면 로컬 취소 가능. 서버 적용 여부 불명확하면 operationId 조회 후 tombstone 전송.
- tombstone 보존 초안 90일. 이보다 오래 접속하지 않은 기기는 만료 cursor를 거부하고 전체 메타데이터 재동기화한다. 미전송 로컬 작업은 별도로 보존하고 서버에서 사라진 ID를 자동 재생성하지 않는다.
- 미디어 삭제는 메타데이터 삭제/휴지통과 원본 정리를 분리. 구체 정책은 [DATA_LIFECYCLE](DATA_LIFECYCLE.md).

### 반복 일정 호환

V2 DTO에 `times[{day,startMinute,endMinute}]`, zoneId, 기간, recurrenceRevision을 추가하는 설계가 필요하다. 기존 daysMask 단일 시간은 lossless 변환 가능하나 역변환은 불가능할 수 있으므로 구형 클라이언트로 쓰기 금지/업데이트 안내. 회차 키는 `(routineId, slotId, localDate)`를 기본으로 삼아 중복 생성을 차단하고 개별 수정·후기 연결을 보존한다. 이름 기준 UI 묶음은 계정 내 관리 편의이며 전역 식별자가 아니다.

## 사용자 상태

`기기에만 저장 / 동기화 대기 / 전송 중 / 동기화됨 / 연결 끊김 / 로그인 필요 / 충돌 해결 필요 / 업로드 실패 / 원본 다운로드 필요`를 기록·첨부별 표시한다. 텍스트 ACK만으로 사진까지 동기화됨이라고 표시하지 않는다. 마지막 성공 시간·재시도·오류 설명 제공.

## 승인 후 검증

두 개의 합성 계정·기기로 중복 재전송, 응답 유실, 역순 전송, 동시 수정, 삭제 충돌, 동일 일자 일기, UUID 매핑, 토큰 만료, 계정 전환, 오래된 cursor, 요일별/자정 넘는 시간표, 캐시 eviction 중 미업로드 보호를 검증한다. 현재 동기화 테스트 통과를 주장할 근거는 없다.
