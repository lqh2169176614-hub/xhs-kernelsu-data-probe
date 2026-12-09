(function(scope){
  'use strict';
  function validId(value){return typeof value==='string'&&/^[a-f0-9]{24}$/.test(value);}
  function action(type,title){
    if(type===6&&title==='赞了你的笔记')return 'like';
    if(title==='收藏了你的笔记')return 'favorite';
    return null;
  }
  function normalize(raw,config){
    const mode=config.scopeMode||'fixed';
    if(!raw||!validId(raw.actorId)||!validId(raw.noteId)||!(mode==='all'||raw.noteId===config.noteId)||raw.actorId===config.ownerId)return null;
    const kind=action(raw.eventType,raw.title);if(!kind)return null;
    if(typeof raw.eventId!=='string'||!/^\d{1,24}$/.test(raw.eventId)||!/^\d{1,16}$/.test(String(raw.timestamp)))return null;
    const seconds=Number(raw.timestamp);if(!Number.isSafeInteger(seconds)||seconds<=0)return null;
    const redId=typeof raw.redId==='string'&&/^[A-Za-z0-9][A-Za-z0-9_-]{0,31}$/.test(raw.redId)?raw.redId:null;
    const nickname=typeof raw.nickname==='string'?raw.nickname.slice(0,100):'';
    return {eventId:raw.eventId,kind,noteId:raw.noteId,scopeMode:mode,actorId:raw.actorId,redId,nickname,eventEpochMs:seconds*1000,
      identityResolved:redId!==null,source:'xhs-9.57-in-process-interaction-service',sendingReady:false};
  }
  scope.XhsDirectCore={validId,action,normalize};
})(globalThis);
