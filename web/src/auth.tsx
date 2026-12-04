import {createContext,useCallback,useContext,useEffect,useRef,useState,type ReactNode} from 'react';
import {api,ApiError,explain,type Account} from './api';
type Auth={account:Account|null;loading:boolean;error:string|null;login:(email:string,password:string)=>Promise<void>;logout:()=>Promise<void>;restore:()=>Promise<void>;sessionChanged:()=>Promise<void>};
const Context=createContext<Auth|null>(null);
export function AuthProvider({children}:{children:ReactNode}) {
  const [account,setAccount]=useState<Account|null>(null),[loading,setLoading]=useState(true),[error,setError]=useState<string|null>(null);
  const epoch=useRef(0),channel=useRef<BroadcastChannel|null>(null);
  const restore=useCallback(async()=>{
    const current=++epoch.current;setLoading(true);setError(null);
    try { const user=await api.me();if(epoch.current===current)setAccount(user); }
    catch(e){if(epoch.current!==current)return;setAccount(null);if(!(e instanceof ApiError&&e.status===401))setError(explain(e));}
    finally{if(epoch.current===current)setLoading(false);}
  },[]);
  useEffect(()=>{
    if(typeof BroadcastChannel !== 'undefined') {
      channel.current=new BroadcastChannel('lifediary-session');
      channel.current.onmessage=()=>{api.invalidate();setAccount(null);void restore();};
    }
    void restore();
    return()=>{epoch.current++;channel.current?.close();channel.current=null;};
  },[restore]);
  const login=async(email:string,password:string)=>{
    const current=++epoch.current;setError(null);
    try {const user=await api.login(email,password);if(epoch.current===current){setAccount(user);channel.current?.postMessage('changed');}}
    finally{if(epoch.current===current)setLoading(false);}
  };
  const logout=async()=>{
    const current=++epoch.current;setError(null);
    try{await api.logout();if(epoch.current===current){setAccount(null);setLoading(false);channel.current?.postMessage('changed');}}
    catch(e){if(epoch.current===current){setError('서버 로그아웃을 확인하지 못했습니다. '+explain(e));setLoading(false);}throw e;}
  };
  const sessionChanged=async()=>{++epoch.current;api.invalidate();setAccount(null);channel.current?.postMessage('changed');await restore();};
  return <Context.Provider value={{account,loading,error,login,logout,restore,sessionChanged}}>{children}</Context.Provider>;
}
export function useAuth(){const value=useContext(Context);if(!value)throw new Error('Missing AuthProvider');return value;}

