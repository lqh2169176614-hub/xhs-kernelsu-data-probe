import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';

const root=new URL('../webroot/',import.meta.url),PENDING=Symbol('pending');
const html=fs.readFileSync(new URL('index.html',root),'utf8');
const flush=()=>new Promise(resolve=>setImmediate(resolve));
async function setup(handler){
  const elements=new Map(),commands=[],timers=new Map();let timerId=0,now=0,created=0,context;
  class Element{
    constructor(){created++;this.value='';this.textContent='';this.children=[];this.listeners={};this.disabled=true;this.checked=true;this.open=false;}
    append(...items){this.children.push(...items);}replaceChildren(...items){this.children=[...items];}
    addEventListener(event,listener){this.listeners[event]=listener;}
  }
  for(const match of html.matchAll(/id="([^"]+)"/g))elements.set(match[1],new Element());
  elements.get('note-interval').value='30';
  elements.get('direct-interval').value='10';elements.get('direct-scope').value='fixed';
  const installedProp=Buffer.from('id=xhs_local_data_probe\nversion=v0.5.1\nversionCode=5001\nupdateJson=https://github.com/lqh2169176614-hub/xhs-kernelsu-data-probe/releases/latest/download/update.json\n').toString('base64');
  function defaultResult(command){
    if(command.endsWith(' info'))return {installedProp,pendingProp:''};
    if(command.endsWith(' status'))return {state:'idle'};
    if(command.includes('/notes.sh')&&command.endsWith(' report'))return {status:{state:'idle'},config:null};
    return {};
  }
  context=vm.createContext({
    document:{visibilityState:'visible',getElementById:id=>{assert(elements.has(id),'missing HTML element '+id);return elements.get(id);},createElement:()=>new Element()},
    atob:value=>Buffer.from(value,'base64').toString('binary'),
    setTimeout:(callback,ms=0)=>{const id=++timerId;timers.set(id,{callback,time:now+ms});return id;},clearTimeout:id=>timers.delete(id),
    ksu:{exec(command,options,callback){
      commands.push(command);let result=handler?.(command);if(result===undefined)result=defaultResult(command);if(result===PENDING)return;
      queueMicrotask(()=>context[callback]?.(0,typeof result==='string'?result:JSON.stringify(result),''));
    }}
  });
  context.window=context;
  const modules=new Map();
  function module(name){if(!modules.has(name))modules.set(name,new vm.SourceTextModule(fs.readFileSync(new URL(name,root),'utf8'),{context}));return modules.get(name);}
  const app=module('app.js');await app.link(specifier=>module(specifier.replace('./','')));
  let timeout;try{await Promise.race([app.evaluate(),new Promise((_,reject)=>timeout=setTimeout(()=>reject(Error('UI initialization waited for a native command')),1000))]);}finally{clearTimeout(timeout);}
  async function advance(ms){
    const target=now+ms;let iterations=0;
    while(true){await flush();let next=null;for(const [id,timer] of timers)if(timer.time<=target&&(!next||timer.time<next.timer.time))next={id,timer};
      if(!next)break;if(++iterations>10000)throw Error('timer loop did not yield');timers.delete(next.id);now=next.timer.time;next.timer.callback();
    }
    now=target;await flush();
  }
  return {elements,commands,advance,created:()=>created};
}

test('opening the page binds all controls before a native callback and survives a stalled connection',async()=>{
  const ui=await setup(command=>command.endsWith(' status')||command.endsWith(' info')?PENDING:undefined);
  for(const id of ['scan','cancel','export','report-load','note-load','note-start','note-stop','identity-scan','identity-export','update-check','lan-start','lan-stop','lan-rotate','direct-start','direct-stop'])assert.equal(typeof ui.elements.get(id).listeners.click,'function',id);
  assert.equal(typeof ui.elements.get('direct-scope').listeners.change,'function','reader scope selector is interactive');
  assert.equal(ui.commands.length,0,'initial paint does not invoke native commands');
  assert.equal(ui.elements.get('cancel').disabled,false);assert.equal(ui.elements.get('note-load').disabled,false);
  await ui.advance(100);assert.equal(ui.commands.length,4);
  await ui.elements.get('cancel').listeners.click();assert(ui.commands.some(command=>command.endsWith(' cancel')));
  await ui.advance(8000);assert.equal(ui.elements.get('scan').disabled,false);assert.equal(ui.elements.get('cancel').disabled,false);
  assert(!ui.elements.get('state').textContent.includes('正在连接'));
});

test('startup and repeated status polling never read a complete report, note catalog or network result',async()=>{
  const ui=await setup(command=>{assert(!command.endsWith("/probe.sh' report"));assert(!command.includes(' catalog'));assert(!command.includes('update-check'));return undefined;});
  await ui.advance(16000);
  assert(ui.commands.length>=3);assert(ui.commands.every(command=>command.endsWith(' status')||command.endsWith(' info')||command.endsWith("/reader.sh' report")||command.endsWith("/lan.sh' status")));
  assert.equal(ui.elements.get('module-version').textContent,'已安装 v0.5.1');
});

test('large reports are explicitly prepared and rendered by pages, with tables loaded only on expansion',async()=>{
  const revision='a'.repeat(32);
  const ui=await setup(command=>{
    assert(!command.endsWith("/probe.sh' report"),'the full report must never cross the bridge');
    if(command.endsWith(' view-prepare'))return {requested:true};
    if(command.endsWith(' view-status'))return {status:{state:'ready'},summary:{viewRevision:revision,createdEpochMs:1000,status:'ok',filesExamined:100000,databaseCount:100000,opaqueCount:0,changeCount:0,difference:{available:false}}};
    if(command.includes(' view-page ')){
      const parts=command.split(' '),kind=parts.at(-2),page=Number(parts.at(-1));
      if(kind==='databases')return {items:Array.from({length:20},(_,index)=>({index:page*20+index,path:`db-${page*20+index}`,tableCount:10000})),total:100000,hasMore:true};
      return {items:Array.from({length:10},(_,index)=>({name:`table-${index}`,columns:['id'],rowCount:100000})),total:10000,hasMore:true};
    }
    return undefined;
  });
  await ui.advance(100);const loading=ui.elements.get('report-load').listeners.click();await ui.advance(1000);await loading;await flush();
  const rows=ui.elements.get('databases').children[0];assert.equal(rows.children.length,20);assert.equal(ui.elements.get('files').textContent,100000);
  assert(!ui.commands.some(command=>command.includes(' tables-')),'closed database details do not load table rows');
  rows.children[0].open=true;rows.children[0].listeners.toggle();await flush();await flush();
  assert(ui.commands.some(command=>command.includes(' tables-0 0')));
  assert(ui.created()<300,'DOM size is bounded by the visible pages, not total report size');
  await ui.elements.get('databases').children[1].children[2].listeners.click();await flush();
  assert.equal(ui.elements.get('databases').children[0].children.length,20,'next page replaces previous nodes');
});

test('note selection/configuration use background jobs while scan cancellation remains usable',async()=>{
  let catalogReady=false;const config={ownerId:'a'.repeat(24),noteId:'b'.repeat(24),pollSeconds:30,likes:true,favorites:true};
  const ui=await setup(command=>{
    if(command.includes(' job-start '))return {requested:true};
    if(command.includes(' job-result catalog'))return catalogReady?{state:'done',result:{notes:[{...config,title:'test note'}],config}}:{state:'pending'};
    if(command.includes(' job-result configure'))return {state:'done',result:config};
    if(command.includes('/notes.sh')&&command.endsWith(' report'))return {status:{state:'idle'},config};
    assert(!command.includes("/notes.sh' catalog")&&!command.includes("/notes.sh' configure"),'slow note operations must not directly wait in the native bridge');
    return undefined;
  });
  const loading=ui.elements.get('note-load').listeners.click();await ui.advance(500);
  await ui.elements.get('cancel').listeners.click();assert(ui.commands.some(command=>command.endsWith(' cancel')));
  catalogReady=true;await ui.advance(1000);await loading;assert.equal(ui.elements.get('note-select').disabled,false);
  const starting=ui.elements.get('note-start').listeners.click();await ui.advance(1000);await starting;
  assert(ui.commands.some(command=>command.includes(' job-start configure ')));assert(ui.commands.some(command=>command.endsWith("/notes.sh' start")));
});

test('a slow cloud check stays in a worker and cannot disable other page controls',async()=>{
  const ui=await setup(command=>command.endsWith(' update-result')?{status:'pending'}:undefined);
  const update=ui.elements.get('update-check').listeners.click();await ui.advance(1000);
  assert.equal(ui.elements.get('cancel').disabled,false);await ui.elements.get('cancel').listeners.click();
  await ui.advance(25000);await update;assert.equal(ui.elements.get('update-check').disabled,false);
  assert(ui.elements.get('update-status').textContent.includes('未完成'));assert(ui.commands.some(command=>command.endsWith(' cancel')));
});
test('a script loading failure replaces the connecting screen and permits emergency cancellation',()=>{
  const elements=new Map(['state','phase','message','cancel'].map(id=>[id,{textContent:'正在连接 KernelSU',disabled:true}]));
  let fallback,command,context;
  context=vm.createContext({document:{getElementById:id=>elements.get(id)},Date,ksu:{exec(value,options,callback){command=value;context[callback](0,'','');}}});
  context.window=context;context.addEventListener=()=>{};context.setTimeout=callback=>{fallback=callback;};
  new vm.Script(fs.readFileSync(new URL('boot.js',root),'utf8')).runInContext(context);fallback();
  assert.equal(elements.get('state').textContent,'界面脚本未完成加载');assert.equal(elements.get('cancel').disabled,false);
  elements.get('cancel').onclick();assert(command.endsWith(' cancel'));assert(elements.get('message').textContent.includes('已请求取消'));
});
test('automatic identity view renders directly returned public ID and nickname without manual lookup',async()=>{
  const ui=await setup(command=>command.endsWith("/reader.sh' report")?{worker:{state:'running',updatedEpochMs:Date.now()},snapshot:{baselineEstablished:true,latestEventCount:1,newEventCount:0,updatedEpochMs:Date.now(),events:[{redId:'12345678901',nickname:'Data user',actorId:'c'.repeat(24),kind:'like',isNew:false,eventEpochMs:1000}]}}:undefined);
  await ui.advance(100);assert.equal(ui.elements.get('direct-start').disabled,true);assert.equal(ui.elements.get('direct-stop').disabled,false);
  const row=ui.elements.get('direct-events').children[0];assert(row.textContent.includes('12345678901'));assert(row.textContent.includes('Data user'));
  assert(row.children[0].textContent.includes('历史基线'));assert.equal(ui.elements.get('identity-known-id').value,'');
  assert(!ui.commands.some(command=>command.includes(' job-start identities')));
});
test('all-post mode writes an all-scope reader config and keeps the account anchor note',async()=>{
  const config={ownerId:'a'.repeat(24),noteId:'b'.repeat(24),scopeMode:'all',pollSeconds:10,likes:true,favorites:true};
  const ui=await setup(command=>{
    if(command.includes(' job-start catalog '))return {requested:true};
    if(command.includes(' job-result catalog '))return {state:'done',result:{notes:[{ownerId:config.ownerId,noteId:config.noteId,title:'account anchor'}],config:null}};
    if(command.endsWith("/reader.sh' report"))return {worker:{state:'idle'},config:null,snapshot:null};
    if(command.includes("/reader.sh' configure "))return JSON.stringify(config);
    if(command.endsWith("/reader.sh' start"))return 'Automatic reader requested.';
    return undefined;
  });
  ui.elements.get('direct-scope').value='all';
  const starting=ui.elements.get('direct-start').listeners.click();await ui.advance(2000);await starting;
  assert(ui.commands.some(command=>command.includes("reader.sh' configure "+config.ownerId+' all '+config.noteId+' 10 true true')));
  assert(ui.commands.some(command=>command.endsWith("/reader.sh' start")));
  assert.match(ui.elements.get('direct-message').textContent,/全部笔记模式/);
});
