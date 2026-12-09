import local.xhs.dataprobe.DirectConfig;
import local.xhs.dataprobe.ReportFiles;
import org.json.JSONObject;
import java.io.File;
import java.nio.file.Files;

public final class DirectConfigTest {
    private static int checks;
    private static void check(boolean value,String label){checks++;if(!value)throw new AssertionError(label);}
    private static void rejects(String label,Checked action)throws Exception{boolean failed=false;try{action.run();}catch(Exception expected){failed=true;}check(failed,label);}
    private interface Checked {void run()throws Exception;}
    public static void main(String[] args)throws Exception {
        File state=Files.createTempDirectory("direct-reader-config-").toFile();
        try {
            String owner="a".repeat(24),note="b".repeat(24);
            JSONObject fixed=DirectConfig.configure(state,owner,DirectConfig.MODE_FIXED,note,"10","true","true");
            check(fixed.getString("scopeMode").equals("fixed")&&fixed.getString("noteId").equals(note),"fixed mode stores the selected note");
            JSONObject all=DirectConfig.configure(state,owner,DirectConfig.MODE_ALL,note,"10","true","true");
            check(all.getString("scopeMode").equals("all")&&all.getString("noteId").equals("*"),"all mode uses an explicit all-notes scope");
            check(all.getString("fixedNoteId").equals(note),"all mode keeps the note used to identify the author's account");
            check(DirectConfig.read(state).getString("scopeMode").equals("all"),"saved all mode survives a reader restart");
            JSONObject switched=DirectConfig.setMode(state,DirectConfig.MODE_FIXED);
            check(switched.getString("scopeMode").equals("fixed")&&switched.getString("noteId").equals(note),"desktop mode switch returns to the last fixed note");
            rejects("invalid mode is rejected",()->DirectConfig.configure(state,owner,"everyone",note,"10","true","true"));
            rejects("all mode requires a valid account anchor note",()->DirectConfig.configure(state,owner,"all","*","10","true","true"));
            rejects("interval below the realtime-safe minimum is rejected",()->DirectConfig.configure(state,owner,"fixed",note,"9","true","true"));
            rejects("both interaction kinds cannot be disabled",()->DirectConfig.configure(state,owner,"fixed",note,"10","false","false"));
            JSONObject legacy=new JSONObject().put("ownerId",owner).put("noteId",note).put("pollSeconds",15).put("likes",true).put("favorites",true);
            ReportFiles.write(new File(state,"note-config.json"),legacy);
            new File(state,"direct-config.json").delete();
            check(DirectConfig.read(state).getString("scopeMode").equals("fixed"),"v0.7 legacy config migrates as fixed mode");
            System.out.println("PASS "+checks+" fixed/all reader configuration checks");
        } finally {
            for(File child:state.listFiles())child.delete();state.delete();
        }
    }
}
