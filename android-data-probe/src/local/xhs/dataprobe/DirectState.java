package local.xhs.dataprobe;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashSet;
import java.util.Set;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Persist stable IDs separately from recent display rows; old records never become new likes. */
public final class DirectState {
    public static JSONObject advance(JSONObject previous,JSONObject batch,JSONObject config)throws Exception {
        String owner=config.getString("ownerId"),note=config.getString("noteId"),mode=config.optString("scopeMode",DirectConfig.MODE_FIXED);
        if(!DirectConfig.MODE_FIXED.equals(mode)&&!DirectConfig.MODE_ALL.equals(mode))throw new Exception("invalid-direct-reader-mode");
        if(!owner.equals(batch.optString("ownerId"))||!note.equals(batch.optString("noteId"))||!mode.equals(batch.optString("scopeMode",DirectConfig.MODE_FIXED)))throw new Exception("direct-source-scope-mismatch");
        boolean sameOwner=previous!=null&&owner.equals(previous.optString("ownerId"));
        boolean sameScope=sameOwner&&note.equals(previous.optString("noteId"))&&mode.equals(previous.optString("scopeMode",DirectConfig.MODE_FIXED));
        JSONObject next=sameOwner?new JSONObject(previous.toString()):new JSONObject().put("ownerId",owner).put("baselineEstablished",false).put("seenIds",new JSONArray()).put("events",new JSONArray());
        if(!sameScope)next.put("noteId",note).put("scopeMode",mode).put("baselineEstablished",false).put("newEventCount",0)
            .put("latestEventCount",0).put("latest",new JSONArray());
        next.put("format","xhs-direct-state/1").put("ownerId",owner).put("noteId",note).put("scopeMode",mode)
            .put("status",batch.optString("status")).put("updatedEpochMs",batch.optLong("observedEpochMs"))
            .put("pagesScanned",batch.optInt("pagesScanned",0)).put("rowsScanned",batch.optInt("rowsScanned",0)).put("notesScanned",batch.optInt("notesScanned",0))
            .put("source","xhs-9.57-in-process-interaction-service").put("sendingReady",false).put("error",batch.optString("error"));
        if(!"ok".equals(batch.optString("status"))||!batch.optBoolean("complete"))return next;
        boolean baseline=next.optBoolean("baselineEstablished");JSONArray stored=next.getJSONArray("seenIds"),events=next.getJSONArray("events");Set<String> seen=new HashSet<>();
        String previousMode=previous==null?DirectConfig.MODE_FIXED:previous.optString("scopeMode",DirectConfig.MODE_FIXED);
        String previousNote=previous==null?note:previous.optString("noteId");
        if(DirectConfig.MODE_FIXED.equals(mode)&&DirectConfig.MODE_FIXED.equals(previousMode)&&note.equals(previousNote))
            for(int index=0;index<stored.length();index++)seen.add(stored.getString(index));
        for(int index=0;index<events.length();index++){
            JSONObject existing=events.getJSONObject(index);String existingNote=existing.optString("noteId"),existingId=existing.optString("eventId");
            if(!existingId.matches("[0-9]{1,24}"))continue;
            if(DirectConfig.MODE_ALL.equals(mode)&&DirectConfig.MODE_FIXED.equals(previousMode)&&previousNote.equals(existingNote))seen.add(existingNote+":"+existingId);
            else if(DirectConfig.MODE_ALL.equals(mode)&&DirectConfig.MODE_ALL.equals(previousMode))seen.add(existingNote+":"+existingId);
            else if(DirectConfig.MODE_FIXED.equals(mode)&&note.equals(existingNote))seen.add(existingId);
        }
        JSONArray records=batch.getJSONArray("records"),latest=new JSONArray();long newCount=sameScope?next.optLong("newEventCount"):0;
        for(int index=0;index<records.length();index++){
            JSONObject record=records.getJSONObject(index);String id=record.optString("eventId"),kind=record.optString("kind");
            String eventNote=record.optString("noteId");
            if(!id.matches("[0-9]{1,24}")||!NoteCache.validId(eventNote)||
                DirectConfig.MODE_FIXED.equals(mode)&&!note.equals(eventNote)||
                !NoteCache.validId(record.optString("actorId"))||owner.equals(record.optString("actorId"))||!(kind.equals("like")||kind.equals("favorite")))continue;
            JSONObject safe=new JSONObject();for(String key:new String[]{"eventId","kind","noteId","actorId","redId","nickname","eventEpochMs","identityResolved"})if(record.has(key))safe.put(key,record.get(key));
            safe.put("sendingReady",false);latest.put(safe);
            String dedupe=DirectConfig.MODE_ALL.equals(mode)?eventNote+":"+id:id;
            if(seen.add(dedupe)){
                stored.put(dedupe);safe.put("firstObservedEpochMs",batch.optLong("observedEpochMs")).put("isNew",baseline).put("triggerSelected",config.optBoolean(kind.equals("like")?"likes":"favorites",true));
                events.put(safe);if(baseline)newCount++;
            }
        }
        next.put("baselineEstablished",true).put("newEventCount",newCount).put("latest",latest).put("latestEventCount",latest.length());
        return next;
    }
    public static JSONObject display(JSONObject state)throws Exception {
        JSONObject view=new JSONObject();
        for(String key:new String[]{"format","ownerId","noteId","scopeMode","status","updatedEpochMs","source","error","baselineEstablished","newEventCount","latestEventCount","pagesScanned","rowsScanned","notesScanned"})if(state.has(key))view.put(key,state.get(key));
        String mode=state.optString("scopeMode",DirectConfig.MODE_FIXED),note=state.optString("noteId");
        List<JSONObject> recent=new ArrayList<>();JSONArray all=state.optJSONArray("events");
        if(all!=null)for(int index=0;index<all.length();index++){JSONObject item=all.getJSONObject(index);
            if(DirectConfig.MODE_FIXED.equals(mode)&&!note.equals(item.optString("noteId")))continue;
            recent.add(item);
        }
        Collections.sort(recent,new Comparator<JSONObject>(){
            public int compare(JSONObject left,JSONObject right){return Long.compare(right.optLong("eventEpochMs"),left.optLong("eventEpochMs"));}
        });
        JSONArray ordered=new JSONArray();for(int index=0;index<Math.min(50,recent.size());index++)ordered.put(recent.get(index));
        return view.put("events",ordered).put("sendingReady",false);
    }
}
