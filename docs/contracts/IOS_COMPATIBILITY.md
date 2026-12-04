# iOS 소스 호환성 확인

2026-11-28. 통합된 cce5c41의 Swift 소스를 정적으로 확인했다. Windows에서 Xcode/SwiftUI 빌드나 Simulator 테스트를 재실행하지 않았다. ios/README.md의 Mac 테스트 결과는 이전 실행 기록으로 구분한다.

| Swift 파일 | 확인 내용 | 공통 계약과의 관계 |
|---|---|---|
| ios/ios/API.swift | mobile/login, mobile/refresh의 token 필드, Bearer, HTTPS, 액세스 메모리·갱신 Keychain 저장 | W1.1 모바일 계약과 대응. 쿠키 Web 채널과 분리 |
| ios/ios/AccountRepository.swift | /api/v2 일정·후기·일기·루틴·대화·제안·초안, 날짜별 일기 | 기존 서버 API 연결. 신규 P2 UUID/revision API 사용 아님 |
| V2RoutineInput | 같은 시간 쌍으로 표현 불가능한 슬롯을 저장 전에 거절 | 손실 방지. 여러 시간대는 신규 슬롯 API 필요 |
| ios/ios/DiaryModel.swift | 기기/계정 모드 분리, 저장 전 현재값 비교 | 비교와 쓰기 사이 경합은 남음. 원자적 revision 계약 필요 |
| ios/ios/LocalDatabase.swift | 기기 기록 SQLite 저장 | 로그인 시 기존 기록 자동 업로드나 공통 Outbox 동기화로 간주하지 않음 |
| ios/Tests/CoreChecks.swift | 기존 V2 JSON 및 로컬 동작 검사 소스 | 새 P2 스키마 디코딩 검사는 추가 단계 |

Android는 기기 SQLite 중심, iOS는 기기 모드와 온라인 계정 모드가 존재한다. Web 골격은 쿠키 인증을 연결한다. 이 차이를 숨기지 않으며 세 플랫폼 데이터 동기화 완료로 표시하지 않는다.

신규 계약 적용 전 체크: 기존 Int64 ID와 UUID 매핑, 월0~일6 인덱스 변환, 자정 넘는 endMinute, date-only 의미, 큰 revision 문자열, 승인한 초안 버전, 계정별 Outbox와 cursor. Swift UUID.uuidString은 신규 소문자 wire 규칙에 맞춰 정규화해야 한다. 기존 V2 UUID/숫자 ID를 무단 변경하지 않는다.

iOS 코드 자체는 이번 작업에서 수정하지 않았다. 실제 이전·모델 변경·동기화 적용은 후속 승인 범위다.
