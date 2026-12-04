import Foundation
import SwiftUI
import CryptoKit
import Network

struct SharedSchedule: Codable {
 var title: String; var timeType = "DATE_ONLY"; var date: String?
 var endDateExclusive: String?; var startAt: String?; var endAt: String?; var zoneId: String?
 var category = "OTHER"; var status = "UPCOMING"; var memo = ""; var location = ""; var notificationEnabled = false
 enum CodingKeys: String, CodingKey { case title,timeType,date,endDateExclusive,startAt,endAt,zoneId,category,status,memo,location,notificationEnabled }
 func encode(to encoder: Encoder) throws {
  var c = encoder.container(keyedBy: CodingKeys.self)
  try c.encode(title,forKey:.title);try c.encode(timeType,forKey:.timeType);try c.encode(date,forKey:.date)
  try c.encode(endDateExclusive,forKey:.endDateExclusive);try c.encode(startAt,forKey:.startAt);try c.encode(endAt,forKey:.endAt);try c.encode(zoneId,forKey:.zoneId)
  try c.encode(category,forKey:.category);try c.encode(status,forKey:.status);try c.encode(memo,forKey:.memo);try c.encode(location,forKey:.location);try c.encode(notificationEnabled,forKey:.notificationEnabled)
 }
}
struct SharedRow: Codable, Identifiable { let id: String; let revision: String; let deleted: Bool; let payload: SharedSchedule? }
struct SharedOperation: Codable, Identifiable {
 var operationId = UUID().uuidString.lowercased(); var entityType = "SCHEDULE"; var entityId: String; var action: String; var baseRevision: String?; var payload: SharedSchedule?
 var id: String { operationId }
 enum CodingKeys: String,CodingKey { case operationId,entityType,entityId,action,baseRevision,payload }
 func encode(to encoder: Encoder) throws {var c=encoder.container(keyedBy:CodingKeys.self);try c.encode(operationId,forKey:.operationId);try c.encode(entityType,forKey:.entityType);try c.encode(entityId,forKey:.entityId);try c.encode(action,forKey:.action);try c.encode(baseRevision,forKey:.baseRevision);try c.encode(payload,forKey:.payload)}
}
struct SharedPull: Decodable { let records: [SharedRow]; let cursor: String }
struct SharedAck: Decodable { let record: SharedRow }
struct SharedState: Codable { var cursor="0";var records:[String:SharedRow]=[:];var outbox:[SharedOperation]=[];var conflicts:Set<String>=[] }

@MainActor final class SharedScheduleStore: ObservableObject {
 @Published private(set) var state=SharedState()
 @Published private(set) var busy=false
 @Published var message:String?
 private let network=NWPathMonitor()
 private let repository:AccountRepository;private let account:UUID;private let file:URL
 init(repository:AccountRepository,account:UUID,namespace:String)throws {
  self.repository=repository;self.account=account
  let directory=try FileManager.default.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true).appendingPathComponent("ScheduleSync",isDirectory:true)
  try FileManager.default.createDirectory(at:directory,withIntermediateDirectories:true)
  let name=SHA256.hash(data:Data(namespace.utf8)).map{String(format:"%02x",$0)}.joined()
  file=directory.appendingPathComponent(name+".json")
  if FileManager.default.fileExists(atPath:file.path){state=try JSONDecoder().decode(SharedState.self,from:Data(contentsOf:file))}
  network.pathUpdateHandler = { [weak self] path in if path.status == .satisfied { Task { @MainActor [weak self] in await self?.sync() } } };network.start(queue:DispatchQueue(label:"LifeDiary.schedule-network"))
 }
 deinit { network.cancel() }
 private func commit(_ next:SharedState)throws {try JSONEncoder().encode(next).write(to:file,options:[.atomic,.completeFileProtectionUntilFirstUserAuthentication]);state=next}
 func enqueue(_ op:SharedOperation)throws {guard !state.outbox.contains(where:{$0.entityId==op.entityId}) else {throw AppError("먼저 이 일정의 미전송 변경 또는 충돌을 해결하세요.")};var next=state;next.outbox.append(op);try commit(next)}
 func resolve(_ op:SharedOperation,useLocal:Bool)throws {
  var next=state;next.outbox.removeAll{$0.operationId==op.operationId};next.conflicts.remove(op.operationId)
  if useLocal {guard op.action != "CREATE",let current=state.records[op.entityId],!current.deleted else {throw AppError("삭제된 일정은 자동 복원하지 않습니다.")};var retry=op;retry.operationId=UUID().uuidString.lowercased();retry.baseRevision=current.revision;next.outbox.append(retry)}
  try commit(next)
 }
 func sync()async {
  guard !busy else{return};busy=true;defer{busy=false}
  do {
   guard try await repository.profile().id==account else{throw ExpiredSession()}
   for op in state.outbox where !state.conflicts.contains(op.operationId){
    do {let ack=try await repository.pushSchedule(op);var next=state;if (Int64(next.records[ack.record.id]?.revision ?? "0") ?? 0) <= (Int64(ack.record.revision) ?? 0) {next.records[ack.record.id]=ack.record};next.outbox.removeAll{$0.operationId==op.operationId};try commit(next)}
    catch let e as APIError where [400,404,409,410].contains(e.status){var next=state;next.conflicts.insert(op.operationId);next.cursor="0";try commit(next)}
   }
   let pull:SharedPull
   do {pull=try await repository.pullSchedules(state.cursor)}catch let e as APIError where e.status==409 {var next=state;next.cursor="0";try commit(next);pull=try await repository.pullSchedules("0")}
   var next=state;if next.cursor=="0"{next.records=[:]};for row in pull.records{next.records[row.id]=row};next.cursor=pull.cursor;try commit(next);message=nil
  }catch{message="동기화 실패: 미전송 내용은 계정별로 보존됩니다. \(error.localizedDescription)"}
 }
}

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


