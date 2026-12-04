export interface Account { id: string; email: string; verified: boolean }
export interface Session { id:string; channel:string; createdAt:string; lastUsedAt:string; expiresAt:string; revoked:boolean }
export class ApiError extends Error {
  constructor(public status: number, public code: string) { super(code); }
}
export function explain(error: unknown): string {
  if (error instanceof ApiError) {
    if(error.code==='MAIL_NOT_CONFIGURED') return '서버의 이메일 발송이 설정되지 않았습니다. 요청이 완료되지 않았습니다.';
    if(error.code==='PASSWORD_LENGTH') return '새 비밀번호는 15~128자로 입력하세요.';
    const messages: Record<number,string> = {401:'로그인이 필요하거나 이메일·비밀번호를 확인해야 합니다.',403:'접근이 거절되었습니다. HTTPS·Origin·CSRF 설정을 확인해 주세요.',429:'요청이 많습니다. 잠시 뒤 다시 시도해 주세요.',503:'서버의 해당 기능이 준비되지 않았습니다.',404:'API를 찾을 수 없습니다. 전체 도메인 테스트 서버를 확인해 주세요.'};
    return messages[error.status] ?? '요청을 처리하지 못했습니다 ('+error.status+').';
  }
  return '서버에 연결하지 못했습니다. 연결과 HTTPS 인증서 신뢰 설정을 확인해 주세요.';
}
type Fetcher = (input: RequestInfo | URL, init?: RequestInit) => Promise<Response>;
export class ApiClient {
  private refreshing: Promise<void> | undefined;
  private generation = 0;
  private queue: Promise<unknown> = Promise.resolve();
  constructor(private fetcher: Fetcher = globalThis.fetch.bind(globalThis)) {}
  invalidate() { this.generation++; }
  private check(epoch: number) { if(epoch !== this.generation) throw new ApiError(401,'SESSION_CHANGED'); }
  private async serialized<T>(action: () => Promise<T>): Promise<T> {
    if(typeof navigator !== 'undefined' && navigator.locks) return navigator.locks.request('lifediary-auth',action);
    const task=this.queue.then(action,action); this.queue=task.catch(()=>undefined); return task;
  }
  private async raw<T>(path: string, method = 'GET', body?: unknown,expectedAccount?:string): Promise<T> {
    const headers: Record<string,string> = {Accept:'application/json'};
    if(expectedAccount)headers['X-Expected-Account']=expectedAccount;
    if (method !== 'GET') {
      const csrf = await this.raw<{token:string;headerName:string}>('/auth/web/csrf');
      if(!csrf.token || csrf.headerName !== 'X-XSRF-TOKEN') throw new ApiError(502,'INVALID_CSRF_CONTRACT');
      headers[csrf.headerName] = csrf.token;
      if (body !== undefined) headers['Content-Type']='application/json';
    }
    const response = await this.fetcher('/api/v2'+path,{method,credentials:'same-origin',cache:'no-store',headers,...(body === undefined ? {} : {body:JSON.stringify(body)})});
    if (!response.ok) {
      let code='REQUEST_FAILED';
      try { code=(await response.json()).code ?? code; } catch { /* never expose response text */ }
      throw new ApiError(response.status,code);
    }
    if (response.status === 204 || (response.status === 202 && !(await response.clone().text()).trim())) return undefined as T;
    if (!(response.headers.get('content-type') ?? '').includes('application/json')) throw new ApiError(502,'API_NOT_CONNECTED');
    return response.json() as Promise<T>;
  }
  private refresh(): Promise<void> {
    if (this.refreshing) return this.refreshing;
    const epoch=this.generation;
    this.refreshing=this.serialized(async()=>{
      this.check(epoch);
      try { await this.raw<Account>('/auth/me'); this.check(epoch); return; }
      catch(e) { if (!(e instanceof ApiError) || e.status !== 401 || e.code==='SESSION_CHANGED') throw e; }
      this.check(epoch);
      await this.raw<void>('/auth/web/refresh','POST'); this.check(epoch);
    }).finally(()=>{this.refreshing=undefined;});
    return this.refreshing;
  }
  async get<T>(path: string): Promise<T> {
    const epoch=this.generation;
    try { const result=await this.raw<T>(path); this.check(epoch); return result; }
    catch(e) {
      if (!(e instanceof ApiError) || e.status !== 401 || e.code==='SESSION_CHANGED') throw e;
      this.check(epoch); await this.refresh(); this.check(epoch);
      const result=await this.raw<T>(path); this.check(epoch); return result;
    }
  }
  async login(email:string,password:string): Promise<Account> {
    this.invalidate(); const epoch=this.generation;
    return this.serialized(async()=>{
      this.check(epoch); await this.raw<void>('/auth/web/login','POST',{email,password});
      const account=await this.raw<Account>('/auth/me'); this.check(epoch); return account;
    });
  }
  async logout(): Promise<void> {
    this.invalidate(); const epoch=this.generation;
    await this.serialized(async()=>{
      this.check(epoch);
      try { await this.raw<void>('/auth/logout','POST'); }
      catch(e) {
        if(!(e instanceof ApiError)||e.status!==401) throw e;
        // An expired access token still needs its refresh session revoked.
        try { await this.raw<void>('/auth/web/refresh','POST'); }
        catch(refreshError) { if(refreshError instanceof ApiError&&refreshError.status===401) return; throw refreshError; }
        await this.raw<void>('/auth/logout','POST');
      }
      this.check(epoch);
    });
  }
  async authAction(action: 'register'|'verify'|'verify-resend'|'verify-recovery'|'reset-request'|'reset'|'password', body: Record<string,string>, signed=false): Promise<void> {
    const epoch=this.generation;
    // Check expiry before the mutation; never replay a password/token submission on 401.
    if(signed)await this.me();
    return this.serialized(async()=>{this.check(epoch);await this.raw<void>('/auth/'+action,'POST',body);this.check(epoch);});
  }
  sessions() { return this.get<Session[]>('/auth/sessions'); }
  async endSession(id?:string): Promise<void> {
    const epoch=this.generation;await this.me();
    return this.serialized(async()=>{this.check(epoch);await this.raw<void>(id?'/auth/sessions/'+encodeURIComponent(id):'/auth/logout-all',id?'DELETE':'POST');this.check(epoch);});
  }
  async syncPush(account:string,op:unknown):Promise<{record:import('./scheduleSync').SyncRow}> {
    const epoch=this.generation;await this.me();
    return this.serialized(async()=>{this.check(epoch);if((await this.raw<Account>('/auth/me')).id!==account)throw new ApiError(401,'SESSION_CHANGED');const result=await this.raw<{record:import('./scheduleSync').SyncRow}>('/sync/push','POST',op,account);this.check(epoch);return result;});
  }
  async syncPull(account:string,cursor:string):Promise<{records:import('./scheduleSync').SyncRow[];cursor:string}> {
    const epoch=this.generation;await this.me();
    return this.serialized(async()=>{this.check(epoch);if((await this.raw<Account>('/auth/me')).id!==account)throw new ApiError(401,'SESSION_CHANGED');const result=await this.raw<{records:import('./scheduleSync').SyncRow[];cursor:string}>('/sync/pull?cursor='+encodeURIComponent(cursor),'GET',undefined,account);this.check(epoch);return result;});
  }
  async accountRequest<T>(account:string,path:string,method:'GET'|'POST'|'PUT'|'DELETE'='GET',body?:unknown):Promise<T> {
    const epoch=this.generation;await this.me();
    return this.serialized(async()=>{
      this.check(epoch);
      if((await this.raw<Account>('/auth/me')).id!==account)throw new ApiError(401,'SESSION_CHANGED');
      // No automatic mutation replay: these existing domain APIs have no operation receipts.
      const result=await this.raw<T>(path,method,body,account);this.check(epoch);return result;
    });
  }
  me() { return this.get<Account>('/auth/me'); }
}
export const api=new ApiClient();









