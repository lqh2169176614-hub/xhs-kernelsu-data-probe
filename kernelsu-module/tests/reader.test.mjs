import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';
const context=vm.createContext({});new vm.Script(fs.readFileSync(new URL('../reader/core.js',import.meta.url),'utf8')).runInContext(context);
const core=context.XhsDirectCore,config={ownerId:'a'.repeat(24),noteId:'b'.repeat(24)};
function raw(){return {eventId:'9007199254740993001',eventType:6,title:'赞了你的笔记',timestamp:'1796692497',actorId:'c'.repeat(24),noteId:config.noteId,redId:'12345678901',nickname:'test user'};}
test('real structured fields preserve exact event IDs, actor identity and public ID',()=>{
  const event=core.normalize(raw(),config);assert.equal(event.eventId,'9007199254740993001');assert.equal(event.kind,'like');assert.equal(event.redId,'12345678901');assert.equal(event.nickname,'test user');assert.equal(event.sendingReady,false);
});
test('unsupported actions, own account and foreign notes cannot produce recipient records',()=>{
  for(const patch of [{title:'赞了你的评论'},{title:'关注了你'},{eventType:999},{noteId:'d'.repeat(24)},{actorId:config.ownerId},{eventId:'100;reboot'},{timestamp:'unknown'}])assert.equal(core.normalize({...raw(),...patch},config),null);
});
test('a directly returned collection title is distinct from a like and missing public profile stays unresolved',()=>{
  assert.equal(core.normalize({...raw(),title:'收藏了你的笔记',eventType:7},config).kind,'favorite');
  const event=core.normalize({...raw(),redId:null},config);assert.equal(event.identityResolved,false);assert.equal(event.redId,null);assert.equal(event.actorId,'c'.repeat(24));
});
test('all-post scope accepts matching interactions from different notes without weakening actor checks',()=>{
  const all={...config,noteId:'*',scopeMode:'all'};
  const first=core.normalize(raw(),all);
  const second=core.normalize({...raw(),eventId:'9007199254740993002',noteId:'d'.repeat(24),title:'收藏了你的笔记',eventType:7},all);
  assert.equal(first.noteId,config.noteId);assert.equal(first.scopeMode,'all');
  assert.equal(second.noteId,'d'.repeat(24));assert.equal(second.kind,'favorite');
  assert.equal(core.normalize({...raw(),actorId:config.ownerId},all),null);
  assert.equal(core.normalize({...raw(),noteId:'invalid'},all),null);
});
test('unrelated profile and authentication fields cannot enter normalized events',()=>{
  const event=core.normalize({...raw(),cookie:'never-export',password:'never-export'},config);assert(!JSON.stringify(event).includes('never-export'));assert(!('password' in event));
});
