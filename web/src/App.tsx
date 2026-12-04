import {useState,type FormEvent} from 'react';
import {Link,NavLink,Navigate,Route,Routes,useNavigate} from 'react-router-dom';
import {useAuth} from './auth';
import {explain} from './api';
import {SyncSchedules} from './SyncSchedules';
import {DomainPage} from './DomainPages';
import {AuthForm,AuthLinks,Sessions,authForms} from './AuthPages';
const pages=[
 {path:'/',name:'Dashboard',icon:'◈',title:'당신의 하루를 한눈에',detail:'오늘의 일정과 기록을 한곳에서 확인하세요.',future:'오늘의 일정 · 다가오는 일정 · 최근 일기 · 루틴 현황'},
 {path:'/calendar',name:'Calendar',icon:'▦',title:'Calendar',detail:'일정에 집중할 수 있는 월간·주간 캘린더',future:'월간 / 주간 보기 · 일정 CRUD · 충돌 안내'},
 {path:'/timetable',name:'Timetable',icon:'▤',title:'Timetable',detail:'요일마다 다른 고정 일정을 한곳에',future:'공통 슬롯 계약 확정 후 시간표 조회·관리'},
 {path:'/diary',name:'Diary',icon:'▧',title:'나만의 하루, 나만의 문장',detail:'직접 쓰거나 AI와 함께 정리하는 독립적인 일기 공간',future:'직접 작성 · 대화 기반 초안 · 기록 기반 초안 · 검토 후 확정'},
 {path:'/ai',name:'AI Assistant',icon:'✧',title:'AI Assistant',detail:'기록을 바탕으로 나누는 대화',future:'대화 이력 · 출처 확인 · AI 제안 승인'},
 {path:'/routines',name:'Routine',icon:'↻',title:'Routine',detail:'반복되는 일상을 나에게 맞게',future:'루틴 관리 · 기간별 진행 상태'}
];
function ConnectionNotice(){
 const {account,loading,error,restore}=useAuth();
 return <div className="connection" role="status"><span className={account?'status-dot online':'status-dot'}/><span>{loading?'인증 상태 확인 중':account?'계정 인증 연결됨 · 공통 API 연동':'미연결 · 격리 HTTPS 서버에서 로그인할 수 있습니다'}</span>{error&&<span className="error">{error}</span>}{!loading&&<button className="text-button" onClick={()=>void restore()}>다시 확인</button>}</div>;
}
export function App(){
 const [menu,setMenu]=useState(false);const {account,logout,error}=useAuth();
 return <div className="shell"><aside className={menu?'sidebar is-open':'sidebar'}><Link className="brand" to="/" onClick={()=>setMenu(false)}><span className="brand-mark">L</span><span>Life Diary<small>하루를 기록하는 공간</small></span></Link><p className="nav-label">MY SPACE</p><nav aria-label="주요 메뉴">{pages.map(p=><NavLink key={p.path} to={p.path} end={p.path==='/'} onClick={()=>setMenu(false)}><span aria-hidden="true">{p.icon}</span>{p.name}</NavLink>)}</nav><div className="sidebar-bottom"><span className="tag">P2 · 개발 환경</span><p>기록은 당신의 것.<br/>연결은 안전하게.</p><small>Android 로컬 데이터는 자동으로<br/>가져오지 않습니다.</small></div></aside>{menu&&<button className="backdrop" aria-label="메뉴 닫기" onClick={()=>setMenu(false)}/>}<div className="workspace"><header className="topbar"><button className="menu-button" aria-label="메뉴 열기" onClick={()=>setMenu(!menu)}>☰</button><span>Life Diary <span className="muted">/ Web</span></span><div className="account">{account?<><Link to="/account/sessions">{account.email}</Link><button className="secondary" onClick={()=>void logout().catch(()=>undefined)}>로그아웃</button></>:<Link className="secondary" to="/login">로그인</Link>}</div></header><main><ConnectionNotice/>{error&&account&&<p className="error" role="alert">{error}</p>}<Routes>{pages.map(p=><Route key={p.path} path={p.path} element={p.path==='/calendar'?<SyncSchedules/>:<DomainPage page={p.path}/>}/>)}<Route path="/login" element={<Login/>}/>{Object.keys(authForms).map(path=><Route key={path} path={path} element={<AuthForm key={path}/>}/>)}<Route path="/account/sessions" element={<Sessions/>}/><Route path="*" element={<section className="card"><h1>페이지를 찾을 수 없습니다</h1><Link to="/">Dashboard로 돌아가기</Link></section>}/></Routes></main><footer>Life Diary · Web foundation <span>합성 데이터 전용 QA · 실제 기록 이전 없음</span></footer></div></div>;
}
function Login(){
 const {account,login}=useAuth();const navigate=useNavigate();const [email,setEmail]=useState(''),[password,setPassword]=useState(''),[busy,setBusy]=useState(false),[error,setError]=useState('');
 if(account)return <Navigate to="/" replace/>;
 async function submit(e:FormEvent){e.preventDefault();if(busy)return;setBusy(true);setError('');try{await login(email,password);navigate('/');}catch(e){setError(explain(e));}finally{setPassword('');setBusy(false);}}
 return <section className="card login-card"><span className="brand-mark">L</span><p className="eyebrow">WELCOME TO YOUR SPACE</p><h1>다시 만나서 반가워요</h1><p>격리 테스트 서버의 인증된 합성 계정으로 로그인하세요.</p><form onSubmit={submit}><label htmlFor="email">이메일</label><input id="email" type="email" autoComplete="username" required maxLength={254} value={email} onChange={e=>setEmail(e.target.value)} placeholder="tester@example.test" disabled={busy}/><label htmlFor="password">비밀번호</label><input id="password" type="password" autoComplete="current-password" required maxLength={128} value={password} onChange={e=>setPassword(e.target.value)} disabled={busy}/>{error&&<p className="error" role="alert">{error}</p>}<button className="primary" type="submit" disabled={busy}>{busy?'로그인 중…':'로그인'}</button></form><p className="fine-print">실제 사용자 계정을 입력하지 마세요. 로그인은 로컬 기록 이전에 동의하는 동작이 아닙니다.</p><AuthLinks/></section>;
}




