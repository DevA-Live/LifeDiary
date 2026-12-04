import {describe,it,expect,vi} from 'vitest';
import {ScheduleEngine,emptySync,type SyncOp,type SyncRow} from './scheduleSync';
import {ApiError} from './api';
const op=():SyncOp=>({operationId:'operation',entityType:'SCHEDULE',entityId:'row',action:'CREATE',baseRevision:null,payload:null});
const row:SyncRow={id:'row',revision:'1',deleted:false,payload:null};
describe('durable schedule outbox',()=>{
 it('keeps an ambiguous request for exact retry and acknowledges once',async()=>{let disk=emptySync();let fail=true;const push=vi.fn(async()=>{if(fail)throw Error('lost ACK');return {record:row}});const pull=vi.fn(async()=>({records:[row],cursor:'1'}));let engine=new ScheduleEngine(s=>{disk=s},disk,{push,pull});engine.enqueue(op());await expect(engine.sync()).rejects.toThrow();expect(disk.outbox).toHaveLength(1);fail=false;engine=new ScheduleEngine(s=>{disk=s},disk,{push,pull});await engine.sync();expect(push.mock.calls).toHaveLength(2);expect(disk.outbox).toHaveLength(0);expect(disk.cursor).toBe('1');});
 it('does not advance cursor on a push receipt and lose concurrent records',async()=>{const pull=vi.fn(async()=>({records:[row,{...row,id:'other',revision:'2'}],cursor:'2'}));const engine=new ScheduleEngine(()=>{},emptySync(),{push:async()=>({record:row}),pull});engine.enqueue(op());await engine.sync();expect(pull).toHaveBeenCalledWith('0');expect(Object.keys(engine.state.records)).toHaveLength(2);});
 it('keeps conflicts and prohibits resurrection',async()=>{const tombstone={...row,revision:'3',deleted:true};const engine=new ScheduleEngine(()=>{},emptySync(),{push:async()=>{throw new ApiError(410,'DELETED')},pull:async()=>({records:[tombstone],cursor:'3'})});engine.enqueue({...op(),action:'UPDATE',baseRevision:'1'});await engine.sync();expect(engine.state.outbox[0].conflict).toBe(true);expect(()=>engine.rebase('operation')).toThrow();expect(engine.state.records.row.deleted).toBe(true);});
 it('does not mutate memory if durable storage fails',()=>{const engine=new ScheduleEngine(()=>{throw Error('quota')},emptySync(),{push:vi.fn(),pull:vi.fn()});expect(()=>engine.enqueue(op())).toThrow('quota');expect(engine.state.outbox).toHaveLength(0);});
 it('preserves queued changes on cursor reset',async()=>{const pull=vi.fn().mockRejectedValueOnce(new ApiError(409,'reset')).mockResolvedValue({records:[],cursor:'0'});const initial={...emptySync(),cursor:'20',outbox:[{...op(),conflict:true}]};const engine=new ScheduleEngine(()=>{},initial,{push:vi.fn(),pull});await engine.sync();expect(engine.state.outbox).toHaveLength(1);expect(engine.state.cursor).toBe('0');});
 it('disposal prevents a late response reaching a switched account',async()=>{let complete!:(v:{records:SyncRow[];cursor:string})=>void;const save=vi.fn();const engine=new ScheduleEngine(save,emptySync(),{push:vi.fn(),pull:()=>new Promise(r=>{complete=r})});const run=engine.sync();engine.dispose();complete({records:[row],cursor:'1'});await run;expect(save).not.toHaveBeenCalled();});
 it('cannot overwrite a possibly delivered pending operation',()=>{const engine=new ScheduleEngine(()=>{},emptySync(),{push:vi.fn(),pull:vi.fn()});engine.enqueue(op());expect(()=>engine.enqueue({...op(),operationId:'second'})).toThrow();expect(engine.state.outbox[0].operationId).toBe('operation');});
});
it('never replaces a known tombstone with an older replay receipt when pull fails',async()=>{
 const initial={...emptySync(),cursor:'3',records:{row:{...row,revision:'3',deleted:true}},outbox:[op()]};
 const engine=new ScheduleEngine(()=>{},initial,{push:async()=>({record:row}),pull:async()=>{throw Error('offline')}});
 await expect(engine.sync()).rejects.toThrow('offline');expect(engine.state.records.row.deleted).toBe(true);expect(engine.state.records.row.revision).toBe('3');
});
