import local.xhs.dataprobe.Snapshot;
import local.xhs.dataprobe.ReportDiff;
import local.xhs.dataprobe.ReportFiles;
import local.xhs.dataprobe.ScanScope;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Arrays;

public class ProbeCoreTest {
    private static int checks=0;
    static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    static void fails(Throwing action,String message)throws Exception{boolean failed=false;try{action.run();}catch(Exception error){failed=true;}check(failed,message);}
    interface Throwing{void run()throws Exception;}
    static byte[] digest(File file)throws Exception{return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file.toPath()));}
    static JSONObject report(String status,long rows)throws Exception{
        JSONObject table=new JSONObject().put("name","interaction").put("candidate",true).put("rowCount",rows).put("rowCountCapped",false).put("columns",new JSONArray().put("actor_id").put("event_type"));
        JSONObject db=new JSONObject().put("path","databases/events.db").put("tables",new JSONArray().put(table));
        return new JSONObject().put("format","xhs-schema-probe/2").put("sourceId","com.xingin.xhs:user0").put("status",status).put("createdEpochMs",100).put("databases",new JSONArray().put(db));
    }
    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("xhs-probe-test-");File base=temp.resolve("source").toFile(),work=temp.resolve("work").toFile();base.mkdir();work.mkdir();
        try{
            File source=new File(base,"events.db"),wal=new File(base,"events.db-wal");byte[] bytes=new byte[4096];System.arraycopy("SQLite format 3\0".getBytes("UTF-8"),0,bytes,0,16);bytes[27]=5;
            Files.write(source.toPath(),bytes);Files.write(wal.toPath(),new byte[]{1,2,3,4});byte[] original=digest(source),originalWal=digest(wal);
            File snapshot;
            try(Snapshot s=Snapshot.capture(source,base,work,8192)){
                snapshot=s.database;check(s.database.isFile(),"snapshot exists");check(s.walSize==4,"WAL included");check(s.changeCounter==5,"header counter decoded");
                check(Arrays.equals(original,digest(snapshot)),"copied main bytes match");
                Files.write(snapshot.toPath(),new byte[]{9});check(Arrays.equals(original,digest(source)),"private snapshot changes do not modify source");
            }
            check(!snapshot.exists(),"private snapshot removed after close");check(Arrays.equals(original,digest(source)),"source main preserved");check(Arrays.equals(originalWal,digest(wal)),"source WAL preserved");check(!new File(base,"events.db-shm").exists(),"no source SHM created");
            fails(()->Snapshot.capture(source,base,work,64),"size limit enforced");
            File outside=new File(temp.toFile(),"outside.db");Files.write(outside.toPath(),bytes);
            fails(()->Snapshot.capture(outside,base,work,8192),"source cannot escape package");
            fails(()->Snapshot.capture(source,base,new File(base,"scratch"),8192),"workspace cannot be inside source");
            fails(()->Snapshot.removePrivate(base,work),"cleanup cannot delete source");check(source.exists(),"guard preserved source");
            JSONObject first=ReportDiff.compare(null,report("ok",1));check(!first.getBoolean("available"),"first scan is baseline only");
            JSONObject count=ReportDiff.compare(report("ok",1),report("ok",2));check(count.getInt("count")==1,"aggregate count difference detected");check(count.getJSONArray("changes").getJSONObject(0).getString("kind").equals("candidate-count-changed"),"difference does not masquerade as a user event");
            JSONObject empty=report("partial",0).put("databases",new JSONArray());JSONObject partial=ReportDiff.compare(report("ok",1),empty);
            check(partial.getInt("count")==0,"partial report cannot declare databases removed");check(!partial.getBoolean("complete"),"partial coverage marked");
            check(!ReportDiff.compare(report("partial",1),report("ok",2)).getBoolean("available"),"partial scan cannot serve as baseline");
            JSONObject different=report("ok",1).put("sourceId","another-package");check(!ReportDiff.compare(report("ok",1),different).getBoolean("available"),"source mismatch not compared");
            check(!ReportDiff.compare(report("ok",1),report("ok",1).put("scopeRevision","filtered-source-inventory/3")).getBoolean("available"),"updated scan scope does not report excluded files as removed data");
            File state=new File(work,"status.json");ReportFiles.write(state,new JSONObject().put("state","running"));check("running".equals(ReportFiles.read(state).getString("state")),"atomic report persisted");
            ReportFiles.write(state,new JSONObject().put("state","ok"));check("ok".equals(ReportFiles.read(state).getString("state")),"atomic report replaced");
            String large=new String(new char[2_100_000]).replace('\0','x');
            ReportFiles.write(state,new JSONObject().put("escaped","line\nquote\"slash\\").put("nested",new JSONArray().put(new JSONObject().put("ok",true)).put(JSONObject.NULL)).put("payload",large));
            JSONObject reloaded=ReportFiles.read(state);
            check(reloaded!=null&&reloaded.getString("payload").length()==large.length(),"reports larger than the former 2 MB cap remain readable");
            check(reloaded.getString("escaped").equals("line\nquote\"slash\\")&&reloaded.getJSONArray("nested").isNull(1),"streamed reports preserve escaping and nested null values");
            final int[] copyChecks={0};
            try(Snapshot full=Snapshot.capture(source,base,work,()->{copyChecks[0]++;})){check(full.bytes==source.length()+wal.length(),"unlimited snapshot copies the complete current source");}
            check(copyChecks[0]>0,"unlimited snapshot remains cancellable during copying");
            boolean copyCancelled=false;
            try{Snapshot.capture(source,base,work,()->{throw new java.io.IOException("cancelled-copy");});}catch(java.io.IOException expected){copyCancelled="cancelled-copy".equals(expected.getMessage());}
            check(copyCancelled&&new File(work,"snapshots").list().length==0,"cancellation during snapshot capture cleans private copies");
            Files.write(state.toPath(),"invalid".getBytes("UTF-8"));check(ReportFiles.read(state)==null,"malformed report rejected");
            check(ScanScope.related("msgDB"),"extensionless message store is reported");
            check(ScanScope.related("hedwig.db"),"non-SQLite messaging store is reported");
            check(!ScanScope.selectedMmkv("notification_authorization"),"authorization cache excluded");
            check(!ScanScope.selectedMmkv("login_user_info_kv"),"login cache excluded");
            check(!ScanScope.selectedMmkv("notification_frequency.crc"),"MMKV sidecar excluded");
            check(ScanScope.selectedMmkv("im_badge_cache_test"),"business metadata selected");
            check(ScanScope.priority("databases/msgDB")<ScanScope.priority("databases/advert_emitter.sqlite"),"message diagnostics prioritized over advertising cache");
            JSONObject previousCache=report("ok",1).put("opaqueCaches",new JSONArray().put(new JSONObject().put("path","databases/msgDB").put("sizeBytes",1024).put("modifiedMs",10)));
            JSONObject currentCache=report("ok",1).put("opaqueCaches",new JSONArray().put(new JSONObject().put("path","databases/msgDB").put("sizeBytes",1024).put("modifiedMs",20)));
            JSONObject cacheDiff=ReportDiff.compare(previousCache,currentCache);check(cacheDiff.getInt("count")==1,"opaque cache changes detected without decoding records");
            check(cacheDiff.getJSONArray("changes").getJSONObject(0).getString("kind").equals("opaque-cache-metadata-changed"),"opaque change is not a decoded interaction");
            JSONObject walPrevious=report("ok",1).put("opaqueCaches",new JSONArray().put(new JSONObject().put("path","databases/msgDB").put("sizeBytes",1024).put("modifiedMs",10).put("walSizeBytes",100)));
            JSONObject walCurrent=report("ok",1).put("opaqueCaches",new JSONArray().put(new JSONObject().put("path","databases/msgDB").put("sizeBytes",1024).put("modifiedMs",10).put("walSizeBytes",200)));
            check(ReportDiff.compare(walPrevious,walCurrent).getInt("count")==1,"encrypted WAL-only metadata changes detected");
            System.out.println("PASS "+checks+" root-data core checks");
        }finally{Files.walk(temp).sorted(java.util.Comparator.reverseOrder()).forEach(p->{try{Files.delete(p);}catch(Exception ignored){}});}
    }
}
