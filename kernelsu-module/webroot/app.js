import {exec} from './kernelsu.js';
import {operationCommand,noteCommand,normalizeState,formatTime,changeNames} from './model.mjs';
const byId=id=>document.getElementById(id);
const bridge=typeof ksu!=='undefined'&&typeof ksu.exec==='function';
let pending=false,report=null,lastReportStamp=0,refreshing=false;
function node(tag,text,cls){const element=document.createElement(tag);if(text!==undefined)element.textContent=text;if(cls)element.className=cls;return element;}
async function runFixed(command,timeoutMs=10000){let timer;try{const response=await Promise.race([exec(command),new Promise((_,reject)=>timer=setTimeout(()=>reject(Error('模块接口响应超时，请重新打开 WebUI')),timeoutMs))]);if(Number(response.errno)!==0)throw Error(response.stderr||response.stdout||'模块操作失败');return response.stdout.trim();}finally{clearTimeout(timer);}}
async function call(action){return runFixed(operationCommand(action),action==='update-check'?30000:10000);}
function message(text){byId('message').textContent=text;}
function renderReport(value){
  report=value;lastReportStamp=value.createdEpochMs||0;
  byId('files').textContent=value.filesExamined??'—';byId('tables').textContent=value.candidateTables??'—';
  byId('changes').textContent=value.difference?.available?value.difference.count:'—';
  byId('time').textContent=value.createdEpochMs?formatTime(value.createdEpochMs):'尚未扫描';
  byId('conclusion').textContent=value.conclusion||'还没有报告。先开始一次扫描。';
  byId('coverage').textContent=value.status==='ok'?'本次扫描在配置范围内完成；缓存变化不代表已识别具体互动。':'本次结果不完整或未完成，不更新有效基线，请查看状态与错误信息。';
  if(value.inventory){const inventory=value.inventory;byId('coverage').textContent+=` 候选源文件 ${inventory.selectedSourceFiles} 个，排队 ${inventory.queuedSourceFiles} 个，忽略资源/附属文件 ${inventory.ignoredFiles} 个。`;}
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

let moduleUpdateConfigured=false;
async function refreshModuleInfo(){
  try{
    const info=JSON.parse(await call('info'));
    moduleUpdateConfigured=info.updateConfigured===true;
    byId('module-version').textContent=info.status==='ok'?`已安装 ${info.installedVersion}`:'安装版本不可读';
    byId('update-status').textContent=(info.rebootRequired?`待生效版本 ${info.pendingVersion}，请按管理器提示重启。 `:'')+(info.updateConfigured?'已配置管理器云更新地址；联网检查由 KernelSU 管理器执行。':'安装包未配置云更新地址，需要从下方下载新版 ZIP 覆盖安装。');
    byId('update-endpoint').textContent=info.updateJson||'未配置更新地址';
  }catch(error){byId('module-version').textContent='安装版本读取失败';byId('update-status').textContent=error.message;}
}
if(bridge)await refreshModuleInfo();
byId('update-check').disabled=!bridge;
let checkingCloudUpdate=false;
async function checkCloudUpdate(){
  if(checkingCloudUpdate)return;checkingCloudUpdate=true;
  byId('update-check').disabled=true;byId('update-status').textContent='正在从 GitHub 检查最新版本…';
  try{
    const result=JSON.parse(await call('update-check'));
    if(result.status==='error')throw Error(result.error||'无法读取云端版本');
    byId('update-status').textContent=result.status==='update-available'?`云端 ${result.version}，本机 ${result.installedVersion}。请在 KernelSU 管理器更新，或下载模块 ZIP 后从本地安装。`:`本机版本不低于云端 ${result.version}。`;
    if(result.rebootRequired)byId('update-status').textContent+=` 待生效 ${result.pendingVersion}，请按管理器提示重启。`;
  }catch(error){byId('update-status').textContent='云更新检查失败：'+error.message+'。可打开下方下载页获取模块 ZIP。';}
  finally{checkingCloudUpdate=false;byId('update-check').disabled=false;}
}
byId('update-check').addEventListener('click',checkCloudUpdate);

let cachedNotes=[],noteBusy=false,noteRefreshBusy=false;
function selectedNoteConfig(){
  const selected=byId('note-select').value;if(selected==='')throw Error('请先选择一篇笔记');const note=cachedNotes[Number(selected)];if(!note)throw Error('所选笔记不存在');
  return {ownerId:note.ownerId,noteId:note.noteId,pollSeconds:Number(byId('note-interval').value),likes:byId('note-likes').checked,favorites:byId('note-favorites').checked};
}
function noteMessage(text){byId('note-message').textContent=text;}
async function noteCall(action,config){return runFixed(noteCommand(action,config));}
async function loadNotes(){
  const result=JSON.parse(await noteCall('catalog'));cachedNotes=result.notes||[];
  const select=byId('note-select');const placeholder=node('option','选择笔记');placeholder.value='';select.replaceChildren(placeholder);
  cachedNotes.forEach((note,index)=>{const option=node('option',note.title+' · '+note.ownerId.slice(-6));option.value=String(index);select.append(option);});
  select.disabled=!cachedNotes.length;byId('note-start').disabled=!cachedNotes.length;
  const config=result.config;if(config){const index=cachedNotes.findIndex(n=>n.noteId===config.noteId&&n.ownerId===config.ownerId);if(index>=0)select.value=String(index);byId('note-interval').value=config.pollSeconds;byId('note-likes').checked=config.likes;byId('note-favorites').checked=config.favorites;}
  noteMessage(cachedNotes.length?'已读取作者缓存。当前只支持计数变化，不能确定互动用户或发送私信。':'没有找到可解析的作者笔记缓存；请先在小红书打开自己的笔记主页。');
}
async function refreshNote(){
  if(!bridge||noteRefreshBusy||noteBusy)return;noteRefreshBusy=true;
  try{const value=JSON.parse(await noteCall('report'));let active=value.status?.state==='watching';
    if(active&&Date.now()-(value.status.updatedEpochMs||0)>65000){byId('note-watch-state').textContent='采样进程心跳过期';active=false;}
    else byId('note-watch-state').textContent=active?'正在读取本地缓存':value.status?.state==='error'?'采样已停止：数据读取失败':'采样已停止';
    byId('note-load').disabled=active;byId('note-start').disabled=active||!cachedNotes.length;byId('note-stop').disabled=!active;byId('note-select').disabled=active||!cachedNotes.length;
    byId('note-interval').disabled=active;byId('note-likes').disabled=active;byId('note-favorites').disabled=active;
    if(value.status?.error)noteMessage(value.status.error);
    const snapshot=value.snapshot;if(snapshot){byId('note-summary').textContent=`${snapshot.title} · 点赞 ${snapshot.likes} · 收藏 ${snapshot.favorites}\n采样：${formatTime(snapshot.observedEpochMs)} · 缓存更新：${formatTime(snapshot.cacheModifiedMs)}\n互动用户身份缺失，私信发送不可用。`;const list=byId('note-history');list.replaceChildren();
      const changes=(snapshot.changes||[]).slice(-20).reverse();for(const change of changes){const row=node('div',`${change.kind==='likes'?'点赞':'收藏'} ${change.before} → ${change.after}（${change.delta>0?'+':''}${change.delta}）`,'change');row.append(node('small',formatTime(change.observedEpochMs)+' · 未识别操作用户，不触发私信'));list.append(row);}
      if(!changes.length)list.append(node('p','尚无计数变化；首次采样只建立基线。','help'));
    }
  }catch(error){noteMessage(error.message);}finally{noteRefreshBusy=false;}
}
byId('note-load').addEventListener('click',async()=>{try{await loadNotes();}catch(error){noteMessage(error.message);}});
byId('note-start').addEventListener('click',async()=>{if(noteBusy)return;noteBusy=true;byId('note-start').disabled=true;try{
  await noteCall('configure',selectedNoteConfig());
  await noteCall('start');noteMessage('采样已请求启动，首次建立计数基线。不会发送私信。');
}catch(error){noteMessage(error.message);}finally{noteBusy=false;await refreshNote();}});
byId('note-stop').addEventListener('click',async()=>{try{await noteCall('stop');noteMessage('已请求停止采样。');}catch(error){noteMessage(error.message);}});
if(bridge){byId('note-load').disabled=false;try{await loadNotes();}catch(error){noteMessage(error.message);}await refreshNote();setInterval(refreshNote,5000);}

function renderIdentities(value){
  const states={'not-scanned':'尚未查找',ok:'查找完成',partial:'查找范围不完整','cache-unavailable':'缓存不可读'};
  byId('identity-state').textContent=states[value.status]||'状态未知';
  byId('identity-export').disabled=!bridge||!value.createdEpochMs;
  const list=byId('identity-list');list.replaceChildren();
  if(!value.createdEpochMs)return;
  const candidates=value.candidates||[];
  byId('identity-summary').textContent=`笔记 ${value.noteId}\n检查 ${value.filesRead} 个文件 · JSON ${value.jsonFiles} 个 · 候选记录 ${candidates.length} 条\n查找时间：${formatTime(value.createdEpochMs)} · 已验证互动 0 条`;
  byId('identity-message').textContent=(value.status==='partial'?'部分文件未能检查，不能据此判断互动是否存在。':'')+(candidates.length?'候选 ID 的字段结构符合条件，仍需核对真实来源与测试互动。私信发送不可用。':'未找到受支持的用户互动明细；计数、作者 ID 和评论者 ID 不能替代点赞者或收藏者 ID。');
  for(const candidate of candidates){const row=node('div',`${candidate.kind==='like'?'点赞':'收藏'}候选用户：${candidate.actorId}`,'change');row.append(node('small','待核验 · '+candidate.sourcePath));row.append(node('small',candidate.jsonPath));list.append(row);}
  const account=value.knownAccount;
  if(account?.requestedRedId){
    const statuses={'not-found':'缓存里未找到该小红书号','red-id-without-supported-internal-id':'找到小红书号，尚无受支持的内部 ID','mapping-candidate':'找到账号对应的内部 ID 候选','conflicting-mappings':'缓存中的账号对应关系有冲突'};
    list.append(node('p',`${account.requestedRedId}：${statuses[account.lookupStatus]||'待核对'}`,'help'));
    for(const mapping of account.mappings||[]){const row=node('div',`账号内部 ID 候选：${mapping.internalUserId}`,'change');row.append(node('small',`${mapping.sourcePath} · ${mapping.jsonPath}`));list.append(row);}
    list.append(node('p',`关联到 ${account.matchedInteractionCandidateCount||0} 条互动候选。找到账号只能确认缓存中的对应关系，实际点赞或收藏仍待验证。`,'help'));
  }
}
byId('identity-scan').addEventListener('click',async()=>{
  if(noteBusy)return;noteBusy=true;byId('identity-scan').disabled=true;
  byId('identity-message').textContent='正在检查所选笔记的直接缓存，最多读取约 3 秒。';
  try{
    const config=selectedNoteConfig(),current=JSON.parse(await noteCall('report'));
    if(current.config?.ownerId!==config.ownerId||current.config?.noteId!==config.noteId)await noteCall('configure',config);
    renderIdentities(JSON.parse(await noteCall('identities',{publicId:byId('identity-known-id').value.trim()})));
  }catch(error){byId('identity-message').textContent=error.message;}
  finally{noteBusy=false;byId('identity-scan').disabled=false;await refreshNote();}
});
byId('identity-export').addEventListener('click',async()=>{try{byId('identity-message').textContent='报告已导出：'+await noteCall('identity-export');}catch(error){byId('identity-message').textContent=error.message;}});
if(bridge){byId('identity-scan').disabled=false;try{renderIdentities(JSON.parse(await noteCall('identity-report')));}catch(error){byId('identity-message').textContent=error.message;}}
if(bridge&&moduleUpdateConfigured)checkCloudUpdate();
