import SwiftUI

struct SharedSchedulesView:View {
 @EnvironmentObject private var model:DiaryModel
 @State private var store:SharedScheduleStore?
 @State private var error:String?
 var body:some View {
  Group {if let store {SharedScheduleEditor(store:store)}else{Text(error ?? "계정 일정 준비 중")}}
   .navigationTitle("계정 일정 동기화")
   .task {do{guard let account=model.account else{throw ExpiredSession()};store=try SharedScheduleStore(repository:model.scheduleSyncRepository(),account:account.id,namespace:model.namespace)}catch{self.error=error.localizedDescription}}
 }
}
private struct SharedScheduleEditor:View {
 @ObservedObject var store:SharedScheduleStore
 @Environment(\.scenePhase) private var phase
 @State private var title="";@State private var date="";@State private var memo=""
 @State private var editing:SharedRow?;@State private var error:String?
 @State private var resolution:SharedOperation?
 var body:some View {
  List {
   Section {Text("새 공통 일정 저장소입니다. 기존 기기/레거시 기록은 자동 이전하지 않습니다.");Button("동기화 / 새로고침"){Task{await store.sync()}}.disabled(store.busy);Text("미전송 \(store.state.outbox.count)개");if let message=store.message{Text(message)};if let error{Text(error)}}
   Section(editing == nil ? "새 일정" : "일정 수정") {
    TextField("일정 이름",text:$title);TextField("날짜 YYYY-MM-DD",text:$date).disabled(editing != nil && editing?.payload?.timeType != "DATE_ONLY");TextField("메모",text:$memo)
    Button("저장") {do{guard !title.trimmingCharacters(in:.whitespaces).isEmpty else{throw AppError("이름을 입력하세요.")};var payload=editing?.payload ?? SharedSchedule(title:title,date:date);payload.title=title;payload.memo=memo;if payload.timeType=="DATE_ONLY"{let formatter=DateFormatter();formatter.dateFormat="yyyy-MM-dd";formatter.locale=Locale(identifier:"en_US_POSIX");formatter.isLenient=false;guard formatter.date(from:date) != nil else{throw AppError("날짜를 확인하세요.")};payload.date=date};try store.enqueue(SharedOperation(entityId:editing?.id ?? UUID().uuidString.lowercased(),action:editing == nil ? "CREATE":"UPDATE",baseRevision:editing?.revision,payload:payload));editing=nil;title="";date="";memo="";error=nil;Task{await store.sync()}}catch{self.error=error.localizedDescription}}
    if editing != nil {Button("편집 취소"){editing=nil;title="";date="";memo=""}}
   }
   Section("계정 일정") {ForEach(store.state.records.values.filter{!$0.deleted}.sorted{$0.id<$1.id}){row in
    VStack(alignment:.leading){Text(row.payload?.title ?? "");Text(row.payload?.date ?? row.payload?.startAt ?? "");Text(row.payload?.memo ?? "");Button("수정"){editing=row;title=row.payload?.title ?? "";date=row.payload?.date ?? "";memo=row.payload?.memo ?? ""};Button("삭제",role:.destructive){do{try store.enqueue(SharedOperation(entityId:row.id,action:"DELETE",baseRevision:row.revision,payload:nil));Task{await store.sync()}}catch{self.error=error.localizedDescription}}}
   }}
   Section("미전송 / 충돌 보관함") {ForEach(store.state.outbox){op in VStack(alignment:.leading){Text("\(op.action): \(op.payload?.title ?? op.entityId)");Text(op.payload?.memo ?? "");if store.state.conflicts.contains(op.operationId){Button("충돌 해결"){resolution=op}}}}}
  }.task{await store.sync()}.onChange(of:phase){_,p in if p == .active{Task{await store.sync()}}}
   .confirmationDialog("보관한 내 변경과 서버 버전 중 선택하세요",isPresented:Binding(get:{resolution != nil},set:{if !$0{resolution=nil}}),titleVisibility:.visible){
    if let op=resolution {Button("서버 버전 사용 (내 변경 버림)",role:.destructive){resolve(op,false)};Button("내 변경 다시 적용"){resolve(op,true)}}
   }
 }
 private func resolve(_ op:SharedOperation,_ local:Bool){do{try store.resolve(op,useLocal:local);Task{await store.sync()}}catch{self.error=error.localizedDescription};resolution=nil}
}


