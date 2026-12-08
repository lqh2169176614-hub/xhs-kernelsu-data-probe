package local.xhs.dataprobe;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashSet;
import java.util.Set;

/** A public red_id can identify a cached account, but cannot prove an interaction. */
public final class KnownAccountLookup {
    private final String requested;
    private final JSONArray mappings=new JSONArray();
    private final Set<String> internalIds=new HashSet<>();
    private int occurrences;
    private boolean truncated;

    public KnownAccountLookup(String requested) {
        if(requested==null||!requested.isEmpty()&&!validPublicId(requested))throw new IllegalArgumentException("invalid-public-account-id");
        this.requested=requested;
    }
    public static boolean validPublicId(String value) {
        return value!=null&&value.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,31}");
    }
    public void observe(JSONObject object,String source,String location)throws Exception {
        if(requested.isEmpty())return;
        boolean match=false,conflict=false;
        for(String key:new String[]{"red_id","redId"})if(object.has(key)&&!object.isNull(key)) {
            String value=publicValue(object.opt(key));
            if(requested.equals(value))match=true;else conflict=true;
        }
        if(!match)return;
        occurrences++;
        if(conflict)return;
        String internal=null;boolean explicit=false;
        for(String key:new String[]{"userid","user_id","userId"})if(object.has(key)&&!object.isNull(key)) {
            explicit=true;Object value=object.opt(key);
            if(!(value instanceof String)||!NoteCache.validId((String)value)||internal!=null&&!internal.equals(value))return;
            internal=(String)value;
        }
        if(!explicit) {
            Object value=object.opt("id");
            if(value instanceof String&&NoteCache.validId((String)value))internal=(String)value;
        }
        if(internal==null)return;
        // Retain ambiguity even when the provenance list is full.
        if(internalIds.size()<33)internalIds.add(internal);
        if(mappings.length()>=32){truncated=true;return;}
        mappings.put(new JSONObject().put("redId",requested).put("internalUserId",internal)
            .put("sourcePath",source).put("jsonPath",location).put("verified",false));
    }
    public JSONObject result(JSONArray interactions)throws Exception {
        String status=requested.isEmpty()?"not-requested":occurrences==0?"not-found":internalIds.isEmpty()?"red-id-without-supported-internal-id":internalIds.size()==1?"mapping-candidate":"conflicting-mappings";
        int matched=0;
        if(internalIds.size()==1)for(int index=0;index<interactions.length();index++)
            if(internalIds.contains(interactions.getJSONObject(index).optString("actorId")))matched++;
        return new JSONObject().put("requestedRedId",requested).put("lookupStatus",status).put("redIdOccurrences",occurrences)
            .put("mappings",mappings).put("mappingsTruncated",truncated).put("matchedInteractionCandidateCount",matched)
            .put("interactionVerified",false).put("sendingReady",false);
    }
    private static String publicValue(Object value) {
        if(value instanceof String)return (String)value;
        if(value instanceof Byte||value instanceof Short||value instanceof Integer||value instanceof Long)return value.toString();
        return null;
    }
}
