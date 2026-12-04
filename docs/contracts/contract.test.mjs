import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { checkSchema, validate, validateTimetable, fromAndroid, toAndroid, validateDraft, validatePublish, validatePublished, validateSchedule } from './contract-validator.mjs';

const read = name => JSON.parse(readFileSync(new URL(name, import.meta.url),'utf8').replace(/^\uFEFF/,''));
const schemas = Object.fromEntries(['timetable','diary','publish','operation','published','diary-revision','schedule'].map(name=>[name,read(name+'.schema.json')]));
const fixtures = read('fixtures.json');
const copy = x => structuredClone(x);
const checkTable = value => {validate(schemas.timetable,value);validateTimetable(value);};
const checkDraft = value => {validate(schemas.diary,value);validateDraft(value);};

test('all schemas use supported keywords and declare draft 2020-12',()=>{
  for (const schema of Object.values(schemas)) {checkSchema(schema);assert.equal(schema.$schema,'https://json-schema.org/draft/2020-12/schema');}
  assert.throws(()=>checkSchema({type:'object',unsupported:true}),/Unsupported/);
});
test('synthetic fixtures satisfy shapes and semantic constraints',()=>{
  checkTable(fixtures.timetable);checkDraft(fixtures.manualDraft);checkDraft(fixtures.aiDraft);
  validate(schemas.publish,fixtures.publish);validate(schemas.operation,fixtures.operation);
  validatePublish(fixtures.publish,fixtures.aiDraft,'1');
});
test('large revisions round trip as strings without Number conversion',()=>{
  const rev=JSON.parse(JSON.stringify(fixtures.timetable)).revision;
  assert.equal(rev,'9007199254740993');
  assert.equal((BigInt(rev)+1n).toString(),'9007199254740994');
});
test('ownerId and approval identity cannot be supplied as request properties',()=>{
  assert.throws(()=>validate(schemas.operation,{...fixtures.operation,ownerId:fixtures.timetable.id}),/unexpected/);
  assert.throws(()=>validate(schemas.publish,{...fixtures.publish,approvedBy:fixtures.timetable.id}),/unexpected/);
});
test('integer, zero, leading-zero and malformed revisions are rejected',()=>{
  for(const revision of [1,'0','01','-1','1.2','']) assert.throws(()=>checkTable({...fixtures.timetable,revision}));
});
test('invalid UUID and calendar dates are rejected',()=>{
  assert.throws(()=>checkTable({...fixtures.timetable,id:'legacy-123'}));
  assert.throws(()=>checkTable({...fixtures.timetable,startsOn:'2026-02-30'}));
});
test('all Android weekdays and overnight boundaries round trip exactly',()=>{
  for(let day=0;day<7;day++) for(const [startMinute,endMinute] of [[0,1],[900,975],[1380,1440],[1380,1500],[1439,2879]]){
    const legacy={day,startMinute,endMinute};
    const slot=fromAndroid(legacy,fixtures.timetable.slots[0].slotId);
    checkTable({...fixtures.timetable,slots:[slot]});
    assert.deepEqual(toAndroid(slot),legacy);
  }
  const midnight=fromAndroid({day:0,startMinute:1380,endMinute:1440},fixtures.timetable.slots[0].slotId);
  assert.equal(midnight.endMinute,0);assert.equal(midnight.endDayOffset,1);
});
test('different Tuesday and Thursday times remain in one group',()=>{
  const [tuesday,thursday]=fixtures.timetable.slots;
  assert.deepEqual(toAndroid(tuesday),{day:1,startMinute:900,endMinute:975});
  assert.deepEqual(toAndroid(thursday),{day:3,startMinute:990,endMinute:1035});
});
test('duplicate slots, empty duration, invalid zones and excessive date ranges rejected',()=>{
  const value=copy(fixtures.timetable);
  assert.throws(()=>checkTable({...value,slots:[value.slots[0],value.slots[0]]}),/Duplicate/);
  assert.throws(()=>checkTable({...value,slots:[{...value.slots[0],endMinute:900}]}),/duration/);
  assert.throws(()=>checkTable({...value,zoneId:'Not/AZone'}));
  assert.throws(()=>checkTable({...value,endsOn:'2030-12-01'}),/range/);
  assert.throws(()=>fromAndroid({day:7,startMinute:0,endMinute:60},value.id),/day/);
});
test('AI draft must preserve generation ID and source revisions',()=>{
  assert.throws(()=>checkDraft({...fixtures.aiDraft,generationId:null}),/provenance/);
  assert.throws(()=>checkDraft({...fixtures.aiDraft,sourceRefs:[]}),/provenance/);
  assert.throws(()=>checkDraft({...fixtures.aiDraft,origin:'AI_CHAT'}),/Chat evidence/);
  assert.throws(()=>checkDraft({...fixtures.manualDraft,generationId:fixtures.aiDraft.generationId}),/provenance/);
  const value=copy(fixtures.aiDraft);delete value.sourceRefs[0].revision;
  assert.throws(()=>checkDraft(value),/required revision/);
});
test('generation output cannot claim published state or approval metadata',()=>{
  assert.throws(()=>checkDraft({...fixtures.aiDraft,state:'PUBLISHED'}),/const/);
  assert.throws(()=>checkDraft({...fixtures.aiDraft,approvedAt:'2026-11-27T00:00:00Z'}),/unexpected/);
});
test('publish checks both draft and published base revisions',()=>{
  assert.throws(()=>validatePublish({...fixtures.publish,draftRevision:'1'},fixtures.aiDraft,'1'),/REVISION_CONFLICT/);
  assert.throws(()=>validatePublish(fixtures.publish,fixtures.aiDraft,'2'),/REVISION_CONFLICT/);
  assert.throws(()=>validatePublish(fixtures.publish,{...fixtures.aiDraft,content:''},'1'),/publishable/);
});
test('empty manual drafts are saved but cannot be published',()=>{
  checkDraft(fixtures.manualDraft);
  assert.throws(()=>validatePublish({operationId:fixtures.publish.operationId,draftRevision:'1',basePublishedRevision:'0'},fixtures.manualDraft,'0'),/publishable/);
});
test('update operation requires identity and base revision',()=>{
  for(const key of ['operationId','entityId','baseRevision']){
    const value=copy(fixtures.operation);delete value[key];assert.throws(()=>validate(schemas.operation,value),/required/);
  }
});

const checkPublished=(entry,revision)=>{validate(schemas.published,entry);validate(schemas["diary-revision"],revision);validatePublished(entry,revision);};
const checkSchedule=value=>{validate(schemas.schedule,value);validateSchedule(value);};
test("published response points at exactly the approved immutable content",()=>{
  checkPublished(fixtures.published,fixtures.diaryRevision);
  assert.throws(()=>checkPublished({...fixtures.published,approvedRevision:"1"},fixtures.diaryRevision),/mismatch/);
  assert.throws(()=>checkPublished({...fixtures.published,currentRevisionId:fixtures.manualDraft.id},fixtures.diaryRevision),/mismatch/);
  const missing=copy(fixtures.published);delete missing.approval;assert.throws(()=>checkPublished(missing,fixtures.diaryRevision),/required/);
  assert.throws(()=>checkPublished(fixtures.published,{...fixtures.diaryRevision,content:" "}),/Empty/);
});
test("editing a draft has no structural write path into its prior published revision",()=>{
  const entry=copy(fixtures.published),revision=copy(fixtures.diaryRevision);
  checkDraft({...fixtures.aiDraft,content:"합성 편집본",revision:"3"});
  checkPublished(entry,revision);assert.deepEqual(revision,fixtures.diaryRevision);
  assert.throws(()=>validatePublish(fixtures.publish,{...fixtures.aiDraft,revision:"3"},"1"),/REVISION_CONFLICT/);
});
test("schedule time types distinguish date-only, all-day and timed intervals",()=>{
  for(const value of [fixtures.timedSchedule,fixtures.dateOnlySchedule,fixtures.allDaySchedule])checkSchedule(value);
  checkSchedule({...fixtures.timedSchedule,endAt:null});
  assert.throws(()=>checkSchedule({...fixtures.dateOnlySchedule,startAt:"2026-12-01T00:00:00Z"}));
  assert.throws(()=>checkSchedule({...fixtures.allDaySchedule,endDateExclusive:"2026-12-01"}));
  assert.throws(()=>checkSchedule({...fixtures.timedSchedule,endAt:fixtures.timedSchedule.startAt}));
  assert.throws(()=>checkSchedule({...fixtures.timedSchedule,startAt:"2026-02-30T12:00:00Z"}));
  assert.throws(()=>checkSchedule({...fixtures.timedSchedule,startAt:"2026-12-01T24:00:00Z"}));
});
test("new wire UUID is explicitly lowercase; existing mobile integer IDs are not rewritten",()=>{
  const value={...fixtures.timetable,id:"a0000000-0000-4000-8000-000000000001"};checkTable(value);
  assert.throws(()=>checkTable({...value,id:value.id.toUpperCase()}));
  assert.throws(()=>checkTable({...value,id:1000000001}));
});
