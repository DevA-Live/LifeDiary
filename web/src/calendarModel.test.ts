import {describe,it,expect} from 'vitest';
import {addDays,moveMonth,visibleDays,fallsOn,calendarItems,localDay} from './calendarModel';
import {emptySync,type SyncPayload} from './scheduleSync';
const payload:SyncPayload={title:'검증 일정',timeType:'DATE_ONLY',date:'2026-11-14',endDateExclusive:null,startAt:null,endAt:null,zoneId:null,category:'OTHER',status:'UPCOMING',memo:'',location:'',notificationEnabled:false};
describe('calendar dates and sync projection',()=>{
 it('covers a six-row month including year boundaries',()=>{const days=visibleDays('2027-01-15','month');expect(days).toHaveLength(42);expect(days[0]).toBe('2026-12-27');expect(days[41]).toBe('2027-02-06');});
 it('shows the selected week across months',()=>{expect(visibleDays('2026-12-01','week')).toEqual(['2026-11-29','2026-11-30','2026-12-01','2026-12-02','2026-12-03','2026-12-04','2026-12-05']);});
 it('clamps month moves and handles leap days',()=>{expect(moveMonth('2024-01-31',1)).toBe('2024-02-29');expect(moveMonth('2026-01-31',1)).toBe('2026-02-28');expect(addDays('2026-12-31',1)).toBe('2027-01-01');});
 it('keeps date-only dates unchanged',()=>{expect(fallsOn(payload,'2026-11-14')).toBe(true);expect(fallsOn(payload,'2026-11-15')).toBe(false);});
 it('excludes the end date of all-day events',()=>{const p={...payload,timeType:'ALL_DAY' as const,endDateExclusive:'2026-11-16'};expect(fallsOn(p,'2026-11-15')).toBe(true);expect(fallsOn(p,'2026-11-16')).toBe(false);});
 it('does not spill midnight ends into the next local day',()=>{const start=new Date(2026,10,14,20),end=new Date(2026,10,15,0);const p={...payload,timeType:'TIMED' as const,startAt:start.toISOString(),endAt:end.toISOString()};expect(fallsOn(p,localDay(start))).toBe(true);expect(fallsOn(p,localDay(end))).toBe(false);});
 it('shows overnight events on both days',()=>{const p={...payload,timeType:'TIMED' as const,startAt:new Date(2026,10,14,23).toISOString(),endAt:new Date(2026,10,15,1).toISOString()};expect(fallsOn(p,'2026-11-14')).toBe(true);expect(fallsOn(p,'2026-11-15')).toBe(true);});
 it('shows pending creates without altering the outbox',()=>{const state=emptySync();state.outbox=[{operationId:'op',entityType:'SCHEDULE',entityId:'id',action:'CREATE',baseRevision:null,payload}];const before=JSON.stringify(state);expect(calendarItems(state)[0].pending).toBe('등록 대기');expect(JSON.stringify(state)).toBe(before);});
 it('keeps server version visible on conflict and never resurrects tombstones',()=>{const state=emptySync();state.records.id={id:'id',revision:'2',deleted:false,payload};state.outbox=[{operationId:'op',entityType:'SCHEDULE',entityId:'id',action:'UPDATE',baseRevision:'1',payload:{...payload,title:'충돌 편집'},conflict:true}];expect(calendarItems(state)[0].payload.title).toBe(payload.title);state.records.id.deleted=true;expect(calendarItems(state)).toHaveLength(0);});
});
