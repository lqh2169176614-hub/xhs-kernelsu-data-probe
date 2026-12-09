package local.xhs.dataprobe;

import org.json.JSONObject;
import java.io.File;
import java.io.IOException;

/** The automatic interaction reader owns a scope config separate from note-counter sampling. */
public final class DirectConfig {
    public static final String MODE_FIXED="fixed";
    public static final String MODE_ALL="all";
    public static final String ALL_NOTES="*";
    private DirectConfig() {}

    public static JSONObject read(File state) {
        JSONObject current=ReportFiles.read(new File(state,"direct-config.json"));
        if(valid(current))return current;
        JSONObject legacy=ReportFiles.read(new File(state,"note-config.json"));
        if(legacy==null||!NoteCache.validId(legacy.optString("ownerId"))||!NoteCache.validId(legacy.optString("noteId")))return null;
        try {return new JSONObject(legacy.toString()).put("scopeMode",MODE_FIXED).put("fixedNoteId",legacy.optString("noteId"));}
        catch(Exception ignored){return null;}
    }

    public static boolean valid(JSONObject config) {
        if(config==null||!NoteCache.validId(config.optString("ownerId")))return false;
        String mode=config.optString("scopeMode",MODE_FIXED),note=config.optString("noteId");
        if(MODE_FIXED.equals(mode))return NoteCache.validId(note);
        return MODE_ALL.equals(mode)&&ALL_NOTES.equals(note)&&NoteCache.validId(config.optString("fixedNoteId"));
    }

    public static void main(String[] args) {
        try {
            if(args.length<3||!"--workdir".equals(args[0]))throw new IOException("invalid-direct-config-arguments");
            File state=new File(args[1]).getCanonicalFile();
            if(!"/data/adb/modules/xhs_local_data_probe/state".equals(state.getPath()))throw new IOException("invalid-direct-config-workspace");
            JSONObject result;
            if("configure".equals(args[2])) {
                if(args.length!=9)throw new IOException("invalid-direct-config-arguments");
                result=configure(state,args[3],args[4],args[5],args[6],args[7],args[8]);
            }else if("current".equals(args[2])&&args.length==3) {
                result=read(state);if(result==null)throw new IOException("select-a-note-in-phone-module-first");
            }else throw new IOException("unsupported-direct-config-operation");
            System.out.println(result);
        }catch(Exception error){System.err.println(error.getClass().getSimpleName()+": "+error.getMessage());System.exit(1);}
    }

    public static JSONObject configure(File state,String owner,String mode,String note,String seconds,String likes,String favorites)throws Exception {
        if(!NoteCache.validId(owner)||!(MODE_FIXED.equals(mode)||MODE_ALL.equals(mode))||!NoteCache.validId(note)||
            seconds==null||!seconds.matches("[0-9]{1,3}")||!"true".equals(likes)&&!"false".equals(likes)||
            !"true".equals(favorites)&&!"false".equals(favorites))throw new IOException("invalid-direct-reader-config");
        int interval=Integer.parseInt(seconds);if(interval<10||interval>300)throw new IOException("direct-reader-interval-must-be-10-to-300");
        if("false".equals(likes)&&"false".equals(favorites))throw new IOException("select-likes-or-favorites");
        String selected=MODE_FIXED.equals(mode)?note:ALL_NOTES;
        JSONObject existing=read(state);
        if(existing!=null&&owner.equals(existing.optString("ownerId"))&&selected.equals(existing.optString("noteId"))&&
            (MODE_ALL.equals(mode)||note.equals(existing.optString("fixedNoteId")))&&
            mode.equals(existing.optString("scopeMode",MODE_FIXED))&&interval==existing.optInt("pollSeconds",15)&&
            Boolean.parseBoolean(likes)==existing.optBoolean("likes",true)&&Boolean.parseBoolean(favorites)==existing.optBoolean("favorites",true))return existing;
        JSONObject config=new JSONObject().put("ownerId",owner).put("scopeMode",mode).put("noteId",selected)
            .put("fixedNoteId",note).put("pollSeconds",interval).put("likes",Boolean.parseBoolean(likes))
            .put("favorites",Boolean.parseBoolean(favorites)).put("configuredEpochMs",System.currentTimeMillis());
        ReportFiles.write(new File(state,"direct-config.json"),config);return config;
    }

    public static JSONObject setMode(File state,String mode)throws Exception {
        if(!MODE_FIXED.equals(mode)&&!MODE_ALL.equals(mode))throw new IOException("invalid-direct-reader-mode");
        JSONObject current=read(state);if(current==null)throw new IOException("select-a-note-in-phone-module-first");
        String owner=current.optString("ownerId"),fixed=current.optString("fixedNoteId");
        if(!NoteCache.validId(fixed))fixed=current.optString("noteId");
        if(!NoteCache.validId(fixed))throw new IOException("fixed-note-required-for-mode-switch");
        return configure(state,owner,mode,fixed,String.valueOf(current.optInt("pollSeconds",15)),
            String.valueOf(current.optBoolean("likes",true)),String.valueOf(current.optBoolean("favorites",true)));
    }
}
