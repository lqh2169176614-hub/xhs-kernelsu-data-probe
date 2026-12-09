import {exec} from './kernelsu.js';
import {operationCommand,noteCommand,noteJobStartCommand,noteJobResultCommand,readerCommand,readerConfigCommand,lanCommand,reportPageCommand,installedInfo,normalizeState,formatTime,changeNames} from './model.js';
const byId=id=>document.getElementById(id);
const bridge=typeof ksu!=='undefined'&&typeof ksu.exec==='function';
let pending=false,refreshing=false,reportBusy=false,noteBusy=false,noteWatching=false,checkingCloudUpdate=false;
let cachedNotes=[],noteJobSequence=0;
function node(tag,text,cls){const result=document.createElement(tag);if(text!==undefined)result.textContent=text;if(cls)result.className=cls;return result;}
function message(text){byId('message').textContent=text;}
function noteMessage(text){byId('note-message').textContent=text;}
function pause(ms){return new Promise(resolve=>setTimeout(resolve,ms));}
async function runFixed(command){
  let timer;
  try{
    const response=await Promise.race([exec(command),new Promise((_,reject)=>timer=setTimeout(()=>reject(Error('模块接口未响应，可退出 WebUI 后重试')),8000))]);
    if(Number(response.errno)!==0)throw Error(response.stderr||response.stdout||'模块操作失败');
    return response.stdout.trim();
  }finally{clearTimeout(timer);}
}
const call=action=>runFixed(operationCommand(action));
const noteCall=(action,config)=>runFixed(noteCommand(action,config));
const directCall=action=>runFixed(readerCommand(action));
let directRefreshing=false,directStarting=false,directConfigDirty=false,lanBusy=false;
async function refreshDirect(){
  if(!bridge||directRefreshing)return;directRefreshing=true;
  try{
    const value=JSON.parse(await directCall('report'));let running=value.worker?.state==='running'&&Date.now()-(value.worker.updatedEpochMs||0)<15000;
    byId('direct-status').textContent=running?'自动识别运行中':'识别已停止';
    byId('direct-start').disabled=directStarting||running;byId('direct-stop').disabled=!running;
    for(const id of ['direct-scope','direct-interval','direct-likes','direct-favorites'])byId(id).disabled=running||directStarting;
    if(value.config&&!directConfigDirty){
      byId('direct-scope').value=value.config.scopeMode==='all'?'all':'fixed';
      byId('direct-interval').value=value.config.pollSeconds||10;
      byId('direct-likes').checked=value.config.likes!==false;byId('direct-favorites').checked=value.config.favorites!==false;
      const anchor=value.config.scopeMode==='all'?value.config.fixedNoteId:value.config.noteId;
      if(cachedNotes.length){const index=cachedNotes.findIndex(note=>note.ownerId===value.config.ownerId&&note.noteId===anchor);if(index>=0)byId('note-select').value=String(index);}
    }
    byId('direct-scope-help').textContent=byId('direct-scope').value==='all'
      ?'全部模式读取所选作者账号下的所有笔记；首次切换会重新建立历史基线。'
      :'固定模式只读取上方选中的那篇笔记。';
    const snapshot=value.snapshot;if(!snapshot)return;
    byId('direct-export').disabled=false;
    const allMode=snapshot.scopeMode==='all';
    byId('direct-summary').textContent=`模式：${allMode?'全部笔记':'固定笔记'} · 本轮检查 ${snapshot.notesScanned||0} 篇笔记 / ${snapshot.pagesScanned||0} 页 · 当前互动 ${snapshot.latestEventCount||0} 条 · 基线后新增 ${snapshot.newEventCount||0} 条\n最近轮询：${formatTime(snapshot.updatedEpochMs)} · ${snapshot.baselineEstablished?'历史基线已建立':'等待首次完整数据'} · 每 ${value.config?.pollSeconds||10} 秒重新检查`;
    if(snapshot.error)byId('direct-message').textContent=snapshot.error;
    else if(running&&Date.now()-(snapshot.updatedEpochMs||0)>90000)byId('direct-message').textContent='数据暂未更新，请确认主小红书仍在运行且网络可用。';
    else byId('direct-message').textContent='每 10 秒起读取最新点赞与收藏；历史记录不算新增，不发送私信。';
    const events=byId('direct-events');events.replaceChildren();
    for(const item of (snapshot.events||[]).slice().sort((a,b)=>(b.eventEpochMs||0)-(a.eventEpochMs||0))){
      const row=node('div',`${item.nickname||'昵称未返回'} · 小红书号 ${item.redId||'资料待解析'} · ${item.kind==='like'?'点赞':'收藏'}`,'change');
      row.append(node('small',`${item.isNew?'新增互动':'历史基线'} · 笔记 ${item.noteId} · ${formatTime(item.eventEpochMs)} · 内部 ID ${item.actorId}`));events.append(row);
    }
  }catch(error){byId('direct-message').textContent=error.message;}
  finally{directRefreshing=false;}
}
async function refreshLan(){
  if(!bridge)return;
  try{
    const value=JSON.parse(await runFixed(lanCommand('status'))),server=value.server||{},running=server.state==='running';
    byId('lan-state').textContent=running?'本地 Wi‑Fi 服务运行中':server.state==='error'?'服务启动失败':'服务已关闭';
    byId('lan-addresses').textContent=running?(server.addresses||[]).map(address=>`${address}:${server.port||39121}`).join('\n')||'已运行，但未发现可用 IPv4 地址':'服务开启后显示';
    byId('lan-key').value=running&&/^[a-f0-9]{64}$/.test(value.key||'')?value.key:'服务开启后显示';
    byId('lan-start').disabled=lanBusy||running;byId('lan-stop').disabled=lanBusy||!running;byId('lan-rotate').disabled=lanBusy||!running;
    if(server.error==='wifi-private-network-not-available')byId('lan-message').textContent='没有发现私网 IPv4 地址。请先连接 Wi‑Fi，再重新开启服务。';
    else if(server.error)byId('lan-message').textContent=`服务错误：${server.error}`;
    else byId('lan-message').textContent=running?`${server.readerMessage||'手机端读取状态会自动同步。'} 仅允许同一私网网段的设备；配对密钥和互动数据不会明文通过 Wi‑Fi。`:'服务默认关闭。开启后会自动尝试读取点赞和收藏；电脑和手机需处于同一 Wi‑Fi/私网。';
  }catch(error){byId('lan-message').textContent=error.message;}
}
async function runLan(action){
  if(lanBusy)return;lanBusy=true;for(const id of ['lan-start','lan-stop','lan-rotate'])byId(id).disabled=true;
  try{
    await runFixed(lanCommand(action));
    for(let attempt=0;attempt<20;attempt++){
      await pause(400);const value=JSON.parse(await runFixed(lanCommand('status'))),state=value.server?.state;
      if(action==='stop'?state==='stopped':state==='running'||state==='error')break;
    }
  }catch(error){byId('lan-message').textContent=error.message;}
  finally{lanBusy=false;await refreshLan();}
}
async function noteJob(action,config){
  const jobId=Date.now().toString(36)+'-'+(++noteJobSequence);
  await runFixed(noteJobStartCommand(action,config,jobId));
  for(let attempt=0;attempt<40;attempt++){
    await pause(500);const result=JSON.parse(await runFixed(noteJobResultCommand(action,jobId)));
    if(result.state==='error')throw Error(result.error||'笔记操作失败');
    if(result.state==='done')return result.result;
  }
  throw Error('笔记操作仍在后台，界面可继续使用，稍后再试');
}
function mountPages(container,revision,kind,total,render,database){
  container.replaceChildren();if(!total){container.append(node('p','暂无记录','empty'));return;}
  const rows=node('div'),controls=node('div',undefined,'actions'),previous=node('button','上一页'),next=node('button','下一页'),label=node('span','加载中…','help');
  controls.append(previous,label,next);container.append(rows,controls);let current=0,busy=false;
  async function load(page){
    if(busy)return;busy=true;previous.disabled=true;next.disabled=true;
    try{
      const data=JSON.parse(await runFixed(reportPageCommand(revision,kind,page,database)));
      if(data.missing)throw Error('该报告分页已过期，请点击「加载报告」重新准备');
      rows.replaceChildren();for(const item of data.items||[])rows.append(render(item));
      current=page;label.textContent=`第 ${page+1} 页 · 共 ${data.total} 条`;previous.disabled=page===0;next.disabled=!data.hasMore;
    }catch(error){rows.replaceChildren(node('p',error.message,'error'));label.textContent='加载失败';previous.disabled=current===0;next.disabled=false;}
    finally{busy=false;}
  }
  previous.addEventListener('click',()=>load(Math.max(0,current-1)));next.addEventListener('click',()=>load(current+1));load(0);
}
function renderTable(table){
  const row=node('div',undefined,'table');row.append(node('strong',table.name));if(table.candidate)row.append(node('span','候选','candidate'));
  row.append(node('div',(table.columns||[]).join(', '),'columns'));
  if(table.columnsPreviewOnly)row.append(node('p',`共 ${table.columnCount} 个字段，页面预览前 20 个；完整内容见导出报告。`,'help'));
  if(table.rowCount!==undefined)row.append(node('p',`汇总计数 ${table.rowCount}`));if(table.rowCheckError)row.append(node('p',table.rowCheckError,'error'));return row;
}
function renderSummary(value){
  byId('files').textContent=value.filesExamined??'—';byId('tables').textContent=value.candidateTables??'—';byId('changes').textContent=value.changeCount??0;
  byId('time').textContent=formatTime(value.createdEpochMs);byId('conclusion').textContent=value.conclusion||'报告已准备。';
  byId('coverage').textContent=(value.status==='ok'?'本次扫描在配置范围内完成。':'本次报告不完整，请查看具体错误。')+' 页面分页显示，导出的原始报告保留完整数据。';
  byId('error').textContent=[value.error,value.persistenceError,...(value.notes||[])].filter(Boolean).join('\n');byId('error').hidden=!byId('error').textContent;
  const kernel=value.kernelEnvironment||{};byId('kernel').textContent=[kernel.release,kernel.configNote].filter(Boolean).join('\n');
  const diff=value.difference||{};byId('baseline').textContent=diff.baselineEpochMs?formatTime(diff.baselineEpochMs):'尚未建立';
  if(!diff.available)byId('difference').replaceChildren(node('p',diff.reason||'暂无对比基线','help'));
  else mountPages(byId('difference'),value.viewRevision,'changes',value.changeCount,item=>{
    const row=node('div',changeNames[item.kind]||item.kind,'change');row.append(node('small',[item.path,item.table].filter(Boolean).join(' · ')));
    if(item.detail)row.append(node('small',`${item.detail.before} → ${item.detail.after}`));return row;
  });
  mountPages(byId('databases'),value.viewRevision,'databases',value.databaseCount,db=>{
    const block=node('details',undefined,'db'),body=node('div');block.append(node('summary',`${db.path} · ${db.tableCount} 张表`));if(db.error)block.append(node('p',db.error,'error'));block.append(body);
    let loaded=false;block.addEventListener('toggle',()=>{if(block.open&&!loaded){loaded=true;mountPages(body,value.viewRevision,'tables',db.tableCount,renderTable,db.index);}});return block;
  });
  mountPages(byId('opaque-caches'),value.viewRevision,'opaque',value.opaqueCount,item=>{
    const block=node('details',undefined,'db');block.append(node('summary',item.path+' · 尚未解码'));block.append(node('p',`${item.format} · ${item.sizeBytes} 字节`));return block;
  });
  byId('export').disabled=!bridge;
}
async function refresh(){
  if(!bridge||refreshing)return;refreshing=true;
  try{
    const raw=JSON.parse(await call('status')),state=normalizeState(raw);
    byId('state').textContent=state.name;byId('phase').textContent=state.phase+(raw.filesExamined!==undefined?` · ${raw.filesExamined} 个文件`:'');
    byId('scan').disabled=pending||state.running;if(raw.filesExamined!==undefined&&state.running)byId('files').textContent=raw.filesExamined;
    if(state.error)message(state.error);
  }catch(error){byId('state').textContent='模块连接未完成';message(error.message);byId('scan').disabled=pending;}
  finally{refreshing=false;}
}
async function loadReport(){
  if(reportBusy)return;reportBusy=true;byId('report-load').disabled=true;message('报告正在后台准备，其他按钮仍可操作。');
  try{
    await call('view-prepare');
    for(let attempt=0;attempt<30;attempt++){
      await pause(800);const result=JSON.parse(await call('view-status'));
      if(result.status?.state==='error')throw Error(result.status.error||'报告准备失败');
      if(result.status?.state==='ready'&&result.summary){renderSummary(result.summary);message('报告已分页加载。');return;}
    }
    message('报告仍在后台准备，可继续操作，稍后再点「加载报告」。');
  }catch(error){message(error.message);}
  finally{reportBusy=false;byId('report-load').disabled=false;}
}
async function refreshModuleInfo(){
  try{
    const raw=JSON.parse(await call('info')),info=installedInfo(atob(raw.installedProp||''),atob(raw.pendingProp||''));
    byId('module-version').textContent=info.status==='ok'?`已安装 ${info.installedVersion}`:'安装版本不可读';
    byId('update-status').textContent=(info.rebootRequired?`待生效 ${info.pendingVersion}，请按管理器提示重启。 `:'')+(info.updateConfigured?'已配置云更新，可点击检查。':'未配置云更新地址，请从下载页覆盖安装新版。');
    byId('update-endpoint').textContent=info.updateJson||'未配置更新地址';
  }catch(error){byId('module-version').textContent='版本读取失败';byId('update-status').textContent=error.message;}
}
async function checkCloudUpdate(){
  if(checkingCloudUpdate)return;checkingCloudUpdate=true;byId('update-check').disabled=true;byId('update-status').textContent='正在后台检查云端版本，其他功能可继续操作…';
  try{
    await call('update-check');
    for(let attempt=0;attempt<30;attempt++){
      await pause(800);const result=JSON.parse(await call('update-result'));if(result.status==='pending')continue;
      if(result.status==='error')throw Error(result.error||'云端版本读取失败');
      byId('update-status').textContent=result.status==='update-available'?`云端 ${result.version}，本机 ${result.installedVersion}。请在 KernelSU 更新或下载 ZIP 本地安装。`:`本机版本不低于云端 ${result.version}。`;
      if(result.rebootRequired)byId('update-status').textContent+=` 待生效 ${result.pendingVersion}，请重启。`;return;
    }
    throw Error('云更新检查仍在后台，可稍后重试');
  }catch(error){byId('update-status').textContent='云更新检查未完成：'+error.message;}
  finally{checkingCloudUpdate=false;byId('update-check').disabled=false;}
}
function selectedNoteConfig(){
  const selected=byId('note-select').value,note=selected===''?null:cachedNotes[Number(selected)];if(!note)throw Error('请先读取并选择一篇笔记');
  return {ownerId:note.ownerId,noteId:note.noteId,pollSeconds:Number(byId('note-interval').value),likes:byId('note-likes').checked,favorites:byId('note-favorites').checked};
}
function selectedDirectConfig(existing){
  const mode=byId('direct-scope').value,selected=byId('note-select').value;
  let note=selected===''?null:cachedNotes[Number(selected)];
  if(!note&&existing){const anchor=existing.scopeMode==='all'?existing.fixedNoteId:existing.noteId;note={ownerId:existing.ownerId,noteId:anchor};}
  if(!note&&mode==='all'&&cachedNotes.length)note=cachedNotes[0];
  if(!note)throw Error('请先在上方「读取笔记」并选中账号的一篇笔记；全部模式会读取该账号的所有笔记。');
  return {ownerId:note.ownerId,scopeMode:mode,noteId:note.noteId,pollSeconds:Number(byId('direct-interval').value),likes:byId('direct-likes').checked,favorites:byId('direct-favorites').checked};
}
async function loadNotes(){
  if(noteBusy)return;noteBusy=true;byId('note-load').disabled=true;
  try{
    const result=await noteJob('catalog');cachedNotes=result.notes||[];
    const select=byId('note-select'),placeholder=node('option','选择笔记');placeholder.value='';select.replaceChildren(placeholder);
    cachedNotes.forEach((note,index)=>{const option=node('option',note.title+' · '+note.ownerId.slice(-6));option.value=String(index);select.append(option);});
    const config=result.config;if(config){const index=cachedNotes.findIndex(n=>n.ownerId===config.ownerId&&n.noteId===config.noteId);if(index>=0)select.value=String(index);byId('note-interval').value=config.pollSeconds;byId('note-likes').checked=config.likes;byId('note-favorites').checked=config.favorites;}
    const direct=JSON.parse(await directCall('report')).config;
    if(direct){const anchor=direct.scopeMode==='all'?direct.fixedNoteId:direct.noteId,index=cachedNotes.findIndex(n=>n.ownerId===direct.ownerId&&n.noteId===anchor);if(index>=0)select.value=String(index);byId('direct-scope').value=direct.scopeMode==='all'?'all':'fixed';byId('direct-interval').value=direct.pollSeconds||10;byId('direct-likes').checked=direct.likes!==false;byId('direct-favorites').checked=direct.favorites!==false;directConfigDirty=false;}
    noteMessage(cachedNotes.length?'笔记已读取；可选择固定笔记或全部笔记互动识别。':'未找到可解析的作者笔记缓存。');
  }catch(error){noteMessage(error.message);}
  finally{noteBusy=false;await refreshNote();}
}
async function refreshNote(){
  if(!bridge||noteBusy)return;
  try{
    const value=JSON.parse(await noteCall('report'));noteWatching=value.status?.state==='watching'&&Date.now()-(value.status.updatedEpochMs||0)<65000;
    byId('note-watch-state').textContent=noteWatching?'正在采样':'采样已停止';byId('note-load').disabled=noteWatching;
    byId('note-start').disabled=noteWatching||!cachedNotes.length;byId('note-select').disabled=noteWatching||!cachedNotes.length;
    for(const id of ['note-interval','note-likes','note-favorites'])byId(id).disabled=noteWatching;
    const snapshot=value.snapshot;if(snapshot){byId('note-summary').textContent=`${snapshot.title} · 点赞 ${snapshot.likes} · 收藏 ${snapshot.favorites}\n${formatTime(snapshot.observedEpochMs)} · 尚未识别操作用户`;
      byId('note-history').replaceChildren();for(const item of (snapshot.changes||[]).slice(-20).reverse())byId('note-history').append(node('p',`${item.kind==='likes'?'点赞':'收藏'} ${item.before} → ${item.after}`,'help'));
    }
    if(value.status?.error)noteMessage(value.status.error);
  }catch(error){noteMessage(error.message);byId('note-load').disabled=false;}
}
function renderIdentities(value){
  byId('identity-state').textContent=value.status==='ok'?'查找完成':value.status==='partial'?'查找不完整':'暂无结果';
  byId('identity-export').disabled=!bridge||!value.createdEpochMs;const list=byId('identity-list');list.replaceChildren();
  if(!value.createdEpochMs)return;
  const candidates=value.candidates||[];byId('identity-summary').textContent=`笔记 ${value.noteId}\n文件 ${value.filesRead} · 候选 ${candidates.length} · 已验证互动 0`;
  byId('identity-message').textContent='候选结构仍需核对实际来源，尚不具备自动私信能力。';
  for(const item of candidates){const row=node('div',`${item.kind==='like'?'点赞':'收藏'}候选：${item.actorId}`,'change');row.append(node('small',`${item.sourcePath} · ${item.jsonPath}`));list.append(row);}
  const account=value.knownAccount;if(account?.requestedRedId){list.append(node('p',`${account.requestedRedId} · ${account.lookupStatus}`,'help'));for(const mapping of account.mappings||[])list.append(node('p',`账号内部 ID 候选：${mapping.internalUserId}`,'help'));list.append(node('p',`关联互动候选 ${account.matchedInteractionCandidateCount||0} 条，尚未验证。`,'help'));}
}
// Register every action before invoking the native bridge or reading saved data.
byId('scan').addEventListener('click',async()=>{if(pending)return;pending=true;byId('scan').disabled=true;try{await call('start');message('扫描已在后台启动，完成后点击「加载报告」。');}catch(error){message(error.message);}finally{pending=false;refresh();}});
byId('cancel').addEventListener('click',async()=>{try{message(await call('cancel'));refresh();}catch(error){message(error.message);}});
byId('export').addEventListener('click',async()=>{try{message('完整报告已导出：'+await call('export'));}catch(error){message(error.message);}});
byId('report-load').addEventListener('click',loadReport);byId('update-check').addEventListener('click',checkCloudUpdate);
byId('note-load').addEventListener('click',loadNotes);
byId('note-select').addEventListener('change',()=>{directConfigDirty=true;});
byId('note-start').addEventListener('click',async()=>{if(noteBusy)return;noteBusy=true;byId('note-start').disabled=true;try{await noteJob('configure',selectedNoteConfig());await noteCall('start');noteMessage('已请求启动采样。');}catch(error){noteMessage(error.message);}finally{noteBusy=false;refreshNote();}});
byId('note-stop').addEventListener('click',async()=>{try{await noteCall('stop');noteMessage('已请求停止采样。');refreshNote();}catch(error){noteMessage(error.message);}});
byId('identity-scan').addEventListener('click',async()=>{if(noteBusy)return;noteBusy=true;byId('identity-scan').disabled=true;try{const config=selectedNoteConfig(),current=JSON.parse(await noteCall('report'));if(current.config?.ownerId!==config.ownerId||current.config?.noteId!==config.noteId)await noteJob('configure',config);renderIdentities(await noteJob('identities',{publicId:byId('identity-known-id').value.trim()}));}catch(error){byId('identity-message').textContent=error.message;}finally{noteBusy=false;byId('identity-scan').disabled=false;refreshNote();}});
byId('identity-export').addEventListener('click',async()=>{try{byId('identity-message').textContent='报告已导出：'+await noteCall('identity-export');}catch(error){byId('identity-message').textContent=error.message;}});
for(const id of ['direct-scope','direct-interval','direct-likes','direct-favorites'])byId(id).addEventListener(id==='direct-interval'?'input':'change',()=>{directConfigDirty=true;if(id==='direct-scope')byId('direct-scope-help').textContent=byId('direct-scope').value==='all'?'全部模式读取所选作者账号下的所有笔记；首次切换会重新建立历史基线。':'固定模式只读取上方选中的那篇笔记。';});
byId('direct-start').addEventListener('click',async()=>{if(directStarting||noteBusy)return;directStarting=true;byId('direct-start').disabled=true;try{
  if(!cachedNotes.length)await loadNotes();
  const config=selectedDirectConfig(JSON.parse(await directCall('report')).config);
  await runFixed(readerConfigCommand(config));directConfigDirty=false;await directCall('start');byId('direct-message').textContent=`已请求启动${config.scopeMode==='all'?'全部笔记':'固定笔记'}模式，首次完整读取建立历史基线；之后每 ${config.pollSeconds} 秒检查。`;
}catch(error){byId('direct-message').textContent=error.message;}finally{directStarting=false;refreshDirect();}});
byId('direct-stop').addEventListener('click',async()=>{try{await directCall('stop');byId('direct-message').textContent='已请求停止自动识别。';}catch(error){byId('direct-message').textContent=error.message;}});
byId('direct-export').addEventListener('click',async()=>{try{byId('direct-message').textContent='互动报告已导出：'+await directCall('export');}catch(error){byId('direct-message').textContent=error.message;}});
byId('lan-start').addEventListener('click',()=>runLan('start'));
byId('lan-stop').addEventListener('click',()=>runLan('stop'));
byId('lan-rotate').addEventListener('click',()=>{if(confirm('重新生成配对密钥会让当前电脑连接失效。继续？'))runLan('rotate');});
for(const id of ['scan','cancel','export','report-load','note-load','note-stop','identity-scan','update-check','direct-start','lan-start','lan-stop','lan-rotate'])byId(id).disabled=!bridge;
window.xhsWebUiReady=true;
if(!bridge){byId('state').textContent='需要在 KernelSU 中打开';byId('phase').textContent='当前页面未连接模块接口。';}
else{
  byId('state').textContent='模块界面已就绪';byId('phase').textContent='可开始扫描、取消后台任务或加载报告。';
  setTimeout(()=>{refresh();refreshModuleInfo();refreshDirect();refreshLan();},100);
  async function poll(){try{if(document.visibilityState!=='hidden'){await refresh();if(noteWatching)await refreshNote();await refreshDirect();await refreshLan();}}finally{setTimeout(poll,5000);}}
  setTimeout(poll,5000);
}
