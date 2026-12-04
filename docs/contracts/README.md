# P2-0 공통 API 계약

2026-11-28 갱신. **일정 전용 sync API와 계정 저장소 구현**: [SCHEDULE_SYNC.md](SCHEDULE_SYNC.md)를 우선 참고한다. 아래 일반 계약 중 시간표·일기·AI 동기화는 여전히 제안 단계다.

이 폴더는 Android·Web·iOS 공통 DTO, JSON Schema, 합성 예제와 검증 코드를 제공한다. 제품 DB 스키마·Android·기존 API를 변경하지 않는다. iOS 커밋 cce5c41의 API.swift, AccountRepository.swift, Models.swift, LocalDatabase.swift 및 코어 테스트를 정적으로 대조했다. IOS_COMPATIBILITY.md에 현재 계정 API 대응과 신규 계약 차이를 기록했다. Windows에서 Swift/Xcode 테스트를 실행한 것은 아니다.

## 구현 상태

| 영역 | 상태 |
|---|---|
| /api/v2/auth/* | 기존 W1.1 구현; EXISTING_AUTH_API.md 참고 |
| 기존 schedules, diaries, routines, ai 계정 API | 기존 DTO 유지 |
| /api/v2/sync (SCHEDULE만) | 구현 및 격리 H2 검증; SCHEDULE_SYNC.md 참고 |
| timetables, diary-drafts, diary-entries, diary-generations | 제안 계약. 신규 API 아직 호출 금지 |
| 신규 UUID/revision/operationId/출처·승인 | 아래 계약과 합성 검증만 제공 |
| Android·iOS·Web 계정 일정 동기화 | 별도 계정 저장소/화면 구현. 기존 SQLite 자동 이전 없음. iOS 실행 미검증 |

Web은 미구현 기능을 미연동으로 표시한다. 예제를 화면 데이터나 실제 서버 성공 응답으로 사용하지 않는다.

## 1. 식별·시간·소유권

- 신규 리소스 ID는 소문자 canonical UUID(8-4-4-4-12). Swift UUID.uuidString은 wire 직렬화 시 lowercased()로 정규화한다. 기존 인증 UUID의 대소문자 처리나 Long ID 계약은 변경하지 않는다. 클라이언트 생성 UUID를 허용해도 소유권 증명으로 사용하지 않는다.
- ownerId는 요청에서 받지 않는다. 서버가 인증 주체에서 결정하고 조회·쓰기·부모 관계 모두 소유권을 검사한다. DTO는 추가 필드를 거절한다.
- 기존 Long ID/설치 UUID는 유지한다. 계정·설치·엔터티 종류·기존 ID→신규 UUID 매핑은 승인된 이전에서만 생성한다.
- revision은 서버가 증가시키는 양의 정수이며 JSON에는 10진 문자열로 전달한다. JavaScript 정밀도 손실을 피한다. "0"은 기존 확정본 없음이라는 publish 전제조건에만 사용한다.
- 생성·수정 시각은 UTC RFC3339, 일기 날짜는 YYYY-MM-DD, 반복 규칙은 IANA zoneId. 조회 기기 시간대 때문에 일기 날짜를 바꾸지 않는다.
- 일정의 TIMED/DATE_ONLY/ALL_DAY는 향후 명시적으로 구분한다. 기존 nullable startAt/endAt을 조용히 치환하지 않는다. 시간 구간은 [시작, 종료).

## 2. operationId·멱등성·충돌

신규 생성/수정/삭제/승인 요청은 operationId UUID를 사용하고, 기존 리소스 쓰기는 baseRevision을 요구한다. operation.schema.json은 UPDATE 작업 예제 계약이다.

서버의 (인증 계정, operationId)를 유일하게 저장한다. method·정규화 route·canonical payload 해시를 비교하여 같은 작업/같은 내용은 이전 결과, 같은 작업/다른 내용은 409 OPERATION_PAYLOAD_MISMATCH로 처리한다. 다른 계정의 작업 결과는 조회할 수 없다.

소유권 검증, revision 조건부 갱신, 도메인 변경, 변경 이력, 작업 결과는 같은 트랜잭션에 기록한다. 외부 AI 호출 동안 DB 트랜잭션을 장시간 유지하지 않는다.

- 기준 revision 불일치: 409 REVISION_CONFLICT. base/current/local을 보존한다.
- 기준 revision 누락: 400 REVISION_REQUIRED.
- 결과 응답 유실: 동일 operationId로 결과 조회/재시도. 새 ID로 자동 재생성하지 않는다.
- receipt 보존기간 종료: 자동 신규 작업으로 취급하지 않고 재조회·사용자 확인을 요구한다.
- 본문·일정 시각은 마지막 도착 값으로 덮어쓰지 않는다. 독립 필드 병합도 같은 기준 버전을 증명한 경우만 향후 허용한다.
- 삭제 대 수정: 자동 부활·자동 삭제 금지. tombstone과 미전송 편집을 보존한다.
- operationId 중복 방지와 revision 충돌 검사는 서로 대체하지 않는다.

## 3. 시간표 슬롯

timetable.schema.json은 한 과목/업무 그룹의 신규 payload다. 이름은 identity가 아니며 groupId/slotId를 안정적으로 유지한다.

요일은 월=1~일=7. startMinute/endMinute는 0~1439이고 endDayOffset은 0 또는 1이다. duration=endMinute+1440*endDayOffset-startMinute는 1~1440분이어야 한다. 정확히 다음날 00:00은 endMinute=0, endDayOffset=1이다.

현재 Android RoutineTime.day는 월=0~일=6: +1/-1 매핑. 기존 endMinute는 1440 이상 가능: endDayOffset=floor(endMinute/1440), endMinute=endMinute%1440. 역변환은 합산한다. slotId는 최초 매핑 후 유지하며 매 동기화마다 새로 생성하지 않는다.

- startsOn/endsOn 양끝 포함, 차이 최대 730일. 그룹·슬롯을 원자적으로 저장한다.
- 같은 날짜 여러 슬롯 허용. 회차 identity=(groupId,slotId,localDate).
- 특정 회차 취소/시간·장소 변경은 예외로 저장. 완료/후기 연결 회차를 규칙 편집으로 삭제·재생성하지 않는다.
- DST의 존재하지 않거나 모호한 현지 시각은 임의 보정하지 않고 거절/명시적 해결한다.
- 제안 API: POST/GET /api/v2/timetables, GET/PUT/DELETE /{id}, GET /{id}/occurrences?from=&to=, 회차 예외 하위 리소스. 미구현.

## 4. Diary Draft / Published / Revision

diary.schema.json은 Draft 편집본 DTO다. 직접 작성도 Draft부터 시작한다. 날짜별 확정 일기는 1개, 같은 날짜 여러 초안은 허용한다.

Draft revision과 Entry published revision은 별개다. Draft는 basePublishedRevision을 기록한다(없음은 "0"). 자동 저장은 Draft에만 적용하며 확정본을 변경하지 않는다.

publish.schema.json의 operationId/draftRevision/basePublishedRevision을 원자적으로 검사한다. 정확히 검토한 초안 버전만 확정한다. 충돌 후 자동 재승인하지 않는다. 승인 이벤트의 사용자·시각·published revision은 서버가 작성한다.

- 초안은 확정 목록·생활 통계에서 제외.
- 내용 revision은 immutable. 과거 버전 복원은 새 Draft를 만들며 바로 확정하지 않는다.
- 일정 연결은 명시적인 DiaryLink. 같은 날짜라는 이유로 연결되었다고 표시하지 않는다.
- 제안 API: POST/GET /api/v2/diary-drafts, GET/PUT/DELETE /{id}, POST /{id}/publish; GET /api/v2/diary-entries, GET /{id}, GET /{id}/revisions, POST /{id}/restore. 미구현.

## 5. AI 출처·선택·승인

origin은 MANUAL/AI_CHAT/AI_RECORDS/LEGACY_UNKNOWN. generatedByAi boolean만으로 승인·출처를 증명하지 않는다. AI origin은 generationId와 비어 있지 않은 sourceRefs(type,id,revision)를 요구한다. 수동 수정 후에도 AI 생성 이력을 보존한다.

provider/model/promptVersion/근거 사용 동의 범위·시각은 향후 생성 이력 모델에 기록한다. 해당 메타데이터·소유권은 서버 검증 대상이며 이 DTO validator만으로 증명되지 않는다.

- AI_CHAT: 사용자가 선택한 대화·메시지만. AI_RECORDS: 명시적으로 선택한 기록만. 같은 날짜 전체를 묵시적으로 포함하지 않는다.
- 모든 근거의 계정 소유권·revision 확인. 가져온 assistant 메시지를 신뢰된 서버 생성 메시지로 자동 승격하지 않는다.
- 빈 근거 거절, 일정 계획과 실제 경험 분리, 추측 감정을 confirmedMood로 저장 금지.
- AI 결과는 Draft. 생성 도중 Draft가 바뀌면 별도 후보 또는 충돌로 보존하며 덮어쓰기 금지.
- 원문 snapshot은 일반 로그와 분리하고 삭제·보존 정책을 먼저 확정. 해시만으로 원문을 복원할 수 있다고 주장하지 않는다.
- 제안 API: POST /api/v2/diary-generations, GET /{id}. PENDING/RUNNING/SUCCEEDED/FAILED는 생성 상태이며 사용자 확정과 별개. 미구현.

## 6. 동기화·기존 데이터 보호

제안 API: POST /api/v2/sync/push, GET /pull?cursor=, GET /operations/{operationId}, 일관된 snapshot 시작/페이지 조회. 미구현.

서버 변경 순서는 commit 순서 기반이다. 클라이언트 시각이나 단순 sequence 할당 순서만으로 cursor를 만들지 않는다. 초기 후보는 계정별 순서 직렬화다.

로컬 편집+Outbox, pull 적용+cursor를 각각 원자적으로 저장한다. 저장소·Outbox·cursor·응답 세대를 계정별로 격리한다. 계정 전환 후 이전 응답/작업을 새 계정에 적용하지 않는다.

cursor 만료 시 snapshot을 받아도 Outbox를 초기화하지 않는다. 삭제와 미전송 편집 충돌은 보존한다. 기기 알림 등록 ID는 동기화하지 않는다. 원본 파일과 캐시를 구분한다.

실제 Android LocalStore 변경과 기존 기록 이전은 별도 승인. 로그인은 귀속·업로드 동의가 아니며 원본 삭제·자동 병합을 하지 않는다.

## 7. 하위 호환성 게이트

신규 모델은 신규 리소스에서만 사용한다. 기존 v2 DTO·응답·동작을 변경하지 않는다. 미승인 복제/양방향 동기화도 만들지 않는다.

승인된 이전으로 데이터가 새 모델로 전환되면 구 API의 무버전 PUT이 신규 revision 보호를 우회하지 못하게 해야 한다. 제안은 legacy mapping의 TRANSFERRED 표시와 409 LEGACY_WRITE_REQUIRES_UPGRADE다. **이는 향후 API 변경 승인을 받은 뒤 적용할 정책이지 현재 구현이 아니다.** 전환 전 기존 쓰기 의미는 유지한다.

구 API로 표현할 수 없는 여러 슬롯을 조용히 축소해 반환하지 않는다. 아직 구현되지 않은 capability를 광고하지 않는다. 기존 데이터의 과거 승인 여부는 LEGACY_UNKNOWN으로 보존하며 승인 이력을 만들어 넣지 않는다.

## 8. 검증과 다음 단계

실행: node --test docs/contracts/contract.test.mjs

외부 패키지 없이 이 폴더 Schema가 사용하는 키워드와 합성 예제·요일/자정 왕복·소유자 주입·revision·AI 출처·publish 전제조건을 검증한다. contract-validator.mjs는 범용 JSON Schema 구현이 아니며 서버 인증/DB/충돌 구현 테스트도 아니다.

플랫폼 체크리스트:
- Kotlin: Long ID를 UUID로 임의 재해석하지 않기, day 0..6와 endMinute 매핑, 대형 revision 문자열.
- TypeScript: revision을 Number로 변환하지 않기, cookie/CSRF 분리, 날짜를 UTC 자정으로 치환하지 않기.
- Swift: UUID/date-only/zone/DST/큰 revision·nullable 필드 왕복 예제 적용. iOS V2 소스 대응은 IOS_COMPATIBILITY.md 참고. 새 P2 계약의 Swift 디코딩과 실행은 후속 검증.
- 공통: 같은 JSON 입력→같은 시간표/초안 결과, 계정 전환 응답 격리, 충돌 시 작성 내용 보존.

미결정: receipt/tombstone/근거 snapshot 보존기간, MySQL 영속 구현·migration, 실제 sync API, Android/iOS 클라이언트 적용. 이번 산출물은 이를 구현 완료로 표시하지 않는다.

## 9. 추가 기계 판독 계약

- schedule.schema.json: 신규 공통 일정 snapshot. TIMED는 UTC startAt 및 zoneId, 선택적 endAt; DATE_ONLY는 날짜만; ALL_DAY는 [date,endDateExclusive). 현재 V2 DTO에 직접 전송하지 않는다. 저장 status는 UPCOMING/COMPLETED/CANCELED, 시간 경과 표시는 별도 파생한다. 기존 IN_PROGRESS 값을 새 enum으로 조용히 이전하지 않는다.
- published.schema.json: 서버 응답 전용 Entry. approval.actorId/approvedAt은 서버가 지정하며 publish 요청에서는 거절된다. approvedRevision/currentRevisionId는 diary-revision.schema.json의 정확한 내용을 가리킨다.
- diary-revision.schema.json: immutable 내용·출처 snapshot. 수정은 새 revision, 복원은 새 Draft. 기존 snapshot을 갱신하는 PUT은 정의하지 않는다. DTO 검증은 실제 저장 불변성이나 승인자의 신원을 증명하지 않으며 서버 테스트가 후속으로 필요하다.
- 공통 문자열 한도: 신규 JSON Schema는 Unicode code point 수를 센다. 기존 Java @Size 및 iOS utf16.count는 UTF-16 code unit 기준이라 이모지 길이 경계가 다르다. 기존 API 한도를 그대로 유지하고 신규 서버 구현 시 같은 규칙의 검증 벡터를 적용한다.

