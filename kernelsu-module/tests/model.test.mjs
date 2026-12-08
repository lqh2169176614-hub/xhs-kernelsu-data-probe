import test from 'node:test';
import assert from 'node:assert/strict';
import {operationCommand,normalizeState,formatTime} from '../webroot/model.mjs';
test('root bridge permits only fixed operations',()=>{for(const action of ['start','cancel','status','report','export'])assert.match(operationCommand(action),/\/probe\.sh' (start|cancel|status|report|export)$/);for(const action of ['start; reboot','../../system','rm -rf /',null])assert.throws(()=>operationCommand(action));});
test('unknown and interrupted states are not success',()=>{assert.equal(normalizeState({state:'other'}).name,'状态未知');assert.equal(normalizeState({state:'interrupted'}).running,false);assert.equal(normalizeState({state:'running'}).running,true);assert.equal(normalizeState({state:'partial'}).name,'扫描不完整');});
test('report timestamps use Shanghai client timezone',()=>{assert.match(formatTime(Date.UTC(2026,11,8,0,0)),/08:00:00/);assert.equal(formatTime(NaN),'未知时间');});
