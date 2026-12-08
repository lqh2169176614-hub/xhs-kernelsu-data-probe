package local.xhs.dataprobe;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.channels.FileLock;
import java.util.UUID;

/** Prepare small display pages in a separate process. The original export stays complete. */
public final class ReportView {
    public static final int DATABASE_PAGE=20,TABLE_PAGE=10,CHANGE_PAGE=25;
    public static void main(String[] args)throws Exception {
        if(args.length!=2||!"--workdir".equals(args[0]))throw new IllegalArgumentException("invalid-view-arguments");
        File state=new File(args[1]).getCanonicalFile();
        if(!state.getPath().equals("/data/adb/modules/xhs_local_data_probe/state"))throw new IllegalArgumentException("invalid-view-workspace");
        try(FileOutputStream stream=new FileOutputStream(new File(state,"report-view.lock"));FileLock lock=stream.getChannel().tryLock()) {
            if(lock==null)return;
            ReportFiles.write(new File(state,"view-status.json"),new JSONObject().put("state","preparing").put("updatedEpochMs",System.currentTimeMillis()));
            try{
                JSONObject report=ReportFiles.read(new File(state,"report.json"));
                if(report==null)throw new IllegalArgumentException("no-readable-report");
                publish(state,report);
                ReportFiles.write(new File(state,"view-status.json"),new JSONObject().put("state","ready").put("updatedEpochMs",System.currentTimeMillis()));
            }catch(Exception error){
                ReportFiles.write(new File(state,"view-status.json"),new JSONObject().put("state","error").put("error",error.getClass().getSimpleName()+": "+error.getMessage()).put("updatedEpochMs",System.currentTimeMillis()));
            }
        }
    }
    public static JSONObject publish(File state,JSONObject report)throws Exception {
        String revision=UUID.randomUUID().toString().replace("-","");File pages=new File(state,"report-views/"+revision);
        if(!pages.mkdirs())throw new IllegalStateException("view-directory-unavailable");
        boolean published=false;
        try {
            JSONArray databases=list(report,"databases"),opaque=list(report,"opaqueCaches");
            JSONObject difference=report.optJSONObject("difference");if(difference==null)difference=new JSONObject();
            JSONArray changes=list(difference,"changes");
            JSONArray previews=new JSONArray();
            for(int index=0;index<databases.length();index++) {
                JSONObject db=databases.getJSONObject(index);JSONArray tables=list(db,"tables");
                previews.put(new JSONObject().put("index",index).put("path",text(db.optString("path"),300))
                    .put("error",text(db.optString("error"),400)).put("tableCount",tables.length()));
                JSONArray tablePreviews=new JSONArray();
                for(int tableIndex=0;tableIndex<tables.length();tableIndex++) {
                    JSONObject source=tables.getJSONObject(tableIndex);JSONArray columns=list(source,"columns"),visible=new JSONArray();
                    for(int column=0;column<Math.min(columns.length(),20);column++)visible.put(text(columns.optString(column),160));
                    JSONObject item=new JSONObject().put("name",text(source.optString("name"),200)).put("candidate",source.optBoolean("candidate"))
                        .put("columns",visible).put("columnCount",columns.length()).put("columnsPreviewOnly",columns.length()>20)
                        .put("rowCheckError",text(source.optString("rowCheckError"),200));
                    if(source.has("rowCount"))item.put("rowCount",source.get("rowCount"));
                    tablePreviews.put(item);
                }
                pages(pages,"tables-"+index,tablePreviews,TABLE_PAGE,revision);
            }
            pages(pages,"databases",previews,DATABASE_PAGE,revision);
            JSONArray cachePreviews=new JSONArray();
            for(int index=0;index<opaque.length();index++){
                JSONObject cache=opaque.getJSONObject(index);
                cachePreviews.put(new JSONObject().put("path",text(cache.optString("path"),300)).put("format",text(cache.optString("format"),100)).put("sizeBytes",cache.optLong("sizeBytes")));
            }
            pages(pages,"opaque",cachePreviews,DATABASE_PAGE,revision);
            JSONArray changePreviews=new JSONArray();
            for(int index=0;index<changes.length();index++){
                JSONObject source=changes.getJSONObject(index);
                JSONObject item=new JSONObject().put("path",text(source.optString("path"),300)).put("table",text(source.optString("table"),200)).put("kind",text(source.optString("kind"),80));
                JSONObject detail=source.optJSONObject("detail");
                if(detail!=null)item.put("detail",new JSONObject().put("before",detail.optLong("before")).put("after",detail.optLong("after")).put("beforeCapped",detail.optBoolean("beforeCapped")).put("afterCapped",detail.optBoolean("afterCapped")));
                changePreviews.put(item);
            }
            pages(pages,"changes",changePreviews,CHANGE_PAGE,revision);
            JSONObject summary=new JSONObject().put("viewRevision",revision).put("viewFormat","xhs-report-view/1");
            for(String field:new String[]{"createdEpochMs","filesExamined","candidateTables","sqliteFiles","finishedEpochMs"})if(report.has(field))summary.put(field,report.get(field));
            for(String field:new String[]{"status","conclusion","error","persistenceError"})summary.put(field,text(report.optString(field),800));
            summary.put("databaseCount",databases.length()).put("opaqueCount",opaque.length()).put("changeCount",changes.length());
            JSONArray notes=list(report,"notes"),visibleNotes=new JSONArray();
            for(int index=0;index<Math.min(notes.length(),10);index++)visibleNotes.put(text(notes.optString(index),300));
            summary.put("notes",visibleNotes).put("notesCount",notes.length());
            JSONObject diff=new JSONObject().put("available",difference.optBoolean("available")).put("count",changes.length()).put("baselineEpochMs",difference.optLong("baselineEpochMs")).put("reason",text(difference.optString("reason"),400));
            summary.put("difference",diff);
            JSONObject inventory=report.optJSONObject("inventory");
            if(inventory!=null){JSONObject out=new JSONObject();for(String key:new String[]{"selectedSourceFiles","queuedSourceFiles","ignoredFiles","unreadablePaths"})out.put(key,inventory.optLong(key));summary.put("inventory",out);}
            JSONObject kernel=report.optJSONObject("kernelEnvironment");
            if(kernel!=null)summary.put("kernelEnvironment",new JSONObject().put("release",text(kernel.optString("release"),200)).put("configNote",text(kernel.optString("configNote"),300)));
            ReportFiles.write(new File(state,"view-summary.json"),summary);published=true;
            File root=pages.getParentFile();File[] previous=root.listFiles();
            if(previous!=null)for(File old:previous)if(old.isDirectory()&&!old.equals(pages)&&old.getName().matches("[a-f0-9]{32}")){
                try{Snapshot.removePrivate(old,root);}catch(Exception ignored){ }
            }
            return summary;
        }finally{if(!published)Snapshot.removePrivate(pages,pages.getParentFile());}
    }
    private static void pages(File directory,String kind,JSONArray items,int size,String revision)throws Exception {
        for(int offset=0;offset<items.length();offset+=size){
            JSONArray page=new JSONArray();for(int index=offset;index<Math.min(offset+size,items.length());index++)page.put(items.get(index));
            ReportFiles.write(new File(directory,kind+"-"+(offset/size)+".json"),new JSONObject().put("items",page).put("total",items.length()).put("page",offset/size).put("hasMore",offset+size<items.length()).put("viewRevision",revision));
        }
    }
    private static JSONArray list(JSONObject object,String key){JSONArray value=object.optJSONArray(key);return value==null?new JSONArray():value;}
    private static String text(String value,int length){return value.length()>length?value.substring(0,length)+"…":value;}
}
