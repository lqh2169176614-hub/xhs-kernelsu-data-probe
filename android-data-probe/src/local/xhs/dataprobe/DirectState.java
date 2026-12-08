package local.xhs.dataprobe;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashSet;
import java.util.Set;

/** Persist stable IDs separately from recent display rows; old records never become new likes. */
public final class DirectState {
    public static JSONObject advance(JSONObject previous,JSONObject batch,JSONObject config)throws Exception {
        String owner=config.getString("ownerId"),note=config.getString("noteId");
        if(!owner.equals(batch.optString("ownerId"))||!note.equals(batch.optString("noteId")))throw new Exception("direct-source-scope-mismatch");
        boolean same=previous!=null&&owner.equals(previous.optString("ownerId"))&&note.equals(previous.optString("noteId"));
        JSONObject next=same?new JSONObject(previous.toString()):new JSONObject().put("ownerId",owner).put("noteId",note).put("baselineEstablished",false).put("seenIds",new JSONArray()).put("events",new JSONArray());
        next.put("format","xhs-direct-state/1").put("status",batch.optString("status")).put("updatedEpochMs",batch.optLong("observedEpochMs")).put("source","xhs-9.57-in-process-interaction-service").put("sendingReady",false).put("error",batch.optString("error"));
        if(!"ok".equals(batch.optString("status"))||!batch.optBoolean("complete"))return next;
        boolean baseline=next.optBoolean("baselineEstablished");JSONArray stored=next.getJSONArray("seenIds"),events=next.getJSONArray("events");Set<String> seen=new HashSet<>();
        for(int index=0;index<stored.length();index++)seen.add(stored.getString(index));
        JSONArray records=batch.getJSONArray("records"),latest=new JSONArray();long newCount=next.optLong("newEventCount");
        for(int index=0;index<records.length();index++){
            JSONObject record=records.getJSONObject(index);String id=record.optString("eventId"),kind=record.optString("kind");
            if(!id.matches("[0-9]{1,24}")||!note.equals(record.optString("noteId"))||!NoteCache.validId(record.optString("actorId"))||owner.equals(record.optString("actorId"))||!(kind.equals("like")||kind.equals("favorite")))continue;
            JSONObject safe=new JSONObject();for(String key:new String[]{"eventId","kind","noteId","actorId","redId","nickname","eventEpochMs","identityResolved"})if(record.has(key))safe.put(key,record.get(key));
            safe.put("sendingReady",false);latest.put(safe);
            if(seen.add(id)){
                stored.put(id);safe.put("firstObservedEpochMs",batch.optLong("observedEpochMs")).put("isNew",baseline).put("triggerSelected",config.optBoolean(kind.equals("like")?"likes":"favorites",true));
                events.put(safe);if(baseline)newCount++;
            }
        }
        next.put("baselineEstablished",true).put("newEventCount",newCount).put("latest",latest).put("latestEventCount",latest.length());
        return next;
    }
    public static JSONObject display(JSONObject state)throws Exception {
        JSONObject view=new JSONObject();
        for(String key:new String[]{"format","ownerId","noteId","status","updatedEpochMs","source","error","baselineEstablished","newEventCount","latestEventCount"})if(state.has(key))view.put(key,state.get(key));
        JSONArray recent=new JSONArray(),all=state.optJSONArray("events");if(all!=null)for(int index=Math.max(0,all.length()-50);index<all.length();index++)recent.put(all.get(index));
        return view.put("events",recent).put("sendingReady",false);
    }
}
