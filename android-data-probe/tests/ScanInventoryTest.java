import local.xhs.dataprobe.ScanInventory;
import local.xhs.dataprobe.ModuleInfo;
import local.xhs.dataprobe.CloudUpdate;
import org.json.JSONObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

public class ScanInventoryTest {
    private static int checks;
    static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    static void file(Path file)throws Exception{Files.createDirectories(file.getParent());Files.write(file,new byte[16]);}
    static ScanInventory scan(Path root)throws Exception{
        ScanInventory result=new ScanInventory(root.toFile(),()->{});result.scan();return result;
    }
    static void clear(Path root)throws Exception {try(java.util.stream.Stream<Path> paths=Files.walk(root)){for(Path path:(Iterable<Path>)paths.sorted(Comparator.reverseOrder())::iterator)Files.delete(path);}}
    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("xhs-inventory-");
        try {
            for(int index=0;index<500;index++)file(root.resolve("files/resources/bundle-"+index+".apk"));
            for(int index=0;index<500;index++)file(root.resolve("databases/message-resource-"+index+".apk"));
            file(root.resolve("databases/msgDB"));file(root.resolve("databases/msgDB-wal"));file(root.resolve("databases/msgDB-shm"));
            file(root.resolve("files/mmkv/im_kv"));file(root.resolve("files/mmkv/im_kv.crc"));file(root.resolve("files/mmkv/im_kv.CRC"));
            file(root.resolve("databases/login_cache.db"));
            ScanInventory result=scan(root);JSONObject meta=result.summary();
            check(result.files().size()==2&&meta.getInt("selectedSourceFiles")==2,"download resources, SQLite companions and CRC sidecars do not consume source-file slots");
            check(!result.incomplete(),"more than 400 unrelated files cannot make a two-source scan incomplete");
            check(meta.getInt("ignoredFiles")>=504,"ignored in-scope resources and companions are reported");
            check(result.files().get(0).getName().equals("msgDB"),"business databases precede later MMKV caches with the same priority");
        }finally{clear(root);}
        root=Files.createTempDirectory("xhs-inventory-exact-");
        try {
            for(int index=0;index<400;index++)file(root.resolve("databases/cache-"+index+".db"));
            ScanInventory exact=scan(root);
            check(exact.files().size()==400&&!exact.incomplete(),"exactly 400 selected sources do not falsely report overflow");
            file(root.resolve("files/mmkv/im_late"));
            ScanInventory overflow=scan(root);
            check(!overflow.incomplete()&&!overflow.summary().getBoolean("fileLimitReached"),"a 401st source no longer truncates or reports incomplete coverage");
            check(overflow.files().stream().anyMatch(file->file.getName().equals("im_late")),"a business cache discovered after 400 databases is retained");
            check(overflow.files().size()==401&&overflow.summary().getInt("selectedSourceFiles")==401,"every selected source remains queued");
            for(int index=400;index<650;index++)file(root.resolve("databases/cache-"+index+".db"));
            ScanInventory all=scan(root);
            check(all.files().size()==651&&!all.incomplete(),"more than 400 files all remain in a complete scan");
            check(all.summary().isNull("fileLimit")&&all.summary().isNull("entryLimit"),"file and directory quotas are explicitly absent");
            boolean cancelled=false;
            try{new ScanInventory(root.toFile(),()->{throw new Exception("cancelled");}).scan();}catch(Exception expected){cancelled="cancelled".equals(expected.getMessage());}
            check(cancelled,"cancellation propagates without declaring complete inventory");
            final int[] iterations={0};cancelled=false;
            try{new ScanInventory(root.toFile(),()->{if(++iterations[0]>3)throw new java.io.IOException("cancelled-during-enumeration");}).scan();}
            catch(java.io.IOException expected){cancelled="cancelled-during-enumeration".equals(expected.getMessage());}
            check(cancelled,"I/O-based cancellation during enumeration is not swallowed as an unreadable source");
        }finally{clear(root);}
        root=Files.createTempDirectory("xhs-module-info-");
        try {
            Path current=root.resolve("module.prop"),pending=root.resolve("pending.prop");
            String props="id=xhs_local_data_probe\nversion=v0.3.0\nversionCode=3000\n";
            Files.write(current,props.getBytes("UTF-8"));
            JSONObject info=ModuleInfo.inspect(current.toFile(),pending.toFile());
            check(info.getString("installedVersion").equals("v0.3.0")&&!info.getBoolean("updateConfigured"),"module info reports missing cloud config instead of the page's newer version");
            props+="updateJson=https://github.com/alice/module/releases/latest/download/update.json\n";
            Files.write(current,props.getBytes("UTF-8"));
            info=ModuleInfo.inspect(current.toFile(),pending.toFile());
            check(info.getBoolean("updateConfigured")&&!info.getBoolean("remoteUpdateChecked"),"configured update endpoint does not claim phone network access was tested");
            Files.write(pending,"id=xhs_local_data_probe\nversion=v0.4.3\nversionCode=4003\n".getBytes("UTF-8"));
            info=ModuleInfo.inspect(current.toFile(),pending.toFile());
            check(info.getBoolean("rebootRequired")&&info.getString("pendingVersion").equals("v0.4.3"),"pending update is distinct from installed module");
            Files.write(current,"id=other_module\nversion=100\n".getBytes("UTF-8"));
            check(ModuleInfo.inspect(current.toFile(),pending.toFile()).getString("status").equals("metadata-unavailable"),"different module metadata is not shown as this module's installed version");
        }finally{clear(root);}
        JSONObject manifest=new JSONObject().put("version","v0.5.0").put("versionCode",5000)
            .put("zipUrl","https://github.com/"+CloudUpdate.REPOSITORY+"/releases/download/v0.5.0/xhs-kernelsu-data-probe-v0.5.0.zip").put("sha256",new String(new char[64]).replace('\0','a'));
        check(CloudUpdate.validate(manifest,3000).getString("status").equals("update-available"),"old 0.3.0 install detects a newer cloud release");
        check(CloudUpdate.validate(manifest,5000).getString("status").equals("up-to-date"),"same cloud version is not repeatedly offered");
        boolean invalid=false;try{CloudUpdate.validate(new JSONObject(manifest.toString()).put("zipUrl","https://example.com/untrusted.zip"),3000);}catch(Exception expected){invalid=true;}
        check(invalid,"cloud checker rejects downloads outside the configured release");
        invalid=false;try{CloudUpdate.validate(new JSONObject(manifest.toString()).put("versionCode",5001),3000);}catch(Exception expected){invalid=true;}
        check(invalid,"cloud checker rejects mismatched version metadata");
        JSONObject fork=new JSONObject(manifest.toString()).put("zipUrl","https://github.com/alice/fork/releases/download/v0.5.0/xhs-kernelsu-data-probe-v0.5.0.zip");
        check(CloudUpdate.validate(fork,3000,"alice/fork").getString("updateJson").contains("alice/fork"),"cloud checker stays bound to the installed repository configuration");
        System.out.println("PASS "+checks+" inventory, installed-version and cloud checks");
    }
}
