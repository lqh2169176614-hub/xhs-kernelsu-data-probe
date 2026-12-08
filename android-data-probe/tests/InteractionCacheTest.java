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
        return scan(json,"");
    }
    static JSONObject scan(String json,String publicId)throws Exception {
        Path cache=Files.createTempDirectory("xhs-interactions-");
        try {write(cache.resolve("event-cache"),json);return new InteractionCacheProbe(OWNER,NOTE,publicId).scan(cache.toFile());}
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
        String publicId="12345678901";
        JSONObject profile=new JSONObject().put("red_id",publicId).put("userid",ACTOR);
        JSONObject account=scan(profile.toString(),publicId);
        JSONObject lookup=account.getJSONObject("knownAccount");
        check(lookup.getString("lookupStatus").equals("mapping-candidate")&&lookup.getJSONArray("mappings").getJSONObject(0).getString("internalUserId").equals(ACTOR),"public red_id maps to an explicitly colocated internal user ID");
        check(account.getJSONArray("candidates").length()==0&&lookup.getInt("matchedInteractionCandidateCount")==0&&!lookup.getBoolean("interactionVerified"),"an account profile does not prove a like or favorite");
        lookup=scan(new JSONArray().put(profile).put(event(ACTOR,"like")).toString(),publicId).getJSONObject("knownAccount");
        check(lookup.getInt("matchedInteractionCandidateCount")==1&&!lookup.getBoolean("interactionVerified")&&!lookup.getBoolean("sendingReady"),"account mapping may join an independent interaction candidate without becoming verified");
        JSONObject second=new JSONObject().put("red_id",publicId).put("userid",OTHER);
        lookup=scan(new JSONArray().put(profile).put(second).put(event(ACTOR,"like")).toString(),publicId).getJSONObject("knownAccount");
        check(lookup.getString("lookupStatus").equals("conflicting-mappings")&&lookup.getInt("matchedInteractionCandidateCount")==0,"conflicting account mappings cannot choose an actor");
        check(scan(profile.toString(),"99999999999").getJSONObject("knownAccount").getString("lookupStatus").equals("not-found"),"a different account number does not match");
        check(scan(new JSONObject().put("red_id",12345678901L).put("user_id",ACTOR).toString(),publicId).getJSONObject("knownAccount").getJSONArray("mappings").length()==1,"exact integer public IDs are supported without converting internal IDs");
        check(scan(new JSONObject().put("red_id",publicId).toString(),publicId).getJSONObject("knownAccount").getString("lookupStatus").equals("red-id-without-supported-internal-id"),"public number alone does not invent an internal ID");
        check(scan(new JSONObject().put("phone",publicId).put("user_id",ACTOR).toString(),publicId).getJSONObject("knownAccount").getString("lookupStatus").equals("not-found"),"phone-like fields are not treated as public account IDs");
        check(scan(new JSONObject().put("red_id",publicId).put("redId","99999999999").put("user_id",ACTOR).toString(),publicId).getJSONObject("knownAccount").getJSONArray("mappings").length()==0,"conflicting public ID fields are rejected");
        JSONObject foreign=new JSONObject().put("note_id",OTHER).put("user",profile);
        account=scan(foreign.toString(),publicId);
        check(account.getJSONObject("knownAccount").getJSONArray("mappings").length()==1&&account.getJSONArray("candidates").length()==0,"account lookup may inspect a foreign-note profile without attributing that note's activity");
        check(scan(event(publicId,"like").toString(),publicId).getJSONArray("candidates").length()==0,"public numeric ID is never relabeled as an internal actor ID");
        check(scan(profile.toString()).getJSONObject("knownAccount").getString("lookupStatus").equals("not-requested"),"account mapping stays opt-in");
        root=Files.createTempDirectory("xhs-interaction-rendering-resources-");
        try{
            for(String resource:new String[]{"lottie_network_cache","cronet_v114","xynet_v114","redintelligent","models","assets"})write(root.resolve(resource).resolve("huge-model.json"),new JSONArray().put(event(ACTOR,"like")).toString());
            write(root.resolve("profile").resolve("public-profile"),profile.toString());
            JSONObject result=new InteractionCacheProbe(OWNER,NOTE,publicId).scan(root.toFile());
            check(result.getInt("filesRead")==1&&!result.getBoolean("budgetReached"),"rendering and model resources do not consume the business JSON scan budget");
            check(result.getJSONArray("sourceFiles").length()==1&&result.getJSONArray("candidates").length()==0,"source inventory records real inspected files without converting model data to interactions");
            check(result.getJSONObject("knownAccount").getJSONArray("mappings").length()==1,"profile mapping remains reachable after excluding unrelated resources");
        }finally{remove(root);}
        System.out.println("PASS "+checks+" direct identity-source checks");
    }
}
