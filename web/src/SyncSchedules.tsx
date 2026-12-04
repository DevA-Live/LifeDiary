import {useEffect,useRef,useState} from 'react';
import {useAuth} from './auth';
import {accountEngine,type ScheduleEngine,type SyncState,type SyncPayload,emptySync} from './scheduleSync';
import {Link} from 'react-router-dom';
import {CalendarPanel} from './CalendarPanel';
import {useResource,legacyItems,type LegacySchedule} from './domains';
import {calendarItems,fallsOn,localDay,timeLabel} from './calendarModel';
export function SyncSchedules(){const {account}=useAuth();return account?<ScheduleWorkspace key={account.id} account={account.id}/>:<section className="card"><h1>계정 일정 동기화</h1><Link to="/login">로그인</Link><p>기존 기기 기록은 자동 이전하지 않습니다.</p></section>;}
function ScheduleWorkspace({account}:{account:string}){
 const legacy=useResource<LegacySchedule[]>(account,'/schedules');
 const [state,setState]=useState<SyncState>(emptySync),[error,setError]=useState(''),[busy,setBusy]=useState(false);const engine=useRef<ScheduleEngine|null>(null);
 const [selected,setSelected]=useState(localDay);
 const [id,setId]=useState<string|null>(null),[title,setTitle]=useState(''),[date,setDate]=useState(localDay),[memo,setMemo]=useState('');
 const [base,setBase]=useState<string|null>(null),[original,setOriginal]=useState<SyncPayload|null>(null);
 async function sync(){void legacy.reload();if(!engine.current)return;setBusy(true);setError('');try{await engine.current.sync();}catch{setError('동기화되지 않았습니다. 미전송 내용은 이 계정의 브라우저 저장소에 보존됩니다. 연결·로그인을 확인하고 다시 동기화하세요.');}finally{setBusy(false);}}
 useEffect(()=>{let cancelled=false;void accountEngine(account,setState).then(value=>{if(cancelled){value.dispose();return;}engine.current=value;setState(value.state);void sync();}).catch(e=>{if(!cancelled)setError(e instanceof Error?e.message:'저장소를 읽을 수 없습니다.');});const resume=()=>void sync();window.addEventListener('online',resume);const visible=()=>{if(document.visibilityState==='visible')resume();};document.addEventListener('visibilitychange',visible);return()=>{cancelled=true;engine.current?.dispose();engine.current=null;window.removeEventListener('online',resume);document.removeEventListener('visibilitychange',visible);};},[account]);
 function edit(row:typeof state.records[string]){setId(row.id);setBase(row.revision);setOriginal(row.payload);setTitle(row.payload!.title);setDate(row.payload!.date??'');setMemo(row.payload!.memo);}
 function reset(){setId(null);setBase(null);setOriginal(null);setTitle('');setDate(selected);setMemo('');}
 function enqueue(action:'CREATE'|'UPDATE'|'DELETE',entityId:string,payload:SyncPayload|null,revision:string|null){try{if(!engine.current)throw new Error('저장소가 준비되지 않았습니다.');engine.current.enqueue({operationId:crypto.randomUUID(),entityType:'SCHEDULE',entityId,action,baseRevision:revision,payload});if(action!=='DELETE')reset();void sync();}catch(e){setError(e instanceof Error?e.message:'저장하지 못했습니다.');}}
 const items=[...calendarItems(state),...legacyItems(legacy.data??[])],daily=items.filter(item=>fallsOn(item.payload,selected));
 const selectedLabel=new Intl.DateTimeFormat('ko-KR',{dateStyle:'full',timeZone:'UTC'}).format(new Date(selected+'T12:00:00Z'));
 function select(day:string){setSelected(day);if(!id)setDate(day);}
 return <section className="card calendar-page">
  <header className="calendar-heading"><div><h1>캘린더</h1><p>날짜를 선택해 일정을 확인하고 기록하세요.</p></div><button className="secondary" disabled={busy} onClick={()=>void sync()}>{busy?'동기화 중…':'동기화 / 새로고침'}</button></header>
  <p role="status" className="calendar-note">{busy?'변경사항을 동기화하고 있습니다.':`미전송 ${state.outbox.length}개`} · 시간은 이 기기의 시간대로 표시됩니다.</p>
  {error&&<p role="alert" className="error">{error}</p>}
  {legacy.loading&&<p role="status">기존 API 일정 조회 중…</p>}{legacy.error&&<p role="alert" className="error">기존 일정 조회 실패: {legacy.error}</p>}
  <CalendarPanel selected={selected} onSelect={select} items={items}/>
  <div className="calendar-details"><section aria-label="선택한 날짜의 일정"><h2>{selectedLabel}</h2><p className="calendar-note">일정 {daily.length}개</p>
   {daily.length===0?<p className="calendar-empty">이 날짜에는 일정이 없습니다. 새 일정을 추가해 보세요.</p>:<ul className="calendar-agenda">{daily.map(item=>{const row=state.records[item.id];return <li key={item.id}><strong>{item.payload.title}</strong><div className="calendar-event-meta">{timeLabel(item.payload)}{item.source==='legacy'?' · 기존 API 일정 (조회 전용)':''}{item.payload.status==='COMPLETED'?' · 완료':item.payload.status==='CANCELED'?' · 취소':''}{item.pending&&` · ${item.pending}`}</div>{item.payload.memo&&<p>{item.payload.memo}</p>}{item.payload.location&&<p>장소 · {item.payload.location}</p>}<div className="calendar-row-actions"><button className="secondary" disabled={!!item.pending||!row} onClick={()=>edit(row)}>수정</button><button className="secondary" disabled={!!item.pending||!row} onClick={()=>{if(confirm('계정 일정을 삭제할까요?'))enqueue('DELETE',item.id,null,row.revision);}}>삭제</button></div></li>;})}</ul>}
  </section>
  <form className="calendar-editor" onSubmit={e=>{e.preventDefault();if(!title.trim()){setError('일정 이름을 입력하세요.');return;}const payload=original?{...original,title,memo,...(original.timeType==='DATE_ONLY'?{date}: {})}:{title,memo,date,timeType:'DATE_ONLY' as const,endDateExclusive:null,startAt:null,endAt:null,zoneId:null,category:'OTHER',status:'UPCOMING',location:'',notificationEnabled:false};enqueue(id?'UPDATE':'CREATE',id??crypto.randomUUID(),payload,base);}}>
   <h2>{id?'일정 수정':'새 일정'}</h2><p className="calendar-note">{original&&original.timeType!=='DATE_ONLY'?'시간 일정의 제목과 메모를 수정합니다. 기존 시간은 유지됩니다.':'날짜를 선택하면 새 일정의 날짜에 반영됩니다. 현재 새 일정은 시간 미정으로 등록됩니다.'}</p>
   <label>일정 이름<input required maxLength={200} value={title} onChange={e=>setTitle(e.target.value)}/></label>
   <label>날짜<input type="date" required={!original||original.timeType==='DATE_ONLY'} disabled={!!original&&original.timeType!=='DATE_ONLY'} value={date} onChange={e=>{setDate(e.target.value);if(e.target.value)setSelected(e.target.value);}}/></label>
   <label>메모<textarea maxLength={4000} value={memo} onChange={e=>setMemo(e.target.value)}/></label>
   <button className="primary" disabled={!engine.current}>{id?'수정 저장':'새 일정 저장'}</button>{id&&<button type="button" className="secondary" onClick={reset}>편집 취소</button>}
  </form></div>
  <details className="calendar-outbox" open={state.outbox.some(op=>op.conflict)}><summary>미전송 / 충돌 보관함 · {state.outbox.length}개</summary>
   {!state.outbox.length&&<p className="calendar-note">대기 중인 변경사항이 없습니다.</p>}
   {state.outbox.map(op=><article key={op.operationId}><strong>{op.conflict?'확인이 필요한 변경':'전송 대기'} · {op.payload?.title??state.records[op.entityId]?.payload?.title??'일정 삭제'}</strong><p>{op.payload?.memo}</p>{op.conflict&&<div className="calendar-row-actions"><button className="secondary" onClick={()=>{if(confirm('보관된 내 변경을 버리고 서버 버전을 사용할까요?')){try{engine.current?.discard(op.operationId);}catch(e){setError(String(e));}}}}>서버 버전 사용</button><button className="secondary" onClick={()=>{if(confirm('최신 서버 버전을 내 보관 내용으로 변경할까요?')){try{engine.current?.rebase(op.operationId);void sync();}catch(e){setError(String(e));}}}}>내 변경 다시 적용</button></div>}</article>)}
  </details><p className="calendar-note">계정에 저장한 일정이 표시됩니다. 기존 기기 일정은 자동으로 가져오지 않습니다.</p>
 </section>;
}

