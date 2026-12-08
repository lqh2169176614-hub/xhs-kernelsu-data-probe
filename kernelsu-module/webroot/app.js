import {exec} from './kernelsu.js';
import {operationCommand,normalizeState,formatTime,changeNames} from './model.mjs';
const byId=id=>document.getElementById(id);
const bridge=typeof ksu!=='undefined'&&typeof ksu.exec==='function';
let pending=false,report=null,lastReportStamp=0,refreshing=false;
function node(tag,text,cls){const element=document.createElement(tag);if(text!==undefined)element.textContent=text;if(cls)element.className=cls;return element;}
async function call(action){let timer;try{const response=await Promise.race([exec(operationCommand(action)),new Promise((_,reject)=>timer=setTimeout(()=>reject(Error('模块接口响应超时，请重新打开 WebUI')),10000))]);if(Number(response.errno)!==0)throw Error(response.stderr||response.stdout||'模块操作失败');return response.stdout.trim();}finally{clearTimeout(timer);}}
function message(text){byId('message').textContent=text;}
function renderReport(value){
  report=value;lastReportStamp=value.createdEpochMs||0;
  byId('files').textContent=value.filesExamined??'—';byId('tables').textContent=value.candidateTables??'—';
  byId('changes').textContent=value.difference?.available?value.difference.count:'—';
  byId('time').textContent=value.createdEpochMs?formatTime(value.createdEpochMs):'尚未扫描';
  byId('conclusion').textContent=value.conclusion||'还没有报告。先开始一次扫描。';
  byId('coverage').textContent=value.status==='ok'?'本次扫描在配置范围内完成；缓存变化不代表已识别具体互动。':'本次结果不完整或未完成，不更新有效基线，请查看状态与错误信息。';
  byId('error').hidden=!value.error&&!value.persistenceError;
  byId('error').textContent=[value.error,value.persistenceError,...(value.notes||[])].filter(Boolean).join('\n');
  if(value.notes?.length){byId('error').hidden=false;}
  const k=value.kernelEnvironment||{};
  byId('kernel').textContent=[k.release||'尚未读取',...Object.entries(k.config||{}).map(([a,b])=>`${a}=${b}`),k.configNote||''].filter(Boolean).join('\n');
  const diff=value.difference||{};byId('baseline').textContent=diff.baselineEpochMs?formatTime(diff.baselineEpochMs):'首次有效扫描后建立';
  const changes=byId('difference');changes.replaceChildren();
  if(!diff.available)changes.append(node('div',diff.reason||'等待有效报告','empty'));
  else if(!diff.changes?.length)changes.append(node('div','本次未发现可报告的缓存变化。','empty'));
  else for(const item of diff.changes){const row=node('div',changeNames[item.kind]||item.kind,'change');row.append(node('small',[item.path,item.table].filter(Boolean).join(' · ')));if(item.detail)row.append(node('small',`${item.detail.before}${item.detail.beforeCapped?'+':''} → ${item.detail.after}${item.detail.afterCapped?'+':''}`));changes.append(row);}
  const list=byId('databases');list.replaceChildren();
  if(!value.databases?.length)list.append(node('div','本次未得到可解析的 SQLite 数据库结构。','empty'));
  else for(const db of value.databases){const block=node('details',undefined,'db');block.append(node('summary',db.path));
    if(db.error)block.append(node('p',db.error,'error'));
    for(const table of db.tables||[]){const row=node('div',undefined,'table');row.append(node('strong',table.name));if(table.candidate)row.append(node('span','候选','candidate'));row.append(node('div',(table.columns||[]).join(', '),'columns'));if(table.rowCount!==undefined)row.append(node('p',`汇总计数 ${table.rowCount}${table.rowCountCapped?'+':''} · 未提取记录字段值`));if(table.rowCheckError)row.append(node('p',`计数失败：${table.rowCheckError}`));block.append(row);}list.append(block);}
  for(const cache of value.opaqueCaches||[]){const block=node('details',undefined,'db');block.append(node('summary',cache.path+' · 尚未解码'));block.append(node('p',`${cache.format} · ${cache.sizeBytes} 字节`));block.append(node('p','仅记录文件元数据，尚不能读取互动用户或触发私信。'));list.append(block);}
  byId('export').disabled=!bridge||!value.createdEpochMs;
}
async function refresh(){
  if(!bridge||refreshing)return;refreshing=true;
  try{const raw=JSON.parse(await call('status'));const state=normalizeState(raw);byId('state').textContent=state.name;byId('phase').textContent=state.phase+(raw.filesExamined!==undefined?` · ${raw.filesExamined} 个文件`:'');byId('scan').disabled=pending||state.running;byId('cancel').disabled=!state.running;if(state.error)message(state.error);
    if(!state.running){const next=JSON.parse(await call('report'));if(next.createdEpochMs&&next.createdEpochMs!==lastReportStamp)renderReport(next);}
  }catch(error){message(error.message);byId('state').textContent='模块连接失败';byId('scan').disabled=false;byId('cancel').disabled=true;}finally{refreshing=false;}
}
byId('scan').addEventListener('click',async()=>{if(pending)return;pending=true;byId('scan').disabled=true;message('已请求扫描，完成后自动显示结果。');try{await call('start');}catch(error){message(error.message);}finally{pending=false;await refresh();}});
byId('cancel').addEventListener('click',async()=>{try{message(await call('cancel'));}catch(error){message(error.message);}});
byId('export').addEventListener('click',async()=>{try{message('报告已导出：'+await call('export'));}catch(error){message(error.message);}});
if(!bridge){byId('state').textContent='需要在 KernelSU 中打开';byId('phase').textContent='当前是普通浏览器，未连接 Root 接口。';message('请在 KernelSU 模块页面点击本模块 WebUI。普通浏览器仅用于查看界面。');}
else{await refresh();setInterval(refresh,2500);}
