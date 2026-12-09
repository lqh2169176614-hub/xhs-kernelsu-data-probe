export const moduleRoot='/data/adb/modules/xhs_local_data_probe';
export function lanCommand(action){if(!['start','stop','status','rotate'].includes(action))throw Error('Unsupported local Wi-Fi operation');return `/system/bin/sh '${moduleRoot}/lan.sh' ${action}`;}
const allowed=new Set(['start','status','report','cancel','export','info','update-check','update-result','view-prepare','view-status']);
export function operationCommand(action){if(!allowed.has(action))throw Error('Unsupported module operation');return `/system/bin/sh '${moduleRoot}/probe.sh' ${action}`;}
export function reportPageCommand(revision,kind,page,database){
  if(typeof revision!=='string'||!/^[a-f0-9]{32}$/.test(revision)||!['databases','opaque','changes','tables'].includes(kind)||!Number.isSafeInteger(page)||page<0)throw Error('Invalid report page');
  if(kind==='tables'&&(!Number.isSafeInteger(database)||database<0))throw Error('Invalid database index');
  return `/system/bin/sh '${moduleRoot}/probe.sh' view-page ${revision} ${kind==='tables'?'tables-'+database:kind} ${page}`;
}
export function installedInfo(installed,pending=''){
  function props(text){const values={};for(const line of text.split(/\r?\n/)){const equal=line.indexOf('=');if(equal>0)values[line.slice(0,equal).trim()]=line.slice(equal+1).trim();}return values;}
  const current=props(installed),next=props(pending),valid=current.id==='xhs_local_data_probe';
  return {status:valid?'ok':'metadata-unavailable',installedVersion:valid?current.version||'':'',updateConfigured:valid&&/^https:\/\//.test(current.updateJson||''),updateJson:valid?current.updateJson||'':'',rebootRequired:next.id==='xhs_local_data_probe'&&next.versionCode!==current.versionCode,pendingVersion:next.version||''};
}
export function readerCommand(action){
  if(!['start','stop','report','export'].includes(action))throw Error('Unsupported direct-reader operation');
  return `/system/bin/sh '${moduleRoot}/reader.sh' ${action}`;
}
export function readerConfigCommand(config){
  if(!config||!/^[a-f0-9]{24}$/.test(config.ownerId)||!['fixed','all'].includes(config.scopeMode)||
    !/^[a-f0-9]{24}$/.test(config.noteId)||!Number.isInteger(config.pollSeconds)||config.pollSeconds<10||config.pollSeconds>300||
    typeof config.likes!=='boolean'||typeof config.favorites!=='boolean'||(!config.likes&&!config.favorites))throw Error('请检查自动读取范围和采样设置');
  return `/system/bin/sh '${moduleRoot}/reader.sh' configure ${config.ownerId} ${config.scopeMode} ${config.noteId} ${config.pollSeconds} ${config.likes} ${config.favorites}`;
}
function validJobId(id){return typeof id==='string'&&/^[a-z0-9][a-z0-9-]{0,39}$/.test(id);}
export function noteJobStartCommand(action,config,jobId){
  if(!['catalog','configure','identities'].includes(action))throw Error('Unsupported note job');
  if(!validJobId(jobId))throw Error('Invalid note job ID');
  return noteCommand(action,config).replace("notes.sh' "+action,"notes.sh' job-start "+action+' '+jobId);
}
export function noteJobResultCommand(action,jobId){
  if(!['catalog','configure','identities'].includes(action))throw Error('Unsupported note job');
  if(!validJobId(jobId))throw Error('Invalid note job ID');
  return `/system/bin/sh '${moduleRoot}/notes.sh' job-result ${action} ${jobId}`;
}
export function noteCommand(action,config){
  if(!['catalog','report','sample','start','stop','configure','identities','identity-report','identity-export'].includes(action))throw Error('Unsupported note operation');
  const base=`/system/bin/sh '${moduleRoot}/notes.sh' ${action}`;
  if(action==='identities'){
    const publicId=config?.publicId??'';
    if(typeof publicId!=='string'||publicId!==''&&!/^[A-Za-z0-9][A-Za-z0-9_-]{0,31}$/.test(publicId))throw Error('请输入有效的小红书号：字母、数字、下划线或短横线，最多 32 位');
    return publicId?`${base} '${publicId}'`:base;
  }
  if(action!=='configure')return base;
  if(!config||!['ownerId','noteId'].every(k=>/^[a-f0-9]{24}$/.test(config[k]))||!Number.isInteger(config.pollSeconds)||config.pollSeconds<10||config.pollSeconds>300||typeof config.likes!=='boolean'||typeof config.favorites!=='boolean'||(!config.likes&&!config.favorites))throw Error('请检查所选笔记和采样设置');
  return `${base} ${config.ownerId} ${config.noteId} ${config.pollSeconds} ${config.likes} ${config.favorites}`;
}
export function normalizeState(value){
  const names={idle:'准备就绪',running:'正在扫描',ok:'扫描完成',partial:'扫描不完整',cancelled:'已取消',error:'扫描失败',interrupted:'上次进程已结束'};
  const phases={collect:'检查文件范围',snapshot:'创建私有快照',schema:'读取快照结构与汇总计数',starting:'启动诊断引擎',finished:'本次进程已结束',ready:'等待开始',stopped:'已停止'};
  return {name:names[value?.state]||'状态未知',phase:phases[value?.phase]||value?.phase||'',running:value?.state==='running',error:value?.error||''};
}
export function formatTime(epoch){if(!Number.isFinite(epoch)||epoch<=0)return '未知时间';return new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',second:'2-digit',hour12:false}).format(new Date(epoch));}
export const changeNames={'database-added':'新增数据库','database-removed':'数据库不再出现','table-added':'新增表','table-removed':'表不再出现','columns-changed':'字段结构变化','candidate-count-changed':'候选表汇总计数变化','file-metadata-changed':'缓存文件元数据变化','opaque-cache-added':'发现未解码缓存','opaque-cache-metadata-changed':'未解码缓存元数据变化','opaque-cache-removed':'未解码缓存不再出现'};
