// Manager-only readiness probe; no login or user-data access.
import {request as http} from 'node:http';
import {request as https} from 'node:https';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {X509Certificate} from 'node:crypto';
const [address,qaDirectory]=process.argv.slice(2);
try {
 const url=new URL(address);
 if(!['localhost','127.0.0.1','[::1]'].includes(url.hostname)||url.username||url.password)throw Error('Only loopback Web addresses are allowed');
 const ca=qaDirectory?new X509Certificate(readFileSync(resolve(qaDirectory,'tls.cer'))).toString():undefined;
 async function get(path){return new Promise((done,fail)=>{
  const req=(url.protocol==='https:'?https:http)(new URL(path,url),{ca,rejectUnauthorized:true},res=>{
   let body='';res.on('data',chunk=>{body+=chunk;if(body.length>1048576)req.destroy(Error('Unexpected response size'));});
   res.on('end',()=>done({status:res.statusCode,body}));
  });req.on('error',fail);req.setTimeout(2000,()=>req.destroy(Error('Connection timeout')));req.end();
 });}
 const page=await get('/');if(page.status!==200||!page.body.includes('id="root"'))throw Error('Web document is not ready');
 if(qaDirectory){const api=await get('/api/v2/auth/web/csrf');if(api.status!==200)throw Error('Backend proxy is not ready');const data=JSON.parse(api.body);if(data.headerName!=='X-XSRF-TOKEN'||typeof data.token!=='string'||!data.token)throw Error('Unexpected proxy response');}
 console.log('WEB_READY '+url.origin);
}catch(error){console.error('WEB_NOT_READY '+(error.code||error.message));process.exitCode=1;}
