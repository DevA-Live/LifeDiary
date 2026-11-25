# W0 — Storage Architecture

조사일: 2026-11-24. 상태: 정적 소스 조사 및 제안, 구현 아님.
대상: `LifeDiary-current`의 Android 0.1.1 및 Spring Backend. 이전 별도 W0 감사 문서는 현재 작업공간에서 찾지 못했으므로 이 문서 묶음을 W0 추가 조사 기준으로 삼는다. `.env`, 실제 SQLite/MySQL, 사용자 사진·로그·계정은 읽지 않았다. 서버 실행이나 클라우드 리소스 생성도 하지 않았다.

## 현재 구현

| 항목 | 확인된 상태와 근거 |
|---|---|
| 기기 기록 | `android/app/src/main/java/com/lifediary/app/LocalStore.kt`: SQLiteOpenHelper, `life-diary.db`, `documents(kind,id,body)` JSON과 `sequence`. 앱 전용 데이터 영역. 실제 기기 파일 위치·용량은 조사하지 않음 |
| 저장 종류 | schedule, routine, review, diary, chat, pending, reminder, imported. 일정·일기 기본 CRUD는 로컬 |
| 서버 기록 | `backend/src/main/java/com/lifediary/*Repository.java` 및 엔티티: MySQL/JPA. 이전 서버 기록과 AI 대화 저장 API가 남아 있음 |
| 사진·파일 | 앱 사진 선택/복사, 첨부 메타데이터 엔티티, 업로드·다운로드 컨트롤러, 객체 스토리지 연동을 소스에서 찾지 못함. 휴대폰에 실제 사진이 있다고 가정하지 않음 |
| 여행·노트북 | 요청은 있었으나 아직 도메인 구현 없음. 일정 Schedule을 여행 Event 컨테이너와 동일시하지 않음 |
| 원본/썸네일·스트리밍 | 미구현. OllamaGateway의 `stream=false`는 AI 응답 설정이며 파일 스트리밍 지원을 의미하지 않음 |
| 캐시 정리·용량 정책 | 미구현. 현재 SQLite는 유일한 원본일 수 있어 캐시로 취급해 정리하면 안 됨 |
| 백업 | AndroidManifest의 `allowBackup=false`. 서버 볼륨은 존재하지만 자동 백업·복구 검증 근거 없음 |

## 권장 L1/L2/L3 구조 — 승인 후 개발

```text
Android: 계정별 로컬 기록 + outbox + 미업로드 원본(보호)
             │ 인증·메타데이터 동기화
Spring: 기존 도메인 서비스 + 소유권 검사 + 파일 발급 API
             ├─ MySQL: 소유자, 버전, 첨부 메타데이터
             └─ 비공개 객체 스토리지: 원본 / 썸네일 / 영상 파생본
Web: 동일 API → 메타데이터 우선 표시 → 필요할 때 다운로드
```

- L1: 작은 텍스트 기록은 오프라인 원본/복제본으로 유지. 동기화 완료된 미디어만 제거 가능한 캐시로 분리. 아직 업로드하지 않은 파일은 별도 durable staging에 두며 OS 임시 캐시 디렉터리에 두지 않는다.
- L2: MySQL에 원본 바이너리를 넣지 않고 비공개 객체 스토리지에 보관. 서버가 업로드 완료·무결성·검사를 확인한 경우만 `AVAILABLE`로 전환한다.
- L3: 권한 확인 → 단기 URL 발급 → 임시 파일로 다운로드 → checksum/길이 확인 → 원자적 캐시 교체. 중단 시 원본 보유 여부와 재시도 UI 제공.

### 첨부 메타데이터 제안

`attachmentId(UUID), ownerId, parentType/parentId, originalName, objectKey, objectVersion, mediaType, byteSize, checksumSHA256, width/height/duration, thumbnailKey, processingState, createdAt, revision, deletedAt`.
부모와 첨부의 owner 일치를 서버에서 검사한다. 원래 파일명은 표시용이며 저장 경로나 권한 근거로 쓰지 않는다. DB에는 만료되는 서명 URL을 저장하지 않는다. 로컬에는 `localPath, downloadState, lastAccessAt, pinned, dirty, verifiedRevision`을 별도 관리한다.

### 업로드·다운로드

1. 인증된 초기화 요청에서 부모 소유권·형식·용량·계정 할당량 검사, uploadId와 추측 불가능한 objectKey 발급.
2. 소형 파일은 제한된 업로드, 큰 파일은 multipart/resumable upload. 사용자에게 전송량·진행률·중지·재시도 표시. 파트별 번호/ETag와 checksum을 기록하되 multipart ETag를 SHA256으로 취급하지 않음.
3. 완료 API는 소유권을 다시 확인하고 실제 저장 길이·checksum·검사 결과를 검증한다. 클라이언트의 완료 선언만 신뢰하지 않는다. 동일 uploadId 완료는 멱등 처리.
4. 격리 구역에서 파일 시그니처·디코딩·크기 검증, 악성코드 검사, 썸네일 생성. 실패 원본은 공개하지 않으며 사용자에게 이유 표시.
5. 다운로드는 첨부마다 owner 검증 후 짧은 URL 발급. Range 요청으로 재개·영상 탐색 지원을 별도 구현한다. 썸네일도 동일한 접근 통제를 적용한다.

서명 URL은 보유자가 만료 전 사용할 수 있는 임시 접근 수단이며 즉시 회수 가능한 계정 세션이 아니다. 로그/분석 도구에서 쿼리 전체를 제거하고, 만료 후 재개에는 재발급이 필요하다. 공급자 구현은 미선정이며 AWS 문서는 동작 참고용이다. [S3 서명 URL](https://docs.aws.amazon.com/AmazonS3/latest/userguide/using-presigned-url.html)

### 용량·트래픽 정책 초안

- 썸네일 캐시 100MB, 다운로드 원본 캐시 500MB를 초기 기본값으로 제안. 실제 기기 여유 공간에 맞춰 조정하고 변경 UI 제공. 최근 30일 텍스트는 우선 동기화하되 이것이 서버 보관 기한은 아니다.
- LRU 정리는 업로드 검증 완료 + 미수정 + 미전송 참조 없음 + pinned 아님 조건을 모두 만족한 미디어만 대상. 계정이 다르면 캐시를 재사용하지 않는다.
- 대용량 원본은 Wi-Fi에서만 자동 다운로드, 모바일 데이터는 명시적 허용. 메타데이터/썸네일/원본별 사용량을 분리 표시.
- 계정 서버 할당량 초과 시 신규 업로드를 보류하고 로컬 파일을 보존한다. 비용 한도 초과를 원본 자동 삭제 근거로 쓰지 않는다.
- 임시 multipart 미완료 조각만 TTL 정리 가능. 정상 원본, 휴지통, 백업에는 별도 수명 정책 적용: [DATA_LIFECYCLE](DATA_LIFECYCLE.md).
- 클라우드 스토리지·전송·백업 비용은 미산정이며 0원 상시 운영을 보장하지 않는다. 공급자/예산 승인 전 유료 서비스 개설 없음.

## 검증 게이트

실제 사용자 데이터 없이 합성 파일로 ① 중단 재개 ② 위조 MIME/확장자 ③ 대용량·압축폭탄 ④ 계정 교차 접근 ⑤ 캐시 삭제 후 복구 ⑥ 오프라인 원본 보호 ⑦ 할당량 초과 ⑧ 다운로드 범위/만료 ⑨ 백업 복구를 검증해야 한다. 현재 모두 미실행.

파일 유형 allowlist, 실제 내용·크기 검증, 격리 저장을 함께 적용한다. 확장자만 검사하는 방식은 채택하지 않는다. [OWASP File Upload](https://cheatsheetseries.owasp.org/cheatsheets/File_Upload_Cheat_Sheet.html)
