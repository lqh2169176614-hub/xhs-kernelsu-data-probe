globalThis.Java=bridge;
rpc.exports.init=function(stage,parameters){
  const config=parameters;
  const mode=config.scopeMode||'fixed';
  if(!XhsDirectCore.validId(config.ownerId)||!(mode==='fixed'&&XhsDirectCore.validId(config.noteId)||mode==='all'&&config.noteId==='*'))throw Error('invalid-reader-configuration');
  const configuredInterval=Number(config.pollSeconds);if(!Number.isInteger(configuredInterval)||configuredInterval<10||configuredInterval>300)throw Error('invalid-reader-interval');
  const interval=Math.max(10,configuredInterval);
  let busy=false;const profiles=new Map();
  function output(value){console.log('XHS_DIRECT_JSON:'+JSON.stringify({ownerId:config.ownerId,noteId:config.noteId,scopeMode:mode,observedEpochMs:Date.now(),...value}));}
  function field(object,name){
    if(object===null)return null;
    let type=object.getClass();
    while(type!==null){try{const property=type.getDeclaredField(name);property.setAccessible(true);const value=property.get(object);return value===null?null:String(value);}catch(error){type=type.getSuperclass();}}
    return null;
  }
  function poll(){
    if(busy)return;busy=true;
    Java.perform(function(){
      try{
        const app=Java.use('android.app.ActivityThread').currentApplication();
        const installed=app.getPackageManager().getPackageInfo(app.getPackageName(),0);
        if(String(installed.versionName.value)!=='9.57.0')throw Error('unsupported-xhs-version; tested version is 9.57.0');
        const Factory=Java.use('m0b.c'),Message=Java.use('com.xingin.im.ui.message.msgcenter.service.MsgCenterServices');
        const factory=Java.cast(Factory.class.getDeclaredField('a').get(null),Factory);
        const service=Java.cast(factory.b(Message.class),Message),Unit=Java.use('java.util.concurrent.TimeUnit').SECONDS.value;
        const Root=Java.use('com.xingin.im.ui.message.msgcenter.model.MsgCenterRootModel'),Row=Java.use('com.xingin.entities.msgcenter.MsgCenterDataBean');
        const UserService=Java.use('com.xingin.matrix.profile.services.UserServices');
        const userService=Java.cast(factory.b(UserService.class),UserService);
        const records=[],seenRecords=new Set(),seenCursors=new Set(),seenNoteIds=new Set();let cursor='',complete=false,pagesScanned=0,rowsScanned=0;
        // Page through the account's actual interaction records; never synthesize an actor from a count.
        while(true){
          if(seenCursors.has(cursor))break;seenCursors.add(cursor);
          const response=Java.cast(service.loadCollectData(cursor,20).timeout(15,Unit).blockingFirst(),Root);
          const list=response.getMessages();if(list===null||list.size()===0){complete=true;break;}
          pagesScanned++;rowsScanned+=list.size();
          for(let index=0;index<list.size();index++){
            const row=Java.cast(list.get(index),Row),noteId=field(row.getBackgroundInfo(),'id');
            if(XhsDirectCore.validId(noteId))seenNoteIds.add(noteId);
            if(mode==='fixed'&&noteId!==config.noteId)continue;
            const actorId=field(row.getUserInfo(),'userId'),title=String(row.getTitleInfo().a());
            if(!XhsDirectCore.validId(actorId)||!XhsDirectCore.action(row.getType(),title))continue;
            let redId=null,nickname=field(row.getUserInfo(),'nickname')||'';
            try{
              const cached=profiles.get(actorId);
              if(cached&&Date.now()-cached.when<3600000){redId=cached.redId;nickname=cached.nickname;}
              else{
                const params=Java.use('java.util.HashMap').$new();params.put('target_user_id',actorId);params.put('user_id',actorId);
                const profile=userService.getUserInfo(params).timeout(15,Unit).blockingFirst();
                if(field(profile,'userid')===actorId){redId=field(profile,'redId');nickname=field(profile,'nickname')||nickname;profiles.set(actorId,{redId,nickname,when:Date.now()});}
              }
            }catch(error){/* Keep the real event even when its public profile cannot be resolved. */}
            const record=XhsDirectCore.normalize({eventId:String(row.getId()),eventType:row.getType(),title,timestamp:String(row.getTimestamp()),noteId,actorId,redId,nickname},config);
            if(record&&!seenRecords.has(record.eventId)){seenRecords.add(record.eventId);records.push(record);}
          }
          if(list.size()<20){complete=true;break;}
          cursor=String(Java.cast(list.get(list.size()-1),Row).getId());
          if(!cursor)break;
        }
        output({status:complete?'ok':'partial',complete,records,pagesScanned,rowsScanned,notesScanned:seenNoteIds.size,networkUsed:true,screenRecognition:false,sendingReady:false});
      }catch(error){output({status:'error',complete:false,error:String(error).slice(0,500),records:[],sendingReady:false});}
      finally{busy=false;}
    });
  }
  output({status:'attached',complete:false,records:[],sendingReady:false});
  poll();setInterval(poll,interval*1000);
};
