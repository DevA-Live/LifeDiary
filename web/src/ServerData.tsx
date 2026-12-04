import {useEffect,useMemo,useState} from 'react';
import {Link} from 'react-router-dom';
import {useAuth} from './auth';
import {explain} from './api';
import {LatestRead,scheduleReads,type ReadState,type Schedule} from './serverReads';
function useServerRead<T>(scope:string,load:()=>Promise<T>){
 const [state,setState]=useState<ReadState<T>>({status:'idle'});const reader=useMemo(()=>new LatestRead<T>(setState),[]);
 useEffect(()=>{reader.setScope(scope);void reader.refresh(load);const refresh=()=>{void reader.refresh(load);};const visible=()=>{if(document.visibilityState==='visible')refresh();};window.addEventListener('online',refresh);document.addEventListener('visibilitychange',visible);return()=>{reader.dispose();window.removeEventListener('online',refresh);document.removeEventListener('visibilitychange',visible);};},[reader,scope,load]);
 return {state,refresh:()=>void reader.refresh(load)};
}
const loadSchedules=()=>scheduleReads.list();
export function ServerSchedules(){const {account}=useAuth();return account?<ScheduleList key={account.id} scope={account.id}/>:<section className="card"><h1>계정 일정</h1><p>서버 기록을 조회하려면 로그인하세요. 기기 로컬 기록은 자동으로 가져오지 않습니다.</p><Link to="/login">로그인</Link></section>;}
function ScheduleList({scope}:{scope:string}){
 const {state,refresh}=useServerRead(scope,loadSchedules);const [selected,setSelected]=useState<number|null>(null);
 return <section className="card"><h1>계정 일정</h1><p>서버 조회 연결 · 다른 기기의 서버 변경은 새로고침, 재연결, 화면 복귀 시 다시 조회합니다.</p><p>안전한 수정·오프라인 동기화는 revision/삭제 기록 API 구현 전까지 제공하지 않습니다.</p><button className="secondary" onClick={()=>{setSelected(null);refresh();}}>최신 기록 조회</button>{state.status==='loading'&&<p role="status">서버 조회 중…</p>}{state.status==='error'&&<p role="alert">{explain(state.error)} 최신 기록을 확인하지 못했습니다.</p>}{state.status==='ready'&&<><p role="status">조회 완료 · {state.data!.length}개</p><ul className="session-list">{state.data!.map(item=><ScheduleRow key={item.id} item={item} select={()=>setSelected(item.id)}/>)}</ul></>}{selected!==null&&state.status==='ready'&&state.data!.some(s=>s.id===selected)&&<ReviewPanel key={scope+':'+selected} scope={scope} id={selected}/>}</section>;
}
function ScheduleRow({item,select}:{item:Schedule;select:()=>void}){return <li><strong>{item.title}</strong><span>{item.startAt?new Date(item.startAt).toLocaleString():item.date+' · 시간 미정'}{item.endAt?' — '+new Date(item.endAt).toLocaleString():''}</span><span>{item.location} · {item.category} · {item.status}</span><p style={{whiteSpace:'pre-wrap'}}>{item.memo}</p><button className="secondary" onClick={select}>감정·후기 조회</button></li>;}
function ReviewPanel({scope,id}:{scope:string;id:number}){const load=useMemo(()=>()=>scheduleReads.review(id),[id]);const {state}=useServerRead(scope,load);return <section aria-label="일정 후기"><h2>감정·후기</h2>{state.status==='ready'?<><p>{state.data?.review.mood??'감정 미기록'}</p><p style={{whiteSpace:'pre-wrap'}}>{state.data?.review.quickMemo||'메모 없음'}</p></>:state.status==='error'?<p role="alert">{explain(state.error)}</p>:<p>조회 중…</p>}</section>;}
