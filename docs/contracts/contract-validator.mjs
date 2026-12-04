// Contract tooling only. Not imported by Android, Web, or the Backend.
// Deliberately supports only the JSON Schema keywords used in this directory.
const keywords = new Set(['$schema','title','description','type','additionalProperties','required','properties','pattern','format','enum','const','minimum','maximum','minLength','maxLength','minItems','maxItems','items','anyOf']);

export function checkSchema(schema) {
  if (!schema || typeof schema !== 'object' || Array.isArray(schema)) throw Error('Invalid schema');
  for (const key of Object.keys(schema)) if (!keywords.has(key)) throw Error('Unsupported keyword: ' + key);
  for (const nested of Object.values(schema.properties ?? {})) checkSchema(nested);
  if (schema.items) checkSchema(schema.items);
  for (const nested of schema.anyOf ?? []) checkSchema(nested);
}
export function validate(schema, value, path = '$') {
  const fail = reason => { throw Error(path + ': ' + reason); };
  if (schema.anyOf) {
    if (!schema.anyOf.some(branch => { try { validate(branch,value,path); return true; } catch { return false; } })) fail('anyOf');
    return;
  }
  const type = value === null ? 'null' : Array.isArray(value) ? 'array' : typeof value;
  if (schema.type === 'integer' ? !Number.isSafeInteger(value) : schema.type && type !== schema.type) fail('type');
  if ('const' in schema && value !== schema.const) fail('const');
  if (schema.enum && !schema.enum.includes(value)) fail('enum');
  if (typeof value === 'string') {
    const length = [...value].length;
    if (schema.minLength !== undefined && length < schema.minLength) fail('minLength');
    if (schema.maxLength !== undefined && length > schema.maxLength) fail('maxLength');
    if (schema.pattern && !new RegExp(schema.pattern).test(value)) fail('pattern');
    if (schema.format === 'date') {
      if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) fail('date');
      const time = Date.parse(value + 'T00:00:00Z');
      if (!Number.isFinite(time) || new Date(time).toISOString().slice(0,10) !== value) fail('date');
    }
    if (schema.format === 'date-time') {
      if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$/.test(value) || !Number.isFinite(Date.parse(value))) fail('date-time');
      validate({type:'string',format:'date'},value.slice(0,10),path);
      if (Number(value.slice(11,13)) > 23 || Number(value.slice(14,16)) > 59 || Number(value.slice(17,19)) > 59) fail('date-time');
    }
    if (schema.format === 'uuid' && !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(value)) fail('uuid');
  }
  if (typeof value === 'number') {
    if (schema.minimum !== undefined && value < schema.minimum) fail('minimum');
    if (schema.maximum !== undefined && value > schema.maximum) fail('maximum');
  }
  if (type === 'array') {
    if (schema.minItems !== undefined && value.length < schema.minItems) fail('minItems');
    if (schema.maxItems !== undefined && value.length > schema.maxItems) fail('maxItems');
    value.forEach((item,index) => { if(schema.items) validate(schema.items,item,path+'['+index+']'); });
  }
  if (type === 'object') {
    for (const key of schema.required ?? []) if (!Object.hasOwn(value,key)) fail('required ' + key);
    for (const [key,entry] of Object.entries(value)) {
      if (schema.properties && Object.hasOwn(schema.properties,key)) validate(schema.properties[key],entry,path+'.'+key);
      else if (schema.additionalProperties === false) fail('unexpected ' + key);
    }
  }
  return value;
}

export function validateTimetable(value) {
  if (!value.title.trim()) throw Error('Blank title');
  new Intl.DateTimeFormat('en-US',{timeZone:value.zoneId}); // Reject unknown IANA zones.
  const days = (Date.parse(value.endsOn)-Date.parse(value.startsOn))/86400000;
  if (days < 0 || days > 730) throw Error('Invalid date range');
  if (new Set(value.slots.map(s=>s.slotId)).size !== value.slots.length) throw Error('Duplicate slotId');
  for (const slot of value.slots) {
    const duration = slot.endMinute + 1440*slot.endDayOffset-slot.startMinute;
    if (duration <= 0 || duration > 1440) throw Error('Invalid duration');
  }
}
export function fromAndroid(slot, slotId) {
  if (!Number.isInteger(slot.day) || slot.day < 0 || slot.day > 6) throw Error('Invalid Android day');
  if (!Number.isInteger(slot.startMinute) || slot.startMinute < 0 || slot.startMinute > 1439 ||
      !Number.isInteger(slot.endMinute) || slot.endMinute <= slot.startMinute ||
      slot.endMinute > 2879 || slot.endMinute-slot.startMinute > 1440) throw Error('Invalid Android interval');
  return {slotId,dayOfWeek:slot.day+1,startMinute:slot.startMinute,endMinute:slot.endMinute%1440,endDayOffset:Math.floor(slot.endMinute/1440)};
}
export function toAndroid(slot) {
  return {day:slot.dayOfWeek-1,startMinute:slot.startMinute,endMinute:slot.endMinute+1440*slot.endDayOffset};
}
export function validateDraft(value) {
  const ai = value.origin === 'AI_CHAT' || value.origin === 'AI_RECORDS';
  if (ai && (!value.generationId || !value.sourceRefs.length)) throw Error('AI provenance required');
  if (!ai && (value.generationId !== null || value.sourceRefs.length)) throw Error('Unexpected generation provenance');
  if (value.origin === 'AI_CHAT' && !value.sourceRefs.some(s=>s.type==='MESSAGE')) throw Error('Chat evidence required');
}
export function validatePublish(request, draft, publishedRevision) {
  if (request.draftRevision !== draft.revision || request.basePublishedRevision !== draft.basePublishedRevision ||
      request.basePublishedRevision !== publishedRevision) throw Error('REVISION_CONFLICT');
  if (draft.state !== 'DRAFT' || !draft.title.trim() || !draft.content.trim()) throw Error('Draft not publishable');
}

// These checks complement the structural schemas; they do not authenticate a server response.
export function validatePublished(entry, revision) {
  validateDraft(revision);
  if (!revision.title.trim() || !revision.content.trim()) throw Error("Empty published content");
  if (entry.id !== revision.entryId || entry.currentRevisionId !== revision.revisionId ||
      entry.revision !== revision.revision || entry.approvedRevision !== revision.revision || entry.date !== revision.date) throw Error("Published revision mismatch");
}
export function validateSchedule(value) {
  if (!value.title.trim()) throw Error("Blank title");
  if (value.timeType === "TIMED") {
    if (!value.startAt || !value.zoneId || value.date !== null || value.endDateExclusive !== null) throw Error("Invalid timed schedule");
    new Intl.DateTimeFormat("en-US",{timeZone:value.zoneId});
    if (value.endAt !== null && Date.parse(value.endAt) <= Date.parse(value.startAt)) throw Error("Invalid interval");
  } else {
    if (!value.date || value.startAt !== null || value.endAt !== null || value.zoneId !== null || value.notificationEnabled) throw Error("Invalid date schedule");
    if (value.timeType === "DATE_ONLY" && value.endDateExclusive !== null) throw Error("Unexpected date end");
    if (value.timeType === "ALL_DAY" && (!value.endDateExclusive || value.endDateExclusive <= value.date)) throw Error("Invalid all-day interval");
  }
}
