import {describe,it,expect,vi} from 'vitest';
import {ApiClient,ApiError} from './api';
const account={id:'synthetic-id',email:'qa@example.test',verified:true};
const json=(value:unknown,status=200)=>new Response(JSON.stringify(value),{status,headers:{'Content-Type':'application/json'}});
const empty=()=>new Response(null,{status:204});
const csrf=()=>json({token:'synthetic-csrf',headerName:'X-XSRF-TOKEN'});
function deferred<T>(){let resolve!:(value:T)=>void;const promise=new Promise<T>(r=>{resolve=r;});return {promise,resolve};}
describe('real API contract transport',()=>{
 it('login uses cookie credentials and fresh CSRF, never bearer or local storage',async()=>{
  const request=vi.fn().mockResolvedValueOnce(csrf()).mockResolvedValueOnce(empty()).mockResolvedValueOnce(json(account));
  expect(await new ApiClient(request).login('qa@example.test','synthetic-only')).toEqual(account);
  expect(request.mock.calls[1][0]).toBe('/api/v2/auth/web/login');
  expect(request.mock.calls[1][1]).toMatchObject({credentials:'same-origin',headers:{'X-XSRF-TOKEN':'synthetic-csrf'},method:'POST'});
  expect(request.mock.calls[1][1].headers.Authorization).toBeUndefined();
 });
 it('deduplicates concurrent refresh and retries reads once',async()=>{
  let refreshed=false,refreshes=0;
  const request=vi.fn(async(path:RequestInfo|URL)=>{
   if(String(path).endsWith('/csrf')) return csrf();
   if(String(path).endsWith('/refresh')){refreshes++;refreshed=true;return empty();}
   return refreshed?json(account):json({},401);
  });
  const api=new ApiClient(request);
  expect(await Promise.all([api.me(),api.me()])).toEqual([account,account]);
  expect(refreshes).toBe(1);
 });
 it('does not refresh on forbidden or rate limited responses',async()=>{
  for(const status of [403,429]){const request=vi.fn().mockResolvedValue(json({},status));await expect(new ApiClient(request).me()).rejects.toMatchObject({status});expect(request).toHaveBeenCalledTimes(1);}
 });
 it('rejects a successful stale account response after invalidation',async()=>{
  const late=deferred<Response>(),api=new ApiClient(()=>late.promise);const pending=api.me();api.invalidate();late.resolve(json(account));
  await expect(pending).rejects.toMatchObject({code:'SESSION_CHANGED'});
 });
 it('does not replay expired refresh forever',async()=>{
  const request=vi.fn(async(path:RequestInfo|URL)=>String(path).endsWith('/csrf')?csrf():json({},401));
  await expect(new ApiClient(request).me()).rejects.toBeInstanceOf(ApiError);
  expect(request.mock.calls.filter(c=>String(c[0]).endsWith('/refresh'))).toHaveLength(1);
 });
 it('refreshes expired access before revoking its session on logout',async()=>{
  let attempts=0;
  const request=vi.fn(async(path:RequestInfo|URL)=>{if(String(path).endsWith('/csrf'))return csrf();if(String(path).endsWith('/logout'))return ++attempts===1?json({},401):empty();return empty();});
  await new ApiClient(request).logout();expect(attempts).toBe(2);
  expect(request.mock.calls.filter(c=>String(c[0]).endsWith('/refresh'))).toHaveLength(1);
 });
 it('propagates network logout failure instead of claiming revocation',async()=>{
  const request=vi.fn().mockResolvedValueOnce(csrf()).mockRejectedValueOnce(new TypeError('offline'));
  await expect(new ApiClient(request).logout()).rejects.toThrow('offline');
 });
 it('rejects SPA HTML instead of treating it as an authenticated account',async()=>{
  const request=vi.fn().mockResolvedValue(new Response('<html/>',{headers:{'Content-Type':'text/html'}}));
  await expect(new ApiClient(request).me()).rejects.toMatchObject({code:'API_NOT_CONNECTED'});
 });
});
