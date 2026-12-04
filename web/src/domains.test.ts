import {describe,it,expect,vi,afterEach} from 'vitest';
import {ApiClient,ApiError,api} from './api';
import {legacyItems,routineInput,routineProgress,saveDiary,type Routine,type Diary} from './domains';
const json=(data:unknown,status=200)=>new Response(status===204?null:JSON.stringify(data),{status,headers:{'Content-Type':'application/json'}});
const request=(status=200)=>vi.fn(async(path:RequestInfo|URL)=>String(path).endsWith('/auth/me')?json({id:'a'}):String(path).endsWith('/csrf')?json({token:'qa',headerName:'X-XSRF-TOKEN'}):json({},status));
afterEach(()=>vi.restoreAllMocks());
describe('account domain requests',()=>{
 it('refuses a different account before issuing a domain mutation',async()=>{const fetcher=request();await expect(new ApiClient(fetcher).accountRequest('b','/routines','POST',{})).rejects.toMatchObject({code:'SESSION_CHANGED'});expect(fetcher.mock.calls.every(c=>String(c[0]).endsWith('/auth/me'))).toBe(true);});
 for(const status of [401,409,500])it('does not replay a mutation after '+status,async()=>{const fetcher=request(status);await expect(new ApiClient(fetcher).accountRequest('a','/routines','POST',{})).rejects.toMatchObject({status});expect(fetcher.mock.calls.filter(c=>String(c[0]).endsWith('/routines'))).toHaveLength(1);});
 it('uses CSRF and exact PUT body',async()=>{const fetcher=request();await new ApiClient(fetcher).accountRequest('a','/diaries/2099-01-01','PUT',{title:'T',content:'C'});const call=(fetcher.mock.calls as unknown[][]).find(c=>c[0]==='/api/v2/diaries/2099-01-01')!;expect(call[1]).toMatchObject({method:'PUT',headers:{'X-XSRF-TOKEN':'qa'},body:'{"title":"T","content":"C"}'});});
});
const routine:Routine={title:'R',daysMask:3,startMinute:1380,endMinute:1500,startsOn:'2099-01-01',endsOn:'2099-01-31',zoneId:'Asia/Seoul',location:'',memo:'',category:'OTHER',notificationEnabled:false};
it('keeps overnight times and strips server identity fields',()=>{const input=routineInput({...routine,id:2,clientId:'not-an-owner-input'} as Routine);expect(input.endMinute).toBe(1500);expect(input).not.toHaveProperty('id');expect(input).not.toHaveProperty('clientId');});
it('rejects unsupported routine ranges',()=>{expect(()=>routineInput({...routine,daysMask:0})).toThrow();expect(()=>routineInput({...routine,endMinute:1200})).toThrow();});
it('counts only matching stored completions, not elapsed time',()=>{expect(routineProgress({...routine,id:2},[{routineId:2,status:'IN_PROGRESS'},{routineId:2,status:'COMPLETED'},{routineId:3,status:'COMPLETED'}] as never)).toEqual({total:2,completed:1,canceled:0});});
it('separates numeric schedule IDs from sync UUIDs without a write',()=>{const rows=legacyItems([{id:1,title:'Legacy',date:'2099-01-01',startAt:null,endAt:null,status:'UPCOMING',category:'OTHER'}] as never);expect(rows[0].id).toBe('legacy:1');expect(rows[0].source).toBe('legacy');});
it('preserves a draft when the same-date server diary changed',async()=>{const value:Diary={date:'2099-01-01',title:'Draft',content:'My words',mood:null,generatedByAi:true};const call=vi.spyOn(api,'accountRequest').mockResolvedValue({...value,title:'Other writer'});await expect(saveDiary('a',value,null)).rejects.toThrow('서버 일기');expect(call).toHaveBeenCalledTimes(1);expect(value.content).toBe('My words');});

it('creates a new diary only after an authenticated 404, preserving explicit mood and AI flag',async()=>{
 const value:Diary={date:'2099-01-01',title:'Reviewed',content:'Verified evidence',mood:null,generatedByAi:true};
 const call=vi.spyOn(api,'accountRequest').mockRejectedValueOnce(new ApiError(404,'NOT_FOUND')).mockResolvedValueOnce(value);
 await expect(saveDiary('a',value,null)).resolves.toEqual(value);
 expect(call).toHaveBeenLastCalledWith('a','/diaries/2099-01-01','PUT',{title:value.title,content:value.content,mood:null,generatedByAi:true});
});
it('updates the compared diary only if the server baseline still matches',async()=>{
 const original:Diary={date:'2099-01-01',title:'Original',content:'Original words',mood:null,generatedByAi:false,updatedAt:'2099-01-01T10:00:00Z'};
 const edited={...original,content:'Reviewed new words',generatedByAi:true};
 const call=vi.spyOn(api,'accountRequest').mockResolvedValueOnce(original).mockResolvedValueOnce(edited);
 await expect(saveDiary('a',edited,original)).resolves.toEqual(edited);expect(call).toHaveBeenCalledTimes(2);
});
it('does not recreate a diary deleted while it was being edited',async()=>{
 const original:Diary={date:'2099-01-01',title:'Original',content:'Words',mood:null,generatedByAi:false};
 const call=vi.spyOn(api,'accountRequest').mockRejectedValueOnce(new ApiError(404,'NOT_FOUND'));
 await expect(saveDiary('a',original,original)).rejects.toThrow();expect(call).toHaveBeenCalledTimes(1);
});
it('does not write after a failed server comparison',async()=>{
 const value:Diary={date:'2099-01-01',title:'T',content:'C',mood:null,generatedByAi:false};
 const call=vi.spyOn(api,'accountRequest').mockRejectedValueOnce(new TypeError('Network error'));
 await expect(saveDiary('a',value,null)).rejects.toThrow('Network error');expect(call).toHaveBeenCalledTimes(1);
});
