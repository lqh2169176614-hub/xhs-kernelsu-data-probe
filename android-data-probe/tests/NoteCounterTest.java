import local.xhs.dataprobe.NoteCache;
import local.xhs.dataprobe.NoteCounterTracker;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.file.Files;

public class NoteCounterTest {
    private static final String OWNER="aaaaaaaaaaaaaaaaaaaaaaaa",NOTE="bbbbbbbbbbbbbbbbbbbbbbbb";
    private static int tests=0;
    static void check(boolean ok,String detail){tests++;if(!ok)throw new AssertionError(detail);}
    interface Task{void run()throws Exception;}
    static void fails(Task task,String detail)throws Exception{boolean failed=false;try{task.run();}catch(Exception expected){failed=true;}check(failed,detail);}
    static JSONObject input(Object likes,Object favorites)throws Exception{return new JSONObject().put("notes",new JSONArray().put(new JSONObject().put("id",NOTE).put("title","test").put("likes",likes).put("fav_count",favorites).put("liked_count",0).put("collected_count",0).put("xsec_token","must-never-be-copied").put("user",new JSONObject().put("userid",OWNER))));}
    static JSONObject note(long likes,long favorites)throws Exception{return NoteCache.parse(input(likes,favorites),OWNER).getJSONArray("notes").getJSONObject(0);}
    public static void main(String[] args)throws Exception{
        JSONObject config=new JSONObject().put("likes",true).put("favorites",true);
        JSONObject normalized=NoteCache.parse(input(1,0),OWNER);
        check(normalized.getJSONArray("notes").getJSONObject(0).getLong("likes")==1,"observed likes field wins over misleading liked_count");
        check(!normalized.toString().contains("xsec_token")&&!normalized.toString().contains("must-never-be-copied"),"unrelated and credential fields not exported");
        check(!normalized.getBoolean("notificationAccess")&&!normalized.getBoolean("screenRecognition"),"source does not use notifications or UI");
        check(NoteCache.parse(input(1,0),"cccccccccccccccccccccccc").getJSONArray("notes").length()==0,"foreign author cannot be selected");
        fails(()->NoteCache.parse(new JSONObject(),OWNER),"unknown format rejected");
        check(NoteCache.counter("1万")==JSONObject.NULL,"abbreviated counters not guessed");
        check(NoteCache.counter(-1)==JSONObject.NULL&&NoteCache.counter(true)==JSONObject.NULL&&NoteCache.counter(1.5)==JSONObject.NULL,"invalid count types rejected");
        check(((Number)NoteCache.counter("12")).longValue()==12,"exact integer strings supported");
        JSONObject first=NoteCounterTracker.advance(null,note(1,0),config,1000);
        check(first.getJSONArray("changes").length()==0&&first.getBoolean("firstObservation"),"first observation never replays existing likes");
        JSONObject same=NoteCounterTracker.advance(first,note(1,0),config,2000);check(same.getJSONArray("changes").length()==0,"unchanged cache creates no event");
        JSONObject raised=NoteCounterTracker.advance(same,note(2,1),config,3000);JSONArray events=raised.getJSONArray("changes");
        check(events.length()==2,"like and collection aggregate changes recorded independently");
        check(events.getJSONObject(0).getLong("delta")==1&&events.getJSONObject(1).getString("kind").equals("favorites"),"counter deltas have correct kind");
        check(events.getJSONObject(0).isNull("actorId")&&!events.getJSONObject(0).getBoolean("sendingReady"),"no actor inferred and no sender enabled");
        check(!raised.getBoolean("sendingReady"),"aggregate count never authorizes a recipient");
        JSONObject replay=NoteCounterTracker.advance(raised,note(2,1),config,4000);check(replay.getJSONArray("changes").length()==2,"repeated poll does not duplicate events");
        JSONObject reduced=NoteCounterTracker.advance(replay,note(1,1),config,5000);check(reduced.getJSONArray("changes").getJSONObject(2).getLong("delta")==-1,"unlike is a decrease not new incoming like");
        JSONObject disabled=NoteCounterTracker.advance(first,note(2,0),new JSONObject().put("likes",false).put("favorites",true),3000);
        check(!disabled.getJSONArray("changes").getJSONObject(0).getBoolean("triggerSelected"),"disabled trigger stays disabled");
        JSONObject missing=note(1,0).put("favorites",JSONObject.NULL);fails(()->NoteCounterTracker.advance(first,missing,config,3000),"missing count cannot overwrite baseline");
        File directory=Files.createTempDirectory("xhs-note-cache-test-").toFile();File cache=new File(directory,OWNER);
        try{Files.write(cache.toPath(),input(3,2).toString().getBytes("UTF-8"));JSONObject read=NoteCache.read(cache,directory);check(read.getJSONArray("notes").getJSONObject(0).getLong("likes")==3,"bounded stable JSON file parsed");
            fails(()->NoteCache.read(cache,new File(directory,"other")),"source cannot escape selected public-post directory");
        }finally{Files.deleteIfExists(cache.toPath());Files.deleteIfExists(directory.toPath());}
        System.out.println("PASS "+tests+" direct note-counter checks");
    }
}
