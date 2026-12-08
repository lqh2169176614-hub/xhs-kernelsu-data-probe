package local.xhs.dataprobe;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Reads only the observed public_posts JSON format. No notification, IM, or credential source. */
public final class NoteCache {
    public static final int MAX_BYTES=2_000_000;
    public static boolean validId(String id){return id!=null&&id.matches("[a-f0-9]{24}");}

    public static JSONObject read(File file,File directory)throws Exception {
        if(!validId(file.getName())||!Snapshot.inside(file,directory))throw new IOException("invalid-post-cache-path");
        if(!file.getCanonicalFile().getParentFile().equals(directory.getCanonicalFile()))throw new IOException("invalid-post-cache-depth");
        for(int attempt=0;attempt<2;attempt++) {
            long size=file.length(),modified=file.lastModified();
            if(!file.isFile()||size<2||size>MAX_BYTES)throw new IOException("post-cache-missing-or-oversized");
            byte[] first=readBytes(file),second=readBytes(file);
            if(size!=file.length()||modified!=file.lastModified()||!Arrays.equals(first,second))continue;
            JSONObject normalized=parse(new JSONObject(new String(first,StandardCharsets.UTF_8)),file.getName());
            normalized.put("cacheModifiedMs",modified);normalized.put("observedEpochMs",System.currentTimeMillis());
            return normalized;
        }
        throw new IOException("post-cache-changing-during-read");
    }

    public static JSONObject parse(JSONObject input,String ownerId)throws Exception {
        if(!validId(ownerId))throw new IOException("invalid-owner-id");
        JSONArray notes=input.optJSONArray("notes");
        if(notes==null||notes.length()>1000)throw new IOException("unsupported-public-posts-format");
        JSONArray output=new JSONArray();Set<String> seen=new HashSet<>();
        for(int index=0;index<notes.length();index++) {
            JSONObject note=notes.optJSONObject(index);if(note==null)throw new IOException("invalid-note-entry");
            String id=note.optString("id");JSONObject user=note.optJSONObject("user");
            // Only entries explicitly authored by this cache owner can be selected.
            if(!validId(id)||user==null||!ownerId.equals(user.optString("userid")))continue;
            if(!seen.add(id))throw new IOException("duplicate-note-id");
            JSONObject item=new JSONObject();item.put("noteId",id);item.put("ownerId",ownerId);
            String title=note.optString("title");item.put("title",title.length()>200?title.substring(0,200):title);
            // On observed XHS 9.57, likes=1 while liked_count=0 for the same note.
            // Do not fall back to similarly named fields or infer actor identity.
            item.put("likes",counter(note.opt("likes")));item.put("favorites",counter(note.opt("fav_count")));
            item.put("likeField","likes");item.put("favoriteField","fav_count");
            item.put("actorIdentityAvailable",false);output.put(item);
        }
        return new JSONObject().put("format","xhs-public-post-counts/1").put("ownerId",ownerId)
            .put("notes",output).put("source","cache/profile/public_posts")
            .put("notificationAccess",false).put("screenRecognition",false).put("sendingReady",false);
    }

    public static Object counter(Object value) {
        if(value instanceof Byte||value instanceof Short||value instanceof Integer||value instanceof Long) {
            long number=((Number)value).longValue();return number>=0&&number<=Integer.MAX_VALUE?number:JSONObject.NULL;
        }
        if(value instanceof String&&((String)value).matches("[0-9]{1,10}")) {
            try{long number=Long.parseLong((String)value);return number<=Integer.MAX_VALUE?number:JSONObject.NULL;}catch(NumberFormatException ignored){ }
        }
        return JSONObject.NULL;
    }

    private static byte[] readBytes(File file)throws Exception {
        try(InputStream stream=Files.newInputStream(file.toPath(),StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)) {
            ByteArrayOutputStream data=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int count;
            while((count=stream.read(buffer))>0){if(data.size()+count>MAX_BYTES)throw new IOException("post-cache-byte-limit");data.write(buffer,0,count);}return data.toByteArray();
        }
    }
}
