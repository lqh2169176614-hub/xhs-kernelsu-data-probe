import local.xhs.dataprobe.DirectState;
import org.json.JSONArray;
import org.json.JSONObject;

public class DirectStateTest {
    private static int checks;
    static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    static JSONObject record(String event)throws Exception{return new JSONObject().put("eventId",event).put("noteId","bbbbbbbbbbbbbbbbbbbbbbbb").put("actorId","cccccccccccccccccccccccc").put("redId","12345678901").put("nickname","test user").put("kind","like").put("eventEpochMs",1000).put("identityResolved",true).put("credential","must-not-copy");}
    static JSONObject batch(String event)throws Exception{return new JSONObject().put("ownerId","aaaaaaaaaaaaaaaaaaaaaaaa").put("noteId","bbbbbbbbbbbbbbbbbbbbbbbb").put("status","ok").put("complete",true).put("observedEpochMs",2000).put("records",new JSONArray().put(record(event)));}
    public static void main(String[] args)throws Exception{
        JSONObject config=new JSONObject().put("ownerId","aaaaaaaaaaaaaaaaaaaaaaaa").put("noteId","bbbbbbbbbbbbbbbbbbbbbbbb").put("likes",true).put("favorites",false);
        JSONObject first=DirectState.advance(null,batch("100"),config);
        check(first.getBoolean("baselineEstablished")&&first.getLong("newEventCount")==0,"first full fetch establishes a baseline without replaying old likes");
        check(!first.getJSONArray("events").getJSONObject(0).getBoolean("isNew"),"existing sample record remains historical");
        check(first.getJSONArray("events").getJSONObject(0).getString("redId").equals("12345678901"),"resolved public red ID survives normalization");
        check(!first.toString().contains("credential")&&!first.toString().contains("must-not-copy"),"only whitelisted event metadata is persisted");
        JSONObject repeated=DirectState.advance(first,batch("100"),config);check(repeated.getJSONArray("events").length()==1&&repeated.getLong("newEventCount")==0,"repeated polls do not duplicate an existing event");
        JSONObject nextBatch=batch("101");nextBatch.getJSONArray("records").put(record("100"));
        JSONObject next=DirectState.advance(repeated,nextBatch,config);check(next.getLong("newEventCount")==1&&next.getJSONArray("events").getJSONObject(1).getBoolean("isNew"),"a new stable event ID is automatically recorded");
        JSONObject restart=DirectState.advance(new JSONObject(next.toString()),nextBatch,config);check(restart.getLong("newEventCount")==1&&restart.getJSONArray("events").length()==2,"restarting the source does not replay known interactions");
        JSONObject partial=batch("102").put("status","partial").put("complete",false);JSONObject unchanged=DirectState.advance(restart,partial,config);
        check(unchanged.getJSONArray("seenIds").length()==2&&unchanged.getLong("newEventCount")==1,"partial pages cannot advance the event baseline");
        JSONObject error=DirectState.advance(restart,batch("103").put("status","error").put("complete",false),config);check(error.getJSONArray("events").length()==2,"network failures preserve earlier verified observations");
        boolean mismatch=false;try{DirectState.advance(restart,batch("104").put("noteId","dddddddddddddddddddddddd"),config);}catch(Exception expected){mismatch=true;}check(mismatch,"cross-note batches cannot contaminate selected-note state");
        JSONObject invalid=batch("105");invalid.getJSONArray("records").getJSONObject(0).put("noteId","dddddddddddddddddddddddd");
        check(DirectState.advance(restart,invalid,config).getJSONArray("events").length()==2,"foreign-note rows are ignored");
        invalid=batch("106");invalid.getJSONArray("records").getJSONObject(0).put("actorId",config.getString("ownerId"));
        check(DirectState.advance(restart,invalid,config).getJSONArray("events").length()==2,"own account is not accepted as an incoming actor");
        JSONObject favorite=batch("107");favorite.getJSONArray("records").getJSONObject(0).put("kind","favorite");
        JSONObject collected=DirectState.advance(restart,favorite,config);check(!collected.getJSONArray("events").getJSONObject(2).getBoolean("triggerSelected"),"disabled collection trigger is preserved in real event state");
        check(!collected.getBoolean("sendingReady"),"identity extraction never enables message sending");
        JSONObject view=DirectState.display(collected);check(!view.has("seenIds")&&view.getJSONArray("events").length()==3,"UI view is separate from the full deduplication store");
        System.out.println("PASS "+checks+" direct automatic-event state checks");
    }
}
