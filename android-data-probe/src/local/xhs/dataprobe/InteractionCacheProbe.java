package local.xhs.dataprobe;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

/** Finds structurally explicit identity candidates, never infers an actor from a count or author. */
public final class InteractionCacheProbe {
    private static final int MAX_FILE_BYTES=1_000_000,MAX_FILES=120,MAX_ENTRIES=1500,MAX_NODES=12000,MAX_CANDIDATES=128;
    private static final long MAX_BYTES=8_000_000L;
    private final String ownerId,noteId;
    private final KnownAccountLookup knownAccount;
    private final JSONArray candidates=new JSONArray();
    private final JSONArray schemas=new JSONArray();
    private final JSONArray sourceFiles=new JSONArray();
    private final Set<String> seen=new HashSet<>();
    private File root;
    private int entries,files,jsonFiles,nodes,unstable,unsupported,oversized;
    private long bytes,deadline;
    private boolean limited,missing,schemasTruncated;

    public InteractionCacheProbe(String ownerId,String noteId) {
        this(ownerId,noteId,"");
    }
    public InteractionCacheProbe(String ownerId,String noteId,String publicId) {
        if(!NoteCache.validId(ownerId)||!NoteCache.validId(noteId))throw new IllegalArgumentException("invalid-selected-note");
        this.ownerId=ownerId;this.noteId=noteId;this.knownAccount=new KnownAccountLookup(publicId);
    }

    public JSONObject scan(File directory)throws Exception {
        if(root!=null)throw new IllegalStateException("scanner-already-used");
        root=directory.getCanonicalFile();deadline=System.nanoTime()+3_000_000_000L;
        if(Files.isSymbolicLink(directory.toPath()))throw new IOException("cache-root-is-symlink");
        if(!root.isDirectory()||!root.canRead())missing=true;
        else try {
            Files.walkFileTree(root.toPath(),java.util.EnumSet.noneOf(java.nio.file.FileVisitOption.class),6,new SimpleFileVisitor<Path>() {
                @Override public FileVisitResult preVisitDirectory(Path path,BasicFileAttributes attrs)throws IOException {
                    if(!budget())return FileVisitResult.TERMINATE;
                    if(!path.equals(root.toPath())&&excluded(path.getFileName().toString()))return FileVisitResult.SKIP_SUBTREE;
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path path,BasicFileAttributes attrs)throws IOException {
                    if(!budget())return FileVisitResult.TERMINATE;
                    if(attrs.isDirectory()){limited=true;return FileVisitResult.CONTINUE;}
                    if(!attrs.isRegularFile()||attrs.isSymbolicLink()||excluded(path.getFileName().toString()))return FileVisitResult.CONTINUE;
                    if(attrs.size()>MAX_FILE_BYTES){oversized++;return FileVisitResult.CONTINUE;}
                    if(attrs.size()<2)return FileVisitResult.CONTINUE;
                    if(files>=MAX_FILES||bytes+attrs.size()*2>MAX_BYTES){limited=true;return FileVisitResult.TERMINATE;}
                    files++;
                    try {
                        byte[] data=stable(path.toFile());
                        if(data==null){unstable++;return FileVisitResult.CONTINUE;}
                        String text=new String(data,StandardCharsets.UTF_8).trim();
                        if(!(text.startsWith("{")||text.startsWith("["))){
                            sourceFiles.put(new JSONObject().put("path",root.toPath().relativize(path).toString().replace('\\','/')).put("sizeBytes",data.length).put("format","non-json-not-decoded"));
                            return FileVisitResult.CONTINUE;
                        }
                        if(!boundedJson(text)){unsupported++;return FileVisitResult.CONTINUE;}
                        JSONTokener tokener=new JSONTokener(text);Object value=tokener.nextValue();
                        if(tokener.nextClean()!=0){unsupported++;return FileVisitResult.CONTINUE;}
                        String relative=root.toPath().relativize(path).toString().replace('\\','/');
                        sourceFiles.put(new JSONObject().put("path",relative).put("sizeBytes",data.length).put("format",value instanceof JSONObject?"json-object":"json-array"));
                        jsonFiles++;walk(value,"$",null,null,0,relative);
                    }catch(Limit error){limited=true;return FileVisitResult.TERMINATE;}
                     catch(Exception error){unsupported++;}
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFileFailed(Path path,IOException error){unsupported++;return budget()?FileVisitResult.CONTINUE:FileVisitResult.TERMINATE;}
            });
        }catch(IOException error){unsupported++;}
        String status=missing?"cache-unavailable":limited||unstable>0||unsupported>0||oversized>0?"partial":"ok";
        return new JSONObject().put("format","xhs-direct-identity-candidates/1").put("createdEpochMs",System.currentTimeMillis())
            .put("ownerId",ownerId).put("noteId",noteId).put("status",status).put("filesRead",files).put("jsonFiles",jsonFiles)
            .put("bytesRead",bytes).put("unstableFiles",unstable).put("unsupportedOrUnreadableFiles",unsupported)
            .put("oversizedFiles",oversized)
            .put("budgetReached",limited).put("candidates",candidates).put("verifiedInteractionCount",0)
            .put("sourceSchemas",schemas).put("sourceSchemasTruncated",schemasTruncated)
            .put("sourceFiles",sourceFiles).put("scopeRevision","business-json-without-rendering-model-resources/2")
            .put("knownAccount",knownAccount.result(candidates))
            .put("identityReadiness",candidates.length()>0?"candidates-require-source-verification":"no-supported-identity-records")
            .put("source","com.xingin.xhs:user0/cache").put("notificationAccess",false).put("screenRecognition",false)
            .put("networkUsed",false).put("sendingReady",false);
    }

    static boolean excluded(String name) {
        String value=name.toLowerCase(Locale.ROOT);
        return value.length()>128||!value.matches("[a-z0-9_.-]+")||ScanScope.sensitive(value)||
            value.matches(".*(lottie|animation|cronet|xynet|redintelligent|algorithm|model_cpp|image_manager|glide|webview).*")||
            value.equals("models")||value.equals("resources")||value.equals("assets")||
            value.contains("notification")||value.contains("notify")||value.contains("notice")||value.contains("inbox")||
            value.contains("message")||value.contains("chat")||value.contains("msgdb")||value.contains("hedwig")||
            value.equals("im")||value.startsWith("im_")||value.equals("mmkv")||
            value.matches(".*\\.(jpg|jpeg|png|webp|gif|mp4|mp3|apk|dex|so|zip|db|sqlite|crc)$");
    }

    private boolean budget() {
        if(++entries>MAX_ENTRIES||System.nanoTime()>deadline||nodes>=MAX_NODES||candidates.length()>=MAX_CANDIDATES){limited=true;return false;}
        return true;
    }

    private byte[] stable(File file)throws Exception {
        if(!Snapshot.inside(file,root)||Files.isSymbolicLink(file.toPath()))throw new IOException("cache-path-outside-root");
        long size=file.length(),modified=file.lastModified();byte[] first=read(file),second=read(file);
        return size==file.length()&&modified==file.lastModified()&&Arrays.equals(first,second)?first:null;
    }

    private byte[] read(File file)throws Exception {
        try(InputStream stream=Files.newInputStream(file.toPath(),StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)) {
            ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int count;
            while((count=stream.read(buffer))>0) {
                bytes+=count;
                if(bytes>MAX_BYTES||out.size()+count>MAX_FILE_BYTES||System.nanoTime()>deadline)throw new Limit();
                out.write(buffer,0,count);
            }
            return out.toByteArray();
        }
    }

    private void walk(Object value,String location,String inheritedNote,String memberKind,int depth,String source)throws Exception {
        if(depth>20)throw new Limit();
        if(++nodes>MAX_NODES||System.nanoTime()>deadline||candidates.length()>=MAX_CANDIDATES)throw new Limit();
        if(value instanceof JSONArray) {
            JSONArray list=(JSONArray)value;
            for(int index=0;index<list.length();index++)walk(list.get(index),location+"["+index+"]",inheritedNote,memberKind,depth+1,source);
        }else if(value instanceof JSONObject) {
            JSONObject object=(JSONObject)value;
            knownAccount.observe(object,source,location);
            describe(object,source,location);
            String explicitNote=id(object,"note_id","noteId");
            // Explicit foreign or malformed note fields stop selected-note inheritance;
            // account mappings can still be found in unrelated cached profiles.
            String selected=object.has("note_id")||object.has("noteId")?explicitNote:inheritedNote;
            String action=action(object);
            if(memberKind!=null) {
                // Only named liker/collector arrays give user.id an interaction context.
                String actor=id(object,"user_id","userId","userid","id");
                if(actor==null&&object.opt("user") instanceof JSONObject)actor=id(object.getJSONObject("user"),"user_id","userId","userid","id");
                boolean hasAction=object.has("action")||object.has("action_type")||object.has("event_type");
                if(noteId.equals(selected)&&actor!=null&&(!hasAction||memberKind.equals(action)))add(actor,memberKind,source,location,"named-interaction-user-list");
            }else if(noteId.equals(selected)&&action!=null) {
                String actor=id(object,"actor_id","actorId",action.equals("like")?"liker_id":"collector_id");
                if(actor!=null)add(actor,action,source,location,"explicit-actor-note-action-fields");
            }
            Iterator<String> keys=object.keys();int count=0;
            while(keys.hasNext()) {
                if(++count>256)throw new Limit();String key=keys.next();
                if(!key.matches("[A-Za-z_][A-Za-z0-9_]{0,63}")||excluded(key))continue;
                Object child=object.get(key);
                if(!(child instanceof JSONObject||child instanceof JSONArray))continue;
                String kind=key.equals("likers")?"like":key.equals("collectors")?"favorite":null;
                walk(child,location+"."+key,selected,kind,depth+1,source);
            }
        }
    }

    private static String id(JSONObject object,String... fields) {
        String result=null;
        for(String field:fields)if(object.has(field)&&!object.isNull(field)) {
            Object value=object.opt(field);
            if(!(value instanceof String)||!NoteCache.validId((String)value))return null;
            if(result!=null&&!result.equals(value))return null;
            result=(String)value;
        }
        return result;
    }

    private void describe(JSONObject object,String source,String location)throws Exception {
        boolean interesting=location.equals("$");Iterator<String> keys=object.keys();int inspected=0;
        while(keys.hasNext()) {
            if(++inspected>256||System.nanoTime()>deadline)throw new Limit();
            if(keys.next().matches("(?i).*(actor|user.?id|note.?id|action|liker|collector|event.type).*")){interesting=true;break;}
        }
        if(!interesting)return;
        if(schemas.length()>=48){schemasTruncated=true;return;}
        JSONArray fields=new JSONArray();keys=object.keys();inspected=0;
        while(keys.hasNext()&&fields.length()<32) {
            if(++inspected>256||System.nanoTime()>deadline)throw new Limit();
            String key=keys.next();if(!key.matches("[A-Za-z_][A-Za-z0-9_]{0,63}")||excluded(key))continue;
            Object value=object.opt(key);
            String type=value==null||value==JSONObject.NULL?"null":value instanceof JSONObject?"object":value instanceof JSONArray?"array":value instanceof String?"string":value instanceof Boolean?"boolean":value instanceof Number?"number":"other";
            fields.put(new JSONObject().put("name",key).put("type",type));
        }
        schemas.put(new JSONObject().put("sourcePath",source).put("jsonPath",location).put("fields",fields).put("fieldsTruncated",keys.hasNext()));
    }

    private static String action(JSONObject object) {
        String result=null;
        for(String field:new String[]{"action","action_type","event_type"})if(object.has(field)) {
            Object raw=object.opt(field);if(!(raw instanceof String))return null;
            String normalized=raw.equals("like")?"like":raw.equals("favorite")||raw.equals("collect")?"favorite":null;
            if(normalized==null||result!=null&&!result.equals(normalized))return null;
            result=normalized;
        }
        return result;
    }

    private void add(String actor,String kind,String source,String location,String evidence)throws Exception {
        if(actor.equals(ownerId))return;
        String key=source+"|"+location+"|"+actor+"|"+kind;if(!seen.add(key))return;
        if(candidates.length()>=MAX_CANDIDATES)throw new Limit();
        candidates.put(new JSONObject().put("actorId",actor).put("noteId",noteId).put("kind",kind)
            .put("sourcePath",source).put("jsonPath",location).put("evidence",evidence)
            .put("verified",false).put("sendingReady",false));
    }

    // Reject deeply nested JSON before invoking parsers with platform-dependent recursion limits.
    private static boolean boundedJson(String text) {
        int depth=0;boolean quoted=false,escaped=false;
        for(int index=0;index<text.length();index++) {
            char c=text.charAt(index);
            if(quoted){if(escaped)escaped=false;else if(c=='\\')escaped=true;else if(c=='"')quoted=false;continue;}
            if(c=='"')quoted=true;else if(c=='{'||c=='['){if(++depth>48)return false;}else if(c=='}'||c==']'){if(--depth<0)return false;}
        }
        return !quoted&&depth==0;
    }
    private static final class Limit extends Exception { }
}
