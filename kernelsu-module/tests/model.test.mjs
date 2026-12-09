import test from 'node:test';
import assert from 'node:assert/strict';
import {operationCommand,noteCommand,noteJobStartCommand,noteJobResultCommand,readerCommand,readerConfigCommand,lanCommand,reportPageCommand,installedInfo,normalizeState,formatTime} from '../webroot/model.js';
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
test('report pages only accept fixed sections, numeric indexes and opaque revision IDs',()=>{
  const revision='a'.repeat(32);
  assert.match(reportPageCommand(revision,'databases',2),/view-page a{32} databases 2$/);
  assert.match(reportPageCommand(revision,'tables',1,400),/view-page a{32} tables-400 1$/);
  for(const args of [['../report','databases',0],[revision,'../files',0],[revision,'tables',0,-1],[revision,'databases',-1],[revision,'databases',Infinity]])assert.throws(()=>reportPageCommand(...args));
  for(const action of ['view-prepare','view-status','update-result'])assert.match(operationCommand(action),new RegExp(` ${action}$`));
});
test('installed metadata remains visible without launching a Java process',()=>{
  const info=installedInfo('id=xhs_local_data_probe\nversion=v0.5.0\nversionCode=5000\nupdateJson=https://github.com/alice/module/releases/latest/download/update.json\n','id=xhs_local_data_probe\nversion=v0.5.1\nversionCode=5001\n');
  assert.equal(info.installedVersion,'v0.5.0');assert.equal(info.rebootRequired,true);assert.equal(info.pendingVersion,'v0.5.1');assert.equal(info.updateConfigured,true);
  assert.equal(installedInfo('id=another_module\n').status,'metadata-unavailable');
});
test('background note jobs retain argument validation and fixed result paths',()=>{
  assert.match(noteJobStartCommand('catalog',undefined,'request-1'),/job-start catalog request-1$/);
  assert.match(noteJobResultCommand('configure','request-2'),/job-result configure request-2$/);
  assert.match(noteJobStartCommand('identities',{publicId:'Example123'},'request-3'),/job-start identities request-3 'Example123'$/);
  for(const action of ['../report','run','send','catalog;reboot']){assert.throws(()=>noteJobStartCommand(action));assert.throws(()=>noteJobResultCommand(action));}
  assert.throws(()=>noteJobStartCommand('identities',{publicId:"';reboot"},'request-4'));
  assert.throws(()=>noteJobResultCommand('catalog','../previous-request'));
});
test('automatic reader exposes only fixed lifecycle commands',()=>{
  for(const action of ['start','stop','report','export'])assert.match(readerCommand(action),new RegExp(`reader.sh' ${action}$`));
  for(const action of ['send','../state','start;reboot',null])assert.throws(()=>readerCommand(action));
});
test('reader scope configuration accepts only fixed-note or all-posts modes',()=>{
  const config={ownerId:'a'.repeat(24),noteId:'b'.repeat(24),scopeMode:'fixed',pollSeconds:10,likes:true,favorites:true};
  assert.match(readerConfigCommand(config),/reader.sh' configure a{24} fixed b{24} 10 true true$/);
  assert.match(readerConfigCommand({...config,scopeMode:'all'}),/reader.sh' configure a{24} all b{24} 10 true true$/);
  for(const change of [{scopeMode:'account'},{noteId:'*'},{pollSeconds:9},{favorites:false,likes:false},{ownerId:'x;reboot'}])assert.throws(()=>readerConfigCommand({...config,...change}));
});
test('local Wi-Fi control exposes only fixed server lifecycle commands',()=>{
  for(const action of ['start','stop','status','rotate'])assert.match(lanCommand(action),new RegExp(`lan.sh' ${action}$`));
  for(const action of ['send','../state','start;reboot',null])assert.throws(()=>lanCommand(action));
});
