import type {SyncPayload,SyncState} from './scheduleSync';
export type CalendarItem={id:string;payload:SyncPayload;pending?:string;source?:'legacy'};
export function localDay(value:Date=new Date()):string{return new Intl.DateTimeFormat('en-CA',{year:'numeric',month:'2-digit',day:'2-digit'}).format(value);}
export function addDays(day:string,amount:number):string{const date=new Date(day+'T12:00:00Z');date.setUTCDate(date.getUTCDate()+amount);return date.toISOString().slice(0,10);}
export function moveMonth(day:string,amount:number):string{const date=new Date(day+'T12:00:00Z');const wanted=date.getUTCDate();date.setUTCDate(1);date.setUTCMonth(date.getUTCMonth()+amount);const last=new Date(Date.UTC(date.getUTCFullYear(),date.getUTCMonth()+1,0)).getUTCDate();date.setUTCDate(Math.min(wanted,last));return date.toISOString().slice(0,10);}
export function visibleDays(selected:string,mode:'month'|'week'):string[]{const first=mode==='month'?selected.slice(0,7)+'-01':selected;const weekday=new Date(first+'T12:00:00Z').getUTCDay();const start=addDays(first,-weekday);return Array.from({length:mode==='month'?42:7},(_,i)=>addDays(start,i));}
export function fallsOn(p:SyncPayload,day:string):boolean{
 if(p.timeType==='DATE_ONLY')return p.date===day;
 if(p.timeType==='ALL_DAY')return !!p.date&&!!p.endDateExclusive&&p.date<=day&&day<p.endDateExclusive;
 if(!p.startAt)return false;const start=new Date(p.startAt),end=p.endAt?new Date(p.endAt):start;
 if(!Number.isFinite(start.getTime())||!Number.isFinite(end.getTime()))return false;
 // Instants display in the browser timezone. An exclusive midnight end belongs to the preceding day.
 return localDay(start)<=day&&day<=localDay(new Date(Math.max(start.getTime(),end.getTime()-(p.endAt?1:0))));
}
export function timeLabel(p:SyncPayload):string{if(p.timeType==='DATE_ONLY')return '시간 미정';if(p.timeType==='ALL_DAY')return '종일';const format=(s:string)=>new Intl.DateTimeFormat('ko-KR',{hour:'2-digit',minute:'2-digit',hour12:false}).format(new Date(s));return p.startAt?format(p.startAt)+(p.endAt?' – '+format(p.endAt):''):'';}
export function calendarItems(state:SyncState):CalendarItem[]{
 const items=new Map<string,CalendarItem>();for(const row of Object.values(state.records)){if(!row.deleted&&row.payload)items.set(row.id,{id:row.id,payload:row.payload});}
 for(const op of state.outbox){const current=items.get(op.entityId);if(op.conflict){if(current)current.pending='충돌 확인';continue;}if(op.action==='DELETE'){if(current)current.pending='삭제 대기';}else if(op.payload&&!state.records[op.entityId]?.deleted){items.set(op.entityId,{id:op.entityId,payload:op.payload,pending:op.action==='CREATE'?'등록 대기':'수정 대기'});}}
 return [...items.values()].sort((a,b)=>(a.payload.startAt??'').localeCompare(b.payload.startAt??'')||a.payload.title.localeCompare(b.payload.title,'ko'));
}

