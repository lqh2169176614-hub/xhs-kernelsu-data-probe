import test from 'node:test';
import assert from 'node:assert/strict';
import {operationCommand,noteCommand,normalizeState,formatTime} from '../webroot/model.mjs';
test('root bridge permits only fixed operations',()=>{for(const action of ['start','cancel','status','report','export','info','update-check'])assert.match(operationCommand(action),/\/probe\.sh' (start|cancel|status|report|export|info|update-check)$/);for(const action of ['start; reboot','../../system','rm -rf /',null])assert.throws(()=>operationCommand(action));});
test('unknown and interrupted states are not success',()=>{assert.equal(normalizeState({state:'other'}).name,'状态未知');assert.equal(normalizeState({state:'interrupted'}).running,false);assert.equal(normalizeState({state:'running'}).running,true);assert.equal(normalizeState({state:'partial'}).name,'扫描不完整');});
test('report timestamps use Shanghai client timezone',()=>{assert.match(formatTime(Date.UTC(2026,11,8,0,0)),/08:00:00/);assert.equal(formatTime(NaN),'未知时间');});
test('note bridge accepts only fixed operations and exact IDs',()=>{
  const config={ownerId:'a'.repeat(24),noteId:'b'.repeat(24),pollSeconds:30,likes:true,favorites:false};
  assert.match(noteCommand('configure',config),/configure a{24} b{24} 30 true false$/);
  for(const action of ['identities','identity-report','identity-export'])assert.equal(noteCommand(action),`/system/bin/sh '/data/adb/modules/xhs_local_data_probe/notes.sh' ${action}`);
  for(const action of ['start;reboot','send','notify'])assert.throws(()=>noteCommand(action));
  for(const change of [{ownerId:'a; reboot'},{noteId:'../notes'},{pollSeconds:0},{pollSeconds:30.5},{likes:'true'},{likes:false,favorites:false}])assert.throws(()=>noteCommand('configure',{...config,...change}));
});
test('public account lookup stays separate from internal IDs and cannot inject commands',()=>{
  assert.match(noteCommand('identities',{publicId:'12345678901'}),/identities '12345678901'$/);
  assert.match(noteCommand('identities',{publicId:'Example_user-1'}),/identities 'Example_user-1'$/);
  assert.equal(noteCommand('identities',{publicId:''}),noteCommand('identities'));
  for(const publicId of ['x;reboot',"a'",'$(id)','a b','../x','a'.repeat(33),12345678901])assert.throws(()=>noteCommand('identities',{publicId}));
});
