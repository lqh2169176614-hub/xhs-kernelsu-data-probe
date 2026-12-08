package local.xhs.dataprobe;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;

/** Explicitly started, on-device polling of one selected author's public-post cache. */
public final class NoteMonitor {
    private static final String STATE="/data/adb/modules/xhs_local_data_probe/state";
    private static final File DIRECTORY=new File("/data/user/0/com.xingin.xhs/cache/profile/public_posts");
    private final File state;
    public NoteMonitor(File directory)throws Exception {
        state=directory.getCanonicalFile();
        if(!STATE.equals(state.getPath()))throw new IOException("invalid-monitor-workspace");
        if(!state.mkdirs()&&!state.isDirectory())throw new IOException("monitor-state-unavailable");
    }
    public static void main(String[] args) {
        try {
            if(args.length<3||!"--workdir".equals(args[0]))throw new IOException("invalid-monitor-arguments");
            NoteMonitor monitor=new NoteMonitor(new File(args[1]));String operation=args[2];
            switch(operation) {
                case "catalog":System.out.println(monitor.catalog());break;
                case "configure":
                    if(args.length!=8)throw new IOException("invalid-config-arguments");
                    System.out.println(monitor.configure(args[3],args[4],args[5],args[6],args[7]));break;
                case "sample":System.out.println(monitor.sample());break;
                case "report":System.out.println(monitor.current());break;
                case "identities":
                    if(args.length<3||args.length>4)throw new IOException("invalid-identity-arguments");
                    System.out.println(monitor.identities(args.length==4?args[3]:""));break;
                case "identity-report":System.out.println(monitor.identityReport());break;
                case "watch":monitor.watch();break;
                default:throw new IOException("unsupported-monitor-operation");
            }
        }catch(Exception error){System.err.println(error.getClass().getSimpleName()+": "+error.getMessage());System.exit(1);}
    }
    private File file(String name){return new File(state,name);}
    private JSONObject identityReport()throws Exception {
        JSONObject value=ReportFiles.read(file("identity-candidates.json"));
        return value==null?new JSONObject().put("status","not-scanned").put("sendingReady",false):value;
    }
    private JSONObject identities(String publicId)throws Exception {
        if(!publicId.isEmpty()&&!KnownAccountLookup.validPublicId(publicId))throw new IOException("invalid-public-account-id");
        JSONObject config=ReportFiles.read(file("note-config.json"));if(config==null)throw new IOException("choose-note-first");
        String owner=config.optString("ownerId"),note=config.optString("noteId");
        if(!NoteCache.validId(owner)||!NoteCache.validId(note))throw new IOException("invalid-saved-note-config");
        selected(owner,note);
        try(java.io.FileOutputStream stream=new java.io.FileOutputStream(file("identity-scan.lock"));
            java.nio.channels.FileLock lock=stream.getChannel().tryLock()) {
            if(lock==null)throw new IOException("identity-scan-already-running");
            JSONObject value=new InteractionCacheProbe(owner,note,publicId).scan(new File("/data/user/0/com.xingin.xhs/cache"));
            ReportFiles.write(file("identity-candidates.json"),value);return value;
        }
    }
    private JSONObject current()throws Exception {
        JSONObject status=ReportFiles.read(file("watch-status.json")),config=ReportFiles.read(file("note-config.json")),snapshot=ReportFiles.read(file("note-counter-state.json"));
        if(status==null)status=new JSONObject().put("state","idle");
        return new JSONObject().put("status",status).put("config",config==null?JSONObject.NULL:config)
            .put("snapshot",snapshot==null?JSONObject.NULL:snapshot).put("sendingReady",false);
    }
    public JSONObject catalog()throws Exception {
        JSONArray notes=new JSONArray(),errors=new JSONArray();File[] entries=DIRECTORY.listFiles();
        if(entries!=null)for(File entry:entries) {
            if(!NoteCache.validId(entry.getName()))continue;
            try{JSONObject cache=NoteCache.read(entry,DIRECTORY);JSONArray list=cache.getJSONArray("notes");
                for(int index=0;index<list.length();index++)notes.put(list.getJSONObject(index));
            }catch(Exception error){errors.put(new JSONObject().put("ownerId",entry.getName()).put("error",error.getMessage()));}
            if(notes.length()>200)throw new IOException("too-many-cached-posts");
        }
        JSONObject config=ReportFiles.read(file("note-config.json"));
        return new JSONObject().put("notes",notes).put("errors",errors).put("config",config==null?JSONObject.NULL:config)
            .put("sendingReady",false).put("reason","cache-counts-do-not-identify-liker-or-collector");
    }
    public JSONObject configure(String owner,String note,String seconds,String likes,String favorites)throws Exception {
        if(!NoteCache.validId(owner)||!NoteCache.validId(note)||!seconds.matches("[0-9]{1,3}")||
            !likes.matches("true|false")||!favorites.matches("true|false"))throw new IOException("invalid-note-config");
        int interval=Integer.parseInt(seconds);if(interval<10||interval>300)throw new IOException("interval-must-be-10-to-300");
        if("false".equals(likes)&&"false".equals(favorites))throw new IOException("choose-at-least-one-counter");
        JSONObject direct=ReportFiles.read(file("direct-worker.json")),existing=ReportFiles.read(file("note-config.json"));
        if(direct!=null&&"running".equals(direct.optString("state"))&&System.currentTimeMillis()-direct.optLong("updatedEpochMs")<15000&&existing!=null&&
            (!owner.equals(existing.optString("ownerId"))||!note.equals(existing.optString("noteId"))))throw new IOException("stop-direct-reader-before-changing-note");
        if(!file("watch-stop").exists()){
            JSONObject active=ReportFiles.read(file("watch-status.json"));
            if(active!=null&&"watching".equals(active.optString("state"))&&System.currentTimeMillis()-active.optLong("updatedEpochMs")<65000)throw new IOException("stop-watcher-before-configuring");
        }
        JSONObject cached=selected(owner,note);
        if(NoteCache.counter(cached.opt("likes"))==JSONObject.NULL||NoteCache.counter(cached.opt("favorites"))==JSONObject.NULL)throw new IOException("cache-does-not-have-verified-counters");
        JSONObject config=new JSONObject().put("ownerId",owner).put("noteId",note).put("pollSeconds",interval)
            .put("likes",Boolean.parseBoolean(likes)).put("favorites",Boolean.parseBoolean(favorites)).put("configuredEpochMs",System.currentTimeMillis());
        ReportFiles.write(file("note-config.json"),config);return config;
    }
    private JSONObject selected(String owner,String id)throws Exception {
        JSONObject cache=NoteCache.read(new File(DIRECTORY,owner),DIRECTORY);JSONArray notes=cache.getJSONArray("notes");
        for(int index=0;index<notes.length();index++){JSONObject note=notes.getJSONObject(index);if(id.equals(note.getString("noteId"))){note.put("cacheModifiedMs",cache.getLong("cacheModifiedMs"));return note;}}
        throw new IOException("selected-note-not-in-author-cache");
    }
    public JSONObject sample()throws Exception {
        JSONObject config=ReportFiles.read(file("note-config.json"));if(config==null)throw new IOException("choose-note-first");
        String owner=config.optString("ownerId"),noteId=config.optString("noteId");if(!NoteCache.validId(owner)||!NoteCache.validId(noteId))throw new IOException("invalid-saved-note-config");
        JSONObject note=selected(owner,noteId),before=ReportFiles.read(file("note-counter-state.json"));
        JSONObject next=NoteCounterTracker.advance(before,note,config,System.currentTimeMillis());next.put("cacheModifiedMs",note.getLong("cacheModifiedMs"));
        ReportFiles.write(file("note-counter-state.json"),next);return next;
    }
    private void watch()throws Exception {
        JSONObject config=ReportFiles.read(file("note-config.json"));if(config==null)throw new IOException("choose-note-first");
        int interval=config.optInt("pollSeconds",30);if(interval<10||interval>300)throw new IOException("invalid-watch-interval");
        String end="stopped",error="";long started=System.currentTimeMillis();
        try {
            while(!file("watch-stop").exists()) {
                sample();writeStatus("watching","",started);
                for(int tick=0;tick<interval;tick++){if(file("watch-stop").exists())break;Thread.sleep(1000);if(tick%15==14)writeStatus("watching","",started);}
            }
        }catch(Exception failed){end="error";error=failed.getMessage();}
        finally{writeStatus(end,error,started);}
    }
    private void writeStatus(String value,String error,long started)throws Exception {
        ReportFiles.write(file("watch-status.json"),new JSONObject().put("state",value).put("error",error)
            .put("startedEpochMs",started).put("updatedEpochMs",System.currentTimeMillis()).put("sendingReady",false));
    }
}
