package local.xhs.dataprobe;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.LinkedHashMap;
import java.util.Map;

/** Compare metadata and aggregate counts; differences are not interpreted as user events. */
public final class ReportDiff {
    public static JSONObject compare(JSONObject previous,JSONObject current) throws Exception {
        JSONObject result=new JSONObject();
        if(previous==null || !"ok".equals(previous.optString("status")) || !"xhs-schema-probe/2".equals(previous.optString("format")) ||
           !previous.optString("sourceId").equals(current.optString("sourceId"))) {
            result.put("available",false);result.put("reason","首次有效扫描建立基线，下一次扫描后显示变化");return result;
        }
        if(!previous.optString("scopeRevision").equals(current.optString("scopeRevision"))) {
            result.put("available",false);result.put("reason","扫描范围已更新，本次完整扫描重新建立基线");return result;
        }
        result.put("available",true);result.put("baselineEpochMs",previous.optLong("createdEpochMs"));
        result.put("complete", "ok".equals(current.optString("status")));
        JSONArray changes=new JSONArray();
        Map<String,JSONObject> old=databaseMap(previous),next=databaseMap(current);
        for(Map.Entry<String,JSONObject> entry:next.entrySet()) {
            String path=entry.getKey();JSONObject db=entry.getValue(),before=old.get(path);
            if(before==null) {changes.put(change(path,"database-added",null,null));continue;}
            if(db.has("error")) continue;
            JSONObject a=before.optJSONObject("sourceMetadata"),b=db.optJSONObject("sourceMetadata");
            if(a!=null && b!=null && (!same(a,b,"sizeBytes")||!same(a,b,"modifiedMs")||!same(a,b,"walSizeBytes")||
                !same(a,b,"walModifiedMs")||!same(a,b,"changeCounter"))) changes.put(change(path,"file-metadata-changed",null,null));
            Map<String,JSONObject> ot=tableMap(before),nt=tableMap(db);
            for(Map.Entry<String,JSONObject> table:nt.entrySet()) {
                JSONObject was=ot.get(table.getKey()),is=table.getValue();String name=table.getKey();
                if(was==null) {changes.put(change(path,"table-added",name,null));continue;}
                if(!String.valueOf(was.optJSONArray("columns")).equals(String.valueOf(is.optJSONArray("columns")))) changes.put(change(path,"columns-changed",name,null));
                if(is.has("rowCount")&&was.has("rowCount")&&(!same(was,is,"rowCount")||!same(was,is,"rowCountCapped"))) {
                    JSONObject detail=new JSONObject();detail.put("before",was.optLong("rowCount"));detail.put("after",is.optLong("rowCount"));
                    detail.put("beforeCapped",was.optBoolean("rowCountCapped"));detail.put("afterCapped",is.optBoolean("rowCountCapped"));
                    changes.put(change(path,"candidate-count-changed",name,detail));
                }
            }
            if("ok".equals(current.optString("status")))for(String name:ot.keySet())if(!nt.containsKey(name))changes.put(change(path,"table-removed",name,null));
        }
        if("ok".equals(current.optString("status")))for(String path:old.keySet())if(!next.containsKey(path))changes.put(change(path,"database-removed",null,null));
        Map<String,JSONObject> oldCaches=cacheMap(previous),nextCaches=cacheMap(current);
        for(Map.Entry<String,JSONObject> cache:nextCaches.entrySet()) {
            JSONObject before=oldCaches.get(cache.getKey()),after=cache.getValue();
            if(before==null)changes.put(change(cache.getKey(),"opaque-cache-added",null,null));
            else if(!same(before,after,"sizeBytes")||!same(before,after,"modifiedMs")||!same(before,after,"walSizeBytes")||!same(before,after,"walModifiedMs"))changes.put(change(cache.getKey(),"opaque-cache-metadata-changed",null,null));
        }
        if("ok".equals(current.optString("status")))for(String path:oldCaches.keySet())if(!nextCaches.containsKey(path))changes.put(change(path,"opaque-cache-removed",null,null));
        result.put("changes",changes);result.put("count",changes.length());
        result.put("interpretation","仅为本地缓存结构、文件元数据或计数变化，不代表已识别新增点赞或收藏");return result;
    }
    private static boolean same(JSONObject a,JSONObject b,String key){return String.valueOf(a.opt(key)).equals(String.valueOf(b.opt(key)));}
    private static JSONObject change(String path,String kind,String table,JSONObject detail)throws Exception{
        JSONObject r=new JSONObject();r.put("path",path);r.put("kind",kind);if(table!=null)r.put("table",table);if(detail!=null)r.put("detail",detail);return r;
    }
    private static Map<String,JSONObject> databaseMap(JSONObject report){
        Map<String,JSONObject> map=new LinkedHashMap<>();JSONArray list=report.optJSONArray("databases");
        if(list!=null)for(int i=0;i<list.length();i++){JSONObject item=list.optJSONObject(i);if(item!=null)map.put(item.optString("path"),item);}return map;
    }
    private static Map<String,JSONObject> tableMap(JSONObject db){
        Map<String,JSONObject> map=new LinkedHashMap<>();JSONArray list=db.optJSONArray("tables");
        if(list!=null)for(int i=0;i<list.length();i++){JSONObject item=list.optJSONObject(i);if(item!=null)map.put(item.optString("name"),item);}return map;
    }
    private static Map<String,JSONObject> cacheMap(JSONObject report){
        Map<String,JSONObject> map=new LinkedHashMap<>();JSONArray list=report.optJSONArray("opaqueCaches");
        if(list!=null)for(int i=0;i<list.length();i++){JSONObject item=list.optJSONObject(i);if(item!=null)map.put(item.optString("path"),item);}return map;
    }
}
