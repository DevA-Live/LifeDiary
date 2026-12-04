import {useState} from 'react';
import {addDays,moveMonth,visibleDays,fallsOn,localDay,type CalendarItem} from './calendarModel';
import './calendar.css';
export function CalendarPanel({selected,onSelect,items}:{selected:string;onSelect:(day:string)=>void;items:CalendarItem[]}){
 const [mode,setMode]=useState<'month'|'week'>('month');const days=visibleDays(selected,mode),today=localDay();
 const heading=mode==='month'?`${Number(selected.slice(0,4))}년 ${Number(selected.slice(5,7))}월`:`${days[0].replaceAll('-','.')} – ${days[6].replaceAll('-','.')}`;
 return <section className="calendar-board" aria-label="일정 달력">
  <div className="calendar-toolbar"><div className="calendar-period"><button type="button" className="secondary" aria-label={mode==='month'?'이전 달':'이전 주'} onClick={()=>onSelect(mode==='month'?moveMonth(selected,-1):addDays(selected,-7))}>‹</button><h2 aria-live="polite">{heading}</h2><button type="button" className="secondary" aria-label={mode==='month'?'다음 달':'다음 주'} onClick={()=>onSelect(mode==='month'?moveMonth(selected,1):addDays(selected,7))}>›</button></div><div className="calendar-actions"><button type="button" className="secondary" onClick={()=>onSelect(today)}>오늘</button><div className="calendar-switch" aria-label="달력 보기"><button type="button" aria-pressed={mode==='month'} onClick={()=>setMode('month')}>월간</button><button type="button" aria-pressed={mode==='week'} onClick={()=>setMode('week')}>주간</button></div></div></div>
  <div className="calendar-scroll"><div className={'calendar-grid '+mode}>
   {['일','월','화','수','목','금','토'].map((day,i)=><div className={'calendar-weekday '+(i===0?'sunday':'')} key={day}>{day}</div>)}
   {days.map(day=>{const events=items.filter(item=>fallsOn(item.payload,day));const limit=mode==='month'?3:events.length;return <button type="button" key={day} className={'calendar-day '+(day===selected?'selected ':'')+(day===today?'today ':'')+(day.slice(0,7)!==selected.slice(0,7)?'outside':'')} aria-label={`${day}, 일정 ${events.length}개`} aria-pressed={day===selected} aria-current={day===today?'date':undefined} onClick={()=>onSelect(day)}><span className="calendar-number">{Number(day.slice(8))}{day===today&&<small>오늘</small>}</span><span className="calendar-day-events">{events.slice(0,limit).map(item=><span key={item.id} className={'calendar-chip '+(item.pending?'pending':'')} title={item.payload.title}><span>{item.payload.title}</span>{item.pending&&<small>{item.pending}</small>}</span>)}{events.length>limit&&<span className="calendar-more">+{events.length-limit}개 더 보기</span>}</span></button>;})}
  </div></div>
 </section>;
}
