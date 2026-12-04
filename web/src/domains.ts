import {useCallback,useEffect,useRef,useState} from 'react';
import {api,ApiError,explain} from './api';
import type {CalendarItem} from './calendarModel';
export type Mood='POSITIVE'|'NEUTRAL'|'NEGATIVE'|null;
export interface Diary {id?:number;date:string;title:string;content:string;mood:Mood;generatedByAi:boolean;updatedAt?:string}
export interface Routine {id?:number;title:string;daysMask:number;startMinute:number;endMinute:number;startsOn:string;endsOn:string;zoneId:string;location:string;memo:string;category:string;notificationEnabled:boolean}
export interface LegacySchedule {id:number;title:string;date:string|null;startAt:string|null;endAt:string|null;routineId:number|null;status:string;category:string;memo:string|null;location:string|null;notificationEnabled:boolean;updatedAt:string}
export interface Conversation{id:number;date:string;contextType:string;zoneId:string;eventId:number|null}
export interface Proposal{id:number;action:string;state:string;inputJson:string;eventId:number|null;expiresAt:string}
export interface Chat {conversation:Conversation;messages:{id:number;role:string;content:string}[];proposals:Proposal[]}
export function domainError(e:unknown){if(e instanceof ApiError){if(e.status===400)return '입력값 또는 생성 근거가 부족합니다. 날짜·시간·내용을 확인하세요.';if(e.status===409)return '서버 내용이 변경됐거나 제안이 만료되었습니다. 다시 조회해 주세요.';if(e.status===404||e.status===503)return '요청 대상이 없거나 서버에서 이 기능을 지원하지 않습니다.';}return e instanceof Error&&!(e instanceof ApiError)&&e.name!=='TypeError'?e.message:explain(e);}
export function useResource<T>(account:string,path:string){
 const [data,setData]=useState<T|null>(null),[loading,setLoading]=useState(true),[error,setError]=useState('');const version=useRef(0);
 const reload=useCallback(async()=>{const current=++version.current;setLoading(true);setError('');try{const next=await api.accountRequest<T>(account,path);if(current===version.current)setData(next);}catch(e){if(current===version.current){setData(null);setError(domainError(e));}}finally{if(current===version.current)setLoading(false);}},[account,path]);
 useEffect(()=>{setData(null);void reload();const refresh=()=>void reload(),visible=()=>{if(document.visibilityState==='visible')refresh();};window.addEventListener('online',refresh);document.addEventListener('visibilitychange',visible);return()=>{version.current++;window.removeEventListener('online',refresh);document.removeEventListener('visibilitychange',visible);};},[reload]);
 return {data,loading,error,reload};
}
export function useTask(){const [busy,setBusy]=useState(false),[error,setError]=useState('');const lock=useRef(false);async function run(work:()=>Promise<void>){if(lock.current)return;lock.current=true;setBusy(true);setError('');try{await work();}catch(e){setError(domainError(e)+' 요청 결과가 불확실하면 재전송 전에 목록을 새로고침해 확인하세요.');}finally{lock.current=false;setBusy(false);}}return{busy,error,run};}
export function legacyItems(rows:LegacySchedule[]):CalendarItem[]{return rows.map(row=>({id:'legacy:'+row.id,source:'legacy',payload:{title:row.title,timeType:row.startAt?'TIMED':'DATE_ONLY',date:row.date,endDateExclusive:null,startAt:row.startAt,endAt:row.endAt,zoneId:row.startAt?Intl.DateTimeFormat().resolvedOptions().timeZone:null,category:row.category,status:row.status,memo:row.memo??'',location:row.location??'',notificationEnabled:row.notificationEnabled}}));}
export const weekdays=['월','화','수','목','금','토','일'];
export const clock=(minutes:number)=>`${String(Math.floor(minutes%1440/60)).padStart(2,'0')}:${String(minutes%60).padStart(2,'0')}`;
export function routineInput(r:Routine){const {title,daysMask,startMinute,endMinute,startsOn,endsOn,zoneId,location,memo,category,notificationEnabled}=r;const input={title,daysMask,startMinute,endMinute,startsOn,endsOn,zoneId,location,memo,category,notificationEnabled};if(!r.daysMask||r.endMinute<=r.startMinute||r.endMinute-r.startMinute>1440||r.endsOn<r.startsOn||(Date.parse(r.endsOn)-Date.parse(r.startsOn))/86400000>730)throw new Error('시간·요일·기간(최대 730일)을 확인하세요.');return input;}
export function routineProgress(r:Routine,events:LegacySchedule[]){const rows=events.filter(e=>e.routineId===r.id);return {total:rows.length,completed:rows.filter(e=>e.status==='COMPLETED').length,canceled:rows.filter(e=>e.status==='CANCELED').length};}
export async function readDiary(account:string,date:string):Promise<Diary|null>{
 try{return await api.accountRequest<Diary>(account,'/diaries/'+date);}catch(e){if(e instanceof ApiError&&e.status===404)return null;throw e;}
}
export async function saveDiary(account:string,value:Diary,baseline:Diary|null){
 const current=await readDiary(account,value.date);
 if(JSON.stringify(current)!==JSON.stringify(baseline))throw new Error('같은 날짜의 서버 일기가 변경됐거나 이미 존재합니다. 작성 내용은 유지됩니다. 서버 일기를 다시 열어 비교하세요.');
 const {title,content,mood,generatedByAi}=value;return api.accountRequest<Diary>(account,'/diaries/'+value.date,'PUT',{title,content,mood,generatedByAi});
}

