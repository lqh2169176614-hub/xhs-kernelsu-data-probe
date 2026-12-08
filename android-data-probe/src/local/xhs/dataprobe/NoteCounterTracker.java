package local.xhs.dataprobe;

import org.json.JSONArray;
import org.json.JSONObject;

/** Counts can produce aggregate changes, never a recipient-specific interaction. */
public final class NoteCounterTracker {
    public static JSONObject advance(JSONObject previous,JSONObject note,JSONObject config,long observedMs)throws Exception {
        String owner=note.getString("ownerId"),noteId=note.getString("noteId");
        boolean same=previous!=null&&"xhs-note-counter-state/1".equals(previous.optString("format"))&&
            owner.equals(previous.optString("ownerId"))&&noteId.equals(previous.optString("noteId"));
        JSONArray history=same?previous.optJSONArray("changes"):null;if(history==null)history=new JSONArray();
        JSONArray output=new JSONArray();for(int index=Math.max(0,history.length()-98);index<history.length();index++)output.put(history.get(index));
        JSONObject state=new JSONObject().put("format","xhs-note-counter-state/1").put("ownerId",owner).put("noteId",noteId)
            .put("title",note.optString("title")).put("observedEpochMs",observedMs).put("changes",output)
            .put("source","cache/profile/public_posts").put("actorIdentityAvailable",false).put("sendingReady",false)
            .put("notificationAccess",false).put("screenRecognition",false);
        for(String field:new String[]{"likes","favorites"}) {
            Object value=NoteCache.counter(note.opt(field));
            if(value==JSONObject.NULL)throw new IllegalArgumentException("unverified-note-counter-"+field);
            long current=((Number)value).longValue();state.put(field,current);
            if(same) {
                Object before=NoteCache.counter(previous.opt(field));
                if(before!=JSONObject.NULL) {
                    long old=((Number)before).longValue();
                    if(current!=old) {
                        JSONObject change=new JSONObject().put("kind",field).put("before",old).put("after",current)
                            .put("delta",current-old).put("observedEpochMs",observedMs).put("noteId",noteId)
                            .put("actorId",JSONObject.NULL).put("sendingReady",false)
                            .put("detail","aggregate-counter-change; recipient-identity-not-available")
                            .put("triggerSelected",config.optBoolean(field,true));
                        output.put(change);
                    }
                }
            }
        }
        state.put("baselineEstablished",true);state.put("firstObservation",!same);
        state.put("senderStatus","blocked-missing-actor-and-authorized-send-adapter");
        return state;
    }
}
