import {api,ApiError} from './api';
export interface SyncPayload{title:string;timeType:'DATE_ONLY'|'TIMED'|'ALL_DAY';date:string|null;endDateExclusive:string|null;startAt:string|null;endAt:string|null;zoneId:string|null;category:string;status:string;memo:string;location:string;notificationEnabled:boolean}
export interface SyncRow{id:string;revision:string;deleted:boolean;payload:SyncPayload|null}
export interface SyncOp{operationId:string;entityType:'SCHEDULE';entityId:string;action:'CREATE'|'UPDATE'|'DELETE';baseRevision:string|null;payload:SyncPayload|null;conflict?:boolean}
export interface SyncState{cursor:string;records:Record<string,SyncRow>;outbox:SyncOp[]}
export const emptySync=():SyncState=>({cursor:'0',records:{},outbox:[]});
export interface SyncTransport{push(op:Omit<SyncOp,'conflict'>):Promise<{record:SyncRow}>;pull(cursor:string):Promise<{records:SyncRow[];cursor:string}>}
export class ScheduleEngine{
 state:SyncState;private running=false;private disposed=false;
 constructor(private save:(s:SyncState)=>void,initial:SyncState,private transport:SyncTransport){this.state=initial;}
 private commit(next:SyncState){this.save(next);this.state=next;}
 enqueue(op:SyncOp){if(this.state.outbox.some(x=>x.entityId===op.entityId))throw new Error('이 일정에는 미전송 변경이 있습니다. 먼저 동기화하거나 충돌을 해결하세요.');this.commit({...this.state,outbox:[...this.state.outbox,op]});}
 discard(id:string){this.commit({...this.state,outbox:this.state.outbox.filter(o=>o.operationId!==id)});}
 rebase(id:string){const old=this.state.outbox.find(x=>x.operationId===id),current=old&&this.state.records[old.entityId];if(!old||!old.conflict||!current||current.deleted||old.action==='CREATE')throw new Error('삭제된 일정은 복원하지 않습니다. 서버 버전을 선택하세요.');this.commit({...this.state,outbox:this.state.outbox.map(o=>o===old?{...o,operationId:crypto.randomUUID(),baseRevision:current.revision,conflict:false}:o)});}
 dispose(){this.disposed=true;}
 async sync(){if(this.running||this.disposed)return;this.running=true;try{
  for(const op of [...this.state.outbox]){if(this.disposed)return;if(op.conflict)continue;const {conflict:_,...wire}=op;try{const result=await this.transport.push(wire);if(this.disposed)return;this.commit({...this.state,records:{...this.state.records,[result.record.id]:BigInt(this.state.records[result.record.id]?.revision??'0')>BigInt(result.record.revision)?this.state.records[result.record.id]:result.record},outbox:this.state.outbox.filter(x=>x.operationId!==op.operationId)});}catch(e){if(e instanceof ApiError&&[400,404,409,410].includes(e.status)){this.commit({...this.state,cursor:'0',outbox:this.state.outbox.map(x=>x.operationId===op.operationId?{...x,conflict:true}:x)});}else throw e;}}
  let result;try{result=await this.transport.pull(this.state.cursor);}catch(e){if(!(e instanceof ApiError)||e.status!==409)throw e;this.commit({...this.state,cursor:'0'});result=await this.transport.pull('0');}
  if(this.disposed)return;const records=this.state.cursor==='0'?{}:{...this.state.records};for(const row of result.records)records[row.id]=row;this.commit({...this.state,records,cursor:result.cursor});
 }finally{this.running=false;}}
}
function createAccountEngine(account:string,onSave:(s:SyncState)=>void){
 const key='lifediary.schedule-sync.v1:'+location.origin+':'+account;let saved=localStorage.getItem(key);const initial=saved?JSON.parse(saved) as SyncState:emptySync();
 return new ScheduleEngine(s=>{if(localStorage.getItem(key)!==saved)throw new Error('다른 탭에서 변경했습니다. 새로고침 후 다시 시도하세요.');const next=JSON.stringify(s);localStorage.setItem(key,next);saved=next;onSave(s);},initial,{push:op=>api.syncPush(account,op),pull:cursor=>api.syncPull(account,cursor)});
}
// One editor per account/origin prevents independent tabs from overwriting the same outbox.
export async function accountEngine(account:string,onSave:(s:SyncState)=>void):Promise<ScheduleEngine>{
 if(!navigator.locks)throw new Error('안전한 계정 저장소 잠금을 지원하는 HTTPS 브라우저가 필요합니다.');
 return new Promise((resolve,reject)=>{
  navigator.locks.request('lifediary-schedule:'+account,{ifAvailable:true},async lock=>{
   if(!lock){reject(new Error('다른 탭에서 계정 일정을 편집 중입니다. 해당 탭을 닫고 다시 여세요.'));return;}
   try{const engine=createAccountEngine(account,onSave);let release!:()=>void;const held=new Promise<void>(r=>{release=r});const dispose=engine.dispose.bind(engine);engine.dispose=()=>{dispose();release()};resolve(engine);await held;}catch(e){reject(e);}
  }).catch(reject);
 });
}

