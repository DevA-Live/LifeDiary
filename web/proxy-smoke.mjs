// Synthetic QA only. Runs the actual ApiClient through Vite and verified HTTPS.
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {request} from 'node:https';
import {X509Certificate,randomUUID} from 'node:crypto';
import assert from 'node:assert/strict';
import ts from 'typescript';
import {createServer} from 'vite';
const run=process.env.LD_QA_RUN_DIRECTORY;
if(!run) throw new Error('Set LD_QA_RUN_DIRECTORY to the isolated P2 run directory');
const settings=Object.fromEntries(readFileSync(resolve(run,'control.properties'),'utf8').split(/\r?\n/).filter(x=>x.includes('=')).map(x=>{const i=x.indexOf('=');return [x.slice(0,i),x.slice(i+1)];}));
const runtime=JSON.parse(readFileSync(resolve(run,'runtime.json'),'utf8'));
const origin='https://localhost:5173',backend='https://localhost:'+runtime.port;
assert.equal(settings.webOrigin,origin,'QA WebOrigin must match Vite');
const ca=new X509Certificate(readFileSync(resolve(run,'tls.cer'))).toString();
function http(url,init={},jar=new Map(),trust=true){
 return new Promise((done,fail)=>{
  const headers={...(init.headers||{})};
  if(jar.size)headers.Cookie=[...jar].map(([k,v])=>k+'='+v).join('; ');
  if(init.method && init.method!=='GET' && !init.mobile)headers.Origin=origin;
  const req=request(url,{method:init.method||'GET',headers,ca:trust?ca:undefined,rejectUnauthorized:true},res=>{
   for(const cookie of res.headers['set-cookie']||[]){const [pair]=cookie.split(';');const i=pair.indexOf('=');jar.set(pair.slice(0,i),pair.slice(i+1));if(pair.startsWith('__Host-ld_access=')||pair.startsWith('__Host-ld_refresh=')){assert.match(cookie,/Secure/);assert.match(cookie,/HttpOnly/);assert.match(cookie,/SameSite=Lax/);}}
   let data='';res.on('data',chunk=>data+=chunk);res.on('end',()=>done(new Response([204,205,304].includes(res.statusCode)?null:data,{status:res.statusCode,headers:Object.fromEntries(Object.entries(res.headers).filter(([k,v])=>k!=='set-cookie'&&typeof v==='string'))})));
  });req.on('error',fail);req.setTimeout(10000,()=>req.destroy(new Error('QA timeout')));if(init.body)req.write(init.body);req.end();
 });
}
const source=readFileSync(resolve('src/api.ts'),'utf8');
const compiled=ts.transpileModule(source,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ES2022}}).outputText;
const {ApiClient}=await import('data:text/javascript;base64,'+Buffer.from(compiled).toString('base64'));
const server=await createServer();
try{
 await server.listen();
 await assert.rejects(()=>http(origin,{},new Map(),false));
 for(const path of ['/','/login','/calendar','/timetable','/diary','/ai','/routines','/register','/verify','/verify-resend','/verify-recovery','/reset-request','/reset','/account/password','/account/sessions']){const r=await http(origin+path);assert.equal(r.status,200);assert.match(await r.text(),/id="root"/);}
 async function session(){
  const jar=new Map();const fetcher=(path,init)=>http(origin+path,init,jar);
  async function post(path,body){const c=await (await fetcher('/api/v2/auth/web/csrf')).json();return fetcher(path,{method:'POST',headers:{'Content-Type':'application/json',[c.headerName]:c.token},body:JSON.stringify(body)});}
  const email=randomUUID()+'@example.test',password='Synthetic-only-'+randomUUID();
  const api=new ApiClient(fetcher);await api.authAction('register',{email,password});
  const mail=await http(backend+'/__qa/mail?email='+encodeURIComponent(email)+'&purpose=VERIFY',{headers:{'X-QA-Control':settings.controlKey}});
  assert.equal(mail.status,200);const {token}=await mail.json();
  await api.authAction('verify',{token});
  const account=await api.login(email,password);assert.equal(account.email,email);assert.equal((await api.me()).id,account.id);
  assert.equal((await new ApiClient(fetcher).me()).id,account.id,'new client restores same cookie session');
  return {api,post,fetcher,email,password};
 }
 const a=await session(),b=await session();
 // Real mobile-bearer and Web-cookie clients exercise the same UUID store over verified TLS.
 const profile=await a.api.me();
 const mobileLogin=await http(backend+'/api/v2/auth/mobile/login',{mobile:true,method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({email:a.email,password:a.password})});assert.equal(mobileLogin.status,200);const mobileTokens=await mobileLogin.json();
 async function mobile(path,body){return http(backend+'/api/v2/sync/'+path,{mobile:true,method:body?'POST':'GET',headers:{Authorization:'Bearer '+mobileTokens.accessToken,...(body?{'Content-Type':'application/json'}:{})},...(body?{body:JSON.stringify(body)}:{})});}
 const payload={title:'Mobile created',timeType:'DATE_ONLY',date:'2099-12-01',endDateExclusive:null,startAt:null,endAt:null,zoneId:null,category:'OTHER',status:'UPCOMING',memo:'Synthetic',location:'',notificationEnabled:false};
 const create={operationId:randomUUID(),entityType:'SCHEDULE',entityId:randomUUID(),action:'CREATE',baseRevision:null,payload};
 const created=await mobile('push',create);assert.equal(created.status,200);const ack=await created.json();
 assert.equal((await a.api.syncPull(profile.id,'0')).records[0].payload.title,'Mobile created');
 await a.api.syncPush(profile.id,{...create,operationId:randomUUID(),action:'UPDATE',baseRevision:ack.record.revision,payload:{...payload,title:'Web edited'}});
 const refreshed=await (await mobile('pull?cursor=0')).json();assert.equal(refreshed.records[0].payload.title,'Web edited');
 const stale=await mobile('push',{...create,operationId:randomUUID(),action:'UPDATE',baseRevision:ack.record.revision});assert.equal(stale.status,409);
 const bProfile=await b.api.me();await assert.rejects(()=>b.api.syncPush(bProfile.id,{...create,operationId:randomUUID(),action:'DELETE',baseRevision:refreshed.records[0].revision,payload:null}),e=>e.status===404);
 await a.api.syncPush(profile.id,{...create,operationId:randomUUID(),action:'DELETE',baseRevision:refreshed.records[0].revision,payload:null});
 assert.equal((await (await mobile('pull?cursor=0')).json()).records[0].deleted,true);
 assert.equal((await mobile('push',{...create,operationId:randomUUID()})).status,410);
 assert.deepEqual(await (await mobile('push',create)).json(),ack);
 console.log('SCHEDULE_SYNC_HTTPS_PASS: mobile bearer -> Web edit -> mobile pull, conflict, IDOR, tombstone and exact replay. Native app execution not asserted.');
 const saved=await a.post('/api/v2/schedules',{title:'Synthetic Web proxy record',date:'2099-12-03'});assert.equal(saved.status,201);const record=await saved.json();
 assert.equal((await a.api.get('/schedules/'+record.id)).title,'Synthetic Web proxy record');
 await assert.rejects(()=>b.api.get('/schedules/'+record.id),e=>e.status===404);
 assert.equal((await a.post('/api/v2/auth/web/refresh')).status,204);await a.api.me();
 assert.equal((await a.fetcher('/api/v2/auth/logout',{method:'POST'})).status,403,'CSRF is enforced through proxy');
 const hidden=await http(origin+'/__qa/status',{headers:{'X-QA-Control':settings.controlKey}});assert.notEqual(hidden.headers.get('content-type'),'application/json','QA control is not proxied');
 // Auth-only additions use the same real Web client and synthetic mailbox.
 async function tokenFor(email,purpose){const r=await http(backend+'/__qa/mail?email='+encodeURIComponent(email)+'&purpose='+purpose,{headers:{'X-QA-Control':settings.controlKey}});assert.equal(r.status,200);return (await r.json()).token;}
 const bs=await b.api.sessions();await assert.rejects(()=>a.api.endSession(bs[0].id),e=>e.status===404);
 const aSessions=await a.api.sessions();assert.ok(aSessions.length>0);
 await assert.rejects(()=>a.api.authAction('password',{currentPassword:'wrong-password',newPassword:'New-synthetic-only-password'},true),e=>e.status===401);
 const next='Changed-synthetic-'+randomUUID();await a.api.authAction('password',{currentPassword:a.password,newPassword:next},true);
 await assert.rejects(()=>a.api.me(),e=>e.status===401);await assert.rejects(()=>a.api.login(a.email,a.password),e=>e.status===401);await a.api.login(a.email,next);
 await a.api.authAction('reset-request',{email:a.email});const resetToken=await tokenFor(a.email,'RESET');const resetPassword='Reset-synthetic-'+randomUUID();
 await a.api.authAction('reset',{token:resetToken,password:resetPassword});await assert.rejects(()=>a.api.me(),e=>e.status===401);
 await assert.rejects(()=>a.api.authAction('reset',{token:resetToken,password:resetPassword}),e=>e.status===401);await a.api.login(a.email,resetPassword);
 const pendingEmail=randomUUID()+'@example.test',pendingPassword='Pending-synthetic-'+randomUUID();await b.api.authAction('register',{email:pendingEmail,password:pendingPassword});
 const firstToken=await tokenFor(pendingEmail,'VERIFY');await b.api.authAction('verify-resend',{email:pendingEmail});const recovery=await tokenFor(pendingEmail,'VERIFY_RECOVERY');
 await assert.rejects(()=>b.api.authAction('verify',{token:firstToken}),e=>e.status===401);await assert.rejects(()=>b.api.authAction('verify',{token:recovery}),e=>e.status===401);
 await assert.rejects(()=>b.api.authAction('verify-resend',{email:pendingEmail}),e=>e.status===429);
 const recoveredPassword='Recovered-synthetic-'+randomUUID();await b.api.authAction('verify-recovery',{token:recovery,password:recoveredPassword});
 await assert.rejects(()=>b.api.authAction('verify-recovery',{token:recovery,password:recoveredPassword}),e=>e.status===401);
 await a.api.endSession((await a.api.sessions()).find(x=>!x.revoked).id);await assert.rejects(()=>a.api.me(),e=>e.status===401);await a.api.login(a.email,resetPassword);
 await a.api.endSession();await assert.rejects(()=>a.api.me(),e=>e.status===401);await a.api.login(a.email,resetPassword);
 await b.api.logout();await assert.rejects(()=>b.api.login(pendingEmail,pendingPassword),e=>e.status===401);await b.api.login(pendingEmail,recoveredPassword);
 console.log('WEB_AUTH_SMOKE_PASS: register, verify, resend/recovery, password change/reset, token reuse rejection, 429, session revoke/logout-all and foreign-session IDOR.');
 await a.api.logout();await assert.rejects(()=>a.api.me(),e=>e.status===401);await b.api.logout();
 console.log('WEB_PROXY_SMOKE_PASS: verified TLS, 15 route shells, real ApiClient login/restore/refresh/logout, CSRF and account IDOR. No browser rendering or real AI asserted.');
}catch(error){console.error('WEB_SMOKE_FAILED',error.name,error.status??'',error.code??'');process.exitCode=1;}finally{await server.close();}




