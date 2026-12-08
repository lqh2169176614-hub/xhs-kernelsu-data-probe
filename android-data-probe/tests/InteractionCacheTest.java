import local.xhs.dataprobe.InteractionCacheProbe;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

public class InteractionCacheTest {
    private static final String OWNER="aaaaaaaaaaaaaaaaaaaaaaaa",NOTE="bbbbbbbbbbbbbbbbbbbbbbbb",ACTOR="cccccccccccccccccccccccc",OTHER="dddddddddddddddddddddddd";
    private static int checks;
    static void check(boolean ok,String detail){checks++;if(!ok)throw new AssertionError(detail);}
    interface Task{void run()throws Exception;}
    static JSONObject event(String actor,String action)throws Exception{return new JSONObject().put("actor_id",actor).put("note_id",NOTE).put("action",action);}
    static JSONObject scan(String json)throws Exception {
        Path cache=Files.createTempDirectory("xhs-interactions-");
        try {write(cache.resolve("event-cache"),json);return new InteractionCacheProbe(OWNER,NOTE).scan(cache.toFile());}
        finally{remove(cache);}
    }
    static void write(Path file,String text)throws Exception {Files.createDirectories(file.getParent());Files.write(file,text.getBytes(StandardCharsets.UTF_8));}
    static void remove(Path root)throws Exception {try(java.util.stream.Stream<Path> paths=Files.walk(root)){for(Path path:(Iterable<Path>)paths.sorted(Comparator.reverseOrder())::iterator)Files.delete(path);}}
    public static void main(String[] args)throws Exception {
        JSONObject explicit=scan(new JSONArray().put(event(ACTOR,"like")).put(event(OTHER,"collect")).toString());
        JSONArray found=explicit.getJSONArray("candidates");check(found.length()==2,"explicit actor-note-action records produce candidates");
        check(found.getJSONObject(0).getString("actorId").equals(ACTOR)&&found.getJSONObject(1).getString("kind").equals("favorite"),"actor IDs and action kinds preserved");
        check(!explicit.getBoolean("sendingReady")&&explicit.getInt("verifiedInteractionCount")==0&&!found.getJSONObject(0).getBoolean("verified"),"unknown source is never declared verified or ready to send");
        check(found.getJSONObject(0).has("sourcePath")&&found.getJSONObject(0).has("jsonPath"),"candidate has inspectable file and JSON provenance");
        check(!explicit.getBoolean("notificationAccess")&&!explicit.getBoolean("screenRecognition")&&!explicit.getBoolean("networkUsed"),"direct source has no notification, UI or network dependency");
        JSONObject aggregates=new JSONObject().put("id",NOTE).put("likes",12).put("fav_count",4).put("user",new JSONObject().put("userid",OWNER)).put("comments",new JSONArray().put(new JSONObject().put("user_id",ACTOR)));
        check(scan(aggregates.toString()).getJSONArray("candidates").length()==0,"counts, author and commenter IDs cannot become liker IDs");
        JSONObject list=new JSONObject().put("note_id",NOTE).put("likers",new JSONArray().put(new JSONObject().put("user_id",ACTOR))).put("collectors",new JSONArray().put(new JSONObject().put("user",new JSONObject().put("userid",OTHER))));
        check(scan(list.toString()).getJSONArray("candidates").length()==2,"explicitly named liker and collector arrays retain parent note identity");
        list.put("note_id",OTHER);check(scan(list.toString()).getJSONArray("candidates").length()==0,"another note cannot supply selected-note actors");
        JSONObject parent=new JSONObject().put("note_id",NOTE).put("child",new JSONObject().put("note_id","invalid").put("likers",new JSONArray().put(new JSONObject().put("user_id",ACTOR))));
        check(scan(parent.toString()).getJSONArray("candidates").length()==0,"malformed child note identity cannot inherit a valid parent note");
        check(scan(event(OWNER,"like").toString()).getJSONArray("candidates").length()==0,"author is not returned as a prospective recipient");
        check(scan(event(ACTOR,"unlike").toString()).getJSONArray("candidates").length()==0,"unlike is not a like");
        check(scan(event(ACTOR,"like").put("action",1).toString()).getJSONArray("candidates").length()==0,"numeric actions are not guessed");
        check(scan(event(ACTOR,"like").put("actorId",OTHER).toString()).getJSONArray("candidates").length()==0,"conflicting actor fields rejected");
        check(scan(event(ACTOR,"like").put("noteId",OTHER).toString()).getJSONArray("candidates").length()==0,"conflicting note fields rejected");
        check(scan(event(ACTOR,"like").put("event_type","favorite").toString()).getJSONArray("candidates").length()==0,"conflicting actions rejected");
        JSONObject member=new JSONObject().put("note_id",NOTE).put("likers",new JSONArray().put(new JSONObject().put("user_id",ACTOR).put("action","unlike")));
        check(scan(member.toString()).getJSONArray("candidates").length()==0,"explicit removal in a liker list cannot become a like");
        JSONObject secret=event(ACTOR,"like").put("cookie","do-not-export-cookie").put("content","do-not-export-text");
        String exported=scan(secret.toString()).toString();check(!exported.contains("do-not-export"),"unrelated values and credentials are not exported");
        check(!exported.contains("\"cookie\"")&&exported.contains("sourceSchemas"),"schema hints exclude credential keys and preserve field provenance");
        Path root=Files.createTempDirectory("xhs-interaction-scope-");
        try {
            for(String name:new String[]{"notifications","inbox","message_cache","auth-cache","im_cache"})write(root.resolve(name).resolve("events"),secret.toString());
            JSONObject result=new InteractionCacheProbe(OWNER,NOTE).scan(root.toFile());check(result.getInt("filesRead")==0&&result.getJSONArray("candidates").length()==0,"notification, IM and sensitive directories excluded before reading");
            write(root.resolve("ordinary"),secret.toString());
            result=new InteractionCacheProbe(OWNER,NOTE).scan(root.toFile());check(result.getJSONArray("candidates").length()==1,"ordinary direct cache remains readable");
        }finally{remove(root);}
        JSONObject invalid=scan("{not valid json");check(invalid.getString("status").equals("partial")&&invalid.getJSONArray("candidates").length()==0,"invalid JSON cannot report a complete negative result");
        String deep="{}";for(int i=0;i<60;i++)deep="{\"nested\":"+deep+"}";
        check(scan(deep).getString("status").equals("partial"),"deep JSON is bounded before recursive parsing");
        JSONArray many=new JSONArray();for(int i=0;i<140;i++)many.put(event(ACTOR,"like"));
        JSONObject limited=scan(many.toString());check(limited.getBoolean("budgetReached")&&limited.getJSONArray("candidates").length()==128&&limited.getString("status").equals("partial"),"candidate limit is visible and does not claim complete coverage");
        root=Files.createTempDirectory("xhs-interaction-missing-");remove(root);
        check(new InteractionCacheProbe(OWNER,NOTE).scan(root.toFile()).getString("status").equals("cache-unavailable"),"missing cache is not mistaken for no interactions");
        System.out.println("PASS "+checks+" direct identity-source checks");
    }
}
