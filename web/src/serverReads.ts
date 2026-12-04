import {api,type ApiClient} from './api';
export interface Schedule {id:number;title:string;date:string|null;startAt:string|null;endAt:string|null;location:string|null;memo:string|null;status:string;category:string;routineId:number|null}
export interface Review {mood?:string;quickMemo?:string}
export class ScheduleReads {
 constructor(private client:Pick<ApiClient,'get'>=api){}
 list(){return this.client.get<Schedule[]>('/schedules');}
 review(id:number){return this.client.get<{review:Review}>('/schedules/'+id+'/review');}
}
export type ReadState<T>={status:'idle'|'loading'|'ready'|'error';data?:T;error?:unknown};
// A new account or a newer refresh invalidates older responses. No offline writes or merge.
export class LatestRead<T>{
 private sequence=0;private scope='';
 constructor(private notify:(state:ReadState<T>)=>void){}
 setScope(scope:string){this.scope=scope;this.sequence++;this.notify({status:'idle'});}
 async refresh(load:()=>Promise<T>){const sequence=++this.sequence,scope=this.scope;this.notify({status:'loading'});try{const data=await load();if(scope===this.scope&&sequence===this.sequence)this.notify({status:'ready',data});}catch(error){if(scope===this.scope&&sequence===this.sequence)this.notify({status:'error',error});}}
 dispose(){this.sequence++;}
}
export const scheduleReads=new ScheduleReads();
