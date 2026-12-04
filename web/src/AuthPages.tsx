import {useEffect,useRef,useState,type FormEvent} from 'react';
import {Link,useLocation} from 'react-router-dom';
import {api,ApiError,explain,type Session} from './api';
import {useAuth} from './auth';
import './auth-pages.css';
export const authForms={
 '/register':{title:'회원가입',action:'register',email:true,password:true,token:false,current:false,signed:false,success:'요청을 접수했습니다. 해당 주소로 받은 최초 인증 토큰을 이메일 인증 화면에 입력하세요. 이미 가입했다면 인증 재발송을 이용하세요.'},
 '/verify':{title:'이메일 인증',action:'verify',email:false,password:false,token:true,current:false,signed:false,success:'이메일 인증이 완료됐습니다. 로그인해 주세요.'},
 '/verify-resend':{title:'인증 메일 재발송',action:'verify-resend',email:true,password:false,token:false,current:false,signed:false,success:'요청을 접수했습니다. 발송 대상이면 새 인증 복구 토큰이 전달됩니다. 인증 복구 화면에서 새 비밀번호와 함께 사용하세요.'},
 '/verify-recovery':{title:'재발송 인증 복구',action:'verify-recovery',email:false,password:true,token:true,current:false,signed:false,success:'새 비밀번호로 이메일 인증을 완료했습니다. 다시 로그인해 주세요.'},
 '/reset-request':{title:'비밀번호 재설정 요청',action:'reset-request',email:true,password:false,token:false,current:false,signed:false,success:'요청을 접수했습니다. 발송 대상이면 비밀번호 재설정 토큰이 전달됩니다.'},
 '/reset':{title:'비밀번호 재설정',action:'reset',email:false,password:true,token:true,current:false,signed:false,success:'비밀번호를 재설정했습니다. 기존 세션이 종료됐으므로 다시 로그인해 주세요.'},
 '/account/password':{title:'비밀번호 변경',action:'password',email:false,password:true,token:false,current:true,signed:true,success:'비밀번호를 변경하고 모든 세션을 종료했습니다. 다시 로그인해 주세요.'}
} as const;
export function AuthLinks(){return <nav className="auth-links" aria-label="계정 도움말"><Link to="/register">회원가입</Link><Link to="/verify">이메일 인증</Link><Link to="/verify-resend">인증 재발송</Link><Link to="/verify-recovery">인증 복구</Link><Link to="/reset-request">비밀번호 찾기</Link><Link to="/reset">재설정 완료하기</Link><Link to="/login">로그인</Link></nav>;}
export function AuthForm(){
 const {pathname}=useLocation(),config=authForms[pathname as keyof typeof authForms];
 const {account,loading,sessionChanged}=useAuth();
 const [email,setEmail]=useState(''),[token,setToken]=useState(''),[password,setPassword]=useState(''),[confirm,setConfirm]=useState(''),[current,setCurrent]=useState('');
 const [busy,setBusy]=useState(false),[error,setError]=useState(''),[success,setSuccess]=useState('');const pending=useRef(false),alive=useRef(true);
 useEffect(()=>{alive.current=true;return()=>{alive.current=false;};},[]);
 async function submit(e:FormEvent){
  e.preventDefault();if(pending.current)return;
  if(config.password&&password!==confirm){setError('새 비밀번호가 일치하지 않습니다.');return;}
  pending.current=true;setBusy(true);setError('');setSuccess('');
  const payload:Record<string,string>={};if(config.email)payload.email=email.trim();if(config.token)payload.token=token.trim();if(config.password)payload[config.current?'newPassword':'password']=password;if(config.current)payload.currentPassword=current;
  try{await api.authAction(config.action,payload,config.signed);if(['password','reset','verify-recovery'].includes(config.action))await sessionChanged();if(alive.current){setSuccess(config.success);setToken('');}}
  catch(e){if(alive.current)setError(e instanceof ApiError&&e.status===401?(config.token?'토큰이 만료되었거나 이미 사용됐습니다. 토큰 종류를 확인하고 새로 요청하세요.':config.current?'현재 비밀번호를 확인하세요. 세션이 만료됐다면 다시 로그인하세요.':explain(e)):explain(e));}
  finally{pending.current=false;if(alive.current){setPassword('');setConfirm('');setCurrent('');setBusy(false);}}
 }
 if(!config)return null;
 if(config.signed&&!account&&!success)return <section className="card login-card"><h1>비밀번호 변경</h1><p>{loading?'로그인 상태 확인 중…':'비밀번호 변경에는 로그인이 필요합니다.'}</p><Link to="/login">로그인</Link></section>;
 return <section className="card login-card"><h1>{config.title}</h1>{config.action==='verify'&&<p>최초 가입 메일의 토큰을 입력하세요. 재발송 토큰은 인증 복구에서 사용합니다.</p>}{config.action==='verify-recovery'&&<p>재발송 메일의 토큰과 새 비밀번호를 입력하세요. 기존 인증 링크는 사용할 수 없습니다.</p>}{config.password&&<p>새 비밀번호는 15~128자입니다.</p>}{success?<p role="status">{success}</p>:<form onSubmit={submit}>
 {config.email&&<><label htmlFor="auth-email">이메일</label><input id="auth-email" type="email" autoComplete="email" required maxLength={254} value={email} onChange={e=>setEmail(e.target.value)} disabled={busy}/></>}
 {config.token&&<><label htmlFor="auth-token">메일에서 받은 토큰</label><input id="auth-token" type="password" autoComplete="off" required maxLength={128} value={token} onChange={e=>setToken(e.target.value)} disabled={busy}/></>}
 {config.current&&<><label htmlFor="auth-current">현재 비밀번호</label><input id="auth-current" type="password" autoComplete="current-password" required maxLength={128} value={current} onChange={e=>setCurrent(e.target.value)} disabled={busy}/></>}
 {config.password&&<><label htmlFor="auth-password">새 비밀번호</label><input id="auth-password" type="password" autoComplete="new-password" required minLength={15} maxLength={128} value={password} onChange={e=>setPassword(e.target.value)} disabled={busy}/><label htmlFor="auth-confirm">새 비밀번호 확인</label><input id="auth-confirm" type="password" autoComplete="new-password" required minLength={15} maxLength={128} value={confirm} onChange={e=>setConfirm(e.target.value)} disabled={busy}/></>}
 {error&&<p role="alert" className="error">{error}</p>}<button className="primary" disabled={busy}>{busy?'처리 중…':config.title}</button></form>}
 {success&&<button className="text-button" onClick={()=>setSuccess('')}>다시 입력</button>}<AuthLinks/></section>;
}
export function Sessions(){
 const {account,loading,sessionChanged}=useAuth();const [rows,setRows]=useState<Session[]>([]),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');const generation=useRef(0);
 async function load(){const g=++generation.current;setBusy(true);setError('');try{const data=await api.sessions();if(g===generation.current)setRows(data);}catch(e){if(g===generation.current)setError(explain(e));}finally{if(g===generation.current)setBusy(false);}}
 useEffect(()=>{setRows([]);if(account)void load();return()=>{generation.current++;};},[account?.id]);
 async function revoke(id?:string){if(busy)return;setBusy(true);setError('');setNotice('');try{await api.endSession(id);setRows([]);await sessionChanged();setNotice('선택한 세션을 종료했습니다. 현재 세션을 종료했다면 다시 로그인해 주세요.');}catch(e){setError(explain(e));}finally{setBusy(false);}}
 if(!account)return <section className="card"><h1>세션 관리</h1><p>{loading?'로그인 확인 중…':'세션 관리에는 로그인이 필요합니다.'}</p><Link to="/login">로그인</Link></section>;
 return <section className="card"><h1>계정 및 세션</h1><p>{account.email}</p><Link to="/account/password">비밀번호 변경</Link><p>현재 API는 이 브라우저의 세션 ID를 제공하지 않습니다. 채널·시각·ID로 확인하세요.</p><button className="secondary" disabled={busy} onClick={()=>void load()}>목록 새로고침</button> <button className="secondary" disabled={busy} onClick={()=>{if(window.confirm('모든 기기의 세션을 종료할까요?'))void revoke();}}>모든 세션 종료</button>{notice&&<p role="status">{notice}</p>}{error&&<p role="alert" className="error">{error}</p>}<ul className="session-list">{rows.map(row=><li key={row.id}><strong>{row.channel}</strong><span>{row.id}</span><span>생성: {row.createdAt} · 최근 사용: {row.lastUsedAt}</span><span>만료: {row.expiresAt} · {row.revoked?'종료됨':'종료 기록 없음'}</span><button className="secondary" disabled={busy||row.revoked} onClick={()=>{if(window.confirm('이 세션을 종료할까요?'))void revoke(row.id);}}>세션 종료</button></li>)}</ul>{busy&&<p role="status">처리 중…</p>}</section>;
}

