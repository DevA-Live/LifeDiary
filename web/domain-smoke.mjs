// Synthetic QA only. Runs the actual ApiClient through Vite and verified Backend HTTPS.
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
const origin=settings.webOrigin,backend='https://localhost:'+runtime.port;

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
const webUrl=new URL(origin);
assert.equal(webUrl.protocol,'https:');assert.ok(['localhost','127.0.0.1'].includes(webUrl.hostname));
assert.equal((await http(backend+'/__qa/status',{headers:{'X-QA-Control':settings.controlKey}})).status,200,'Only an isolated QA server is allowed');
const server=await createServer({server:{host:webUrl.hostname,port:Number(webUrl.port),strictPort:true}});
try {
 await server.listen();
 await assert.rejects(()=>http(origin,{},new Map(),false),'Untrusted TLS must fail');
 for(const path of ['/','/calendar','/timetable','/diary','/ai','/routines']){const r=await http(origin+path);assert.equal(r.status,200);assert.match(await r.text(),/id="root"/);}
 assert.equal((await http(origin+'/api/v2/diaries')).status,401);
 async function session(){
  const jar=new Map(),fetcher=(path,init)=>http(origin+path,init,jar),client=new ApiClient(fetcher);
  const email=randomUUID()+'@example.test',password='Synthetic-only-'+randomUUID();await client.authAction('register',{email,password});
  const mail=await http(backend+'/__qa/mail?email='+encodeURIComponent(email)+'&purpose=VERIFY',{headers:{'X-QA-Control':settings.controlKey}});assert.equal(mail.status,200);
  await client.authAction('verify',{token:(await mail.json()).token});const account=await client.login(email,password);
  return {client,account,call:(path,method='GET',body)=>client.accountRequest(account.id,path,method,body)};
 }
 const a=await session(),b=await session();
 const diary={title:'Synthetic diary',content:'Only synthetic evidence.',mood:null,generatedByAi:false};
 await a.call('/diaries/2099-12-01','PUT',diary);assert.equal((await a.call('/diaries?q=Synthetic')).length,1);
 await assert.rejects(()=>b.call('/diaries/2099-12-01'),e=>e.status===404);
 await a.call('/diaries/2099-12-01','PUT',{...diary,title:'Edited'});assert.equal((await a.call('/diaries/2099-12-01')).title,'Edited');
 await a.call('/diaries/2099-12-01','DELETE');assert.equal((await a.call('/diaries')).length,0);
 const routine={title:'Synthetic overnight class',daysMask:3,startMinute:1380,endMinute:1500,startsOn:'2099-12-01',endsOn:'2099-12-07',zoneId:'Asia/Seoul',location:'',memo:'',category:'SCHOOL',notificationEnabled:false};
 const r=await a.call('/routines','POST',routine);assert.equal((await a.call('/routines'))[0].endMinute,1500);assert.ok((await a.call('/schedules')).some(s=>s.routineId===r.id));
 await assert.rejects(()=>b.call('/routines/'+r.id,'PUT',routine),e=>e.status===404);await assert.rejects(()=>b.call('/routines/'+r.id,'DELETE'),e=>e.status===404);
 await a.call('/routines/'+r.id,'PUT',{...routine,title:'Edited routine'});assert.equal((await a.call('/routines'))[0].title,'Edited routine');
 await a.call('/routines/'+r.id,'DELETE');assert.equal((await a.call('/routines')).length,0);assert.equal((await a.call('/schedules')).length,0);
 const context={type:'GENERAL',date:'2099-12-01',zoneId:'Asia/Seoul'};
 const chat=await a.call('/ai/chat','POST',{context,message:'Synthetic evidence.'});const cid=chat.conversation.id;
 assert.ok((await a.call('/ai/conversations')).some(c=>c.id===cid));assert.ok((await a.call('/ai/conversations/'+cid)).messages.some(m=>m.role==='user'));
 await assert.rejects(()=>b.call('/ai/conversations/'+cid),e=>e.status===404);
 await assert.rejects(()=>b.call('/ai/diary-draft','POST',{context,conversationId:cid}),e=>e.status===404);
 const draft=await a.call('/ai/diary-draft','POST',{context,conversationId:cid});assert.ok(draft.content.trim());assert.equal((await a.call('/diaries')).length,0,'AI draft must not auto-save');
 await a.call('/diaries/'+draft.date,'PUT',{title:draft.title,content:draft.content,mood:null,generatedByAi:true});assert.equal((await a.call('/diaries/'+draft.date)).generatedByAi,true);
 const proposalChat=await a.call('/ai/chat','POST',{context,message:'2099-12-01 일정 추가해줘 시간 미정'});const proposal=proposalChat.proposals.find(p=>p.state==='PENDING');assert.ok(proposal);assert.equal((await a.call('/schedules')).length,0);
 await assert.rejects(()=>b.call('/ai/proposals/'+proposal.id+'/confirm','POST',{confirmed:true}),e=>e.status===404);
 await a.call('/ai/proposals/'+proposal.id+'/confirm','POST',{confirmed:true});assert.equal((await a.call('/schedules')).length,1);
 await a.call('/ai/proposals/'+proposal.id+'/confirm','POST',{confirmed:true});assert.equal((await a.call('/schedules')).length,1);
 const op={operationId:randomUUID(),entityType:'SCHEDULE',entityId:randomUUID(),action:'CREATE',baseRevision:null,payload:{title:'Synthetic sync calendar',timeType:'DATE_ONLY',date:'2099-12-01',endDateExclusive:null,startAt:null,endAt:null,zoneId:null,category:'OTHER',status:'UPCOMING',memo:'',location:'',notificationEnabled:false}};
 await a.client.syncPush(a.account.id,op);assert.equal((await a.client.syncPull(a.account.id,'0')).records.length,1);assert.equal((await b.client.syncPull(b.account.id,'0')).records.length,0);
 await a.client.logout();await b.client.logout();
 console.log('WEB_DOMAINS_HTTPS_PROXY_PASS: diary CRUD/search, overnight routine CRUD/occurrences, account IDOR, chat/history, draft explicit save, proposal approval/idempotency, shared calendar sync. Synthetic AI only.');
}catch(error){console.error('WEB_DOMAINS_FAILED',error.name,error.status??'',error.code??'');process.exitCode=1;}finally{await server.close();}
