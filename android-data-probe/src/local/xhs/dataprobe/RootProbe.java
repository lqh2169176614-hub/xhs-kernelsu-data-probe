package local.xhs.dataprobe;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** KernelSU-authorized metadata reader. Original databases are never passed to SQLite. */
public final class RootProbe {
    private static final String SOURCE="/data/user/0/com.xingin.xhs";
    private static final long TOTAL_BYTES=128L*1024*1024,FILE_BYTES=64L*1024*1024;
    private final Set<String> visited=new HashSet<>();
    private final JSONObject report=new JSONObject();
    private final JSONArray databases=new JSONArray(),notes=new JSONArray(),other=new JSONArray(),opaque=new JSONArray();
    private File base,work;private boolean partial;private long copied,deadline;private int examined,sqliteFiles,candidates;

    public static void main(String[] args) {
        Thread watchdog=new Thread(()->{try{Thread.sleep(50000);Runtime.getRuntime().halt(124);}catch(InterruptedException ignored){}} ,"scan-deadline");
        watchdog.setDaemon(true);watchdog.start();
        RootProbe probe=new RootProbe();probe.run(args);
        System.out.println("XHS_PROBE_JSON:"+probe.report.toString());
    }

    private void run(String[] args) {
        String state="error";
        try {
            report.put("format","xhs-schema-probe/2");report.put("sourceId","com.xingin.xhs:user0");
            report.put("createdEpochMs",System.currentTimeMillis());report.put("kernelEnvironment",kernelEnvironment());
            report.put("source","local-files-under-kernelsu-authorization");report.put("accessMode","private-snapshot-schema-and-aggregate-counts");
            report.put("recordValuesExtracted",false);report.put("networkUsed",false);report.put("sendsMessages",false);
            report.put("databases",databases);report.put("notes",notes);report.put("otherFileTypes",other);
            report.put("opaqueCaches",opaque);
            report.put("interactionCapability",new JSONObject().put("ready",false).put("sendingReady",false)
                .put("reason","metadata-only-diagnostic; actor, note and action data are not yet available"));
            work=workspace(args);if(!work.mkdirs()&&!work.isDirectory())throw new IOException("state-directory-unavailable");
            deadline=System.nanoTime()+40_000_000_000L;
            base=new File(SOURCE).getCanonicalFile();
            if(!base.isDirectory()||!base.canRead())throw new IOException("xhs-user0-data-unavailable");
            cleanOrphans();status("collect",0);
            List<File> files=new ArrayList<>();collect(new File(base,"databases"),files,2);collect(new File(base,"files/mmkv"),files,0);
            files.sort(Comparator.comparingInt(file->ScanScope.priority(relative(file))));
            report.put("scanScope","databases and selected business-related MMKV files; downloaded code/assets excluded");
            if(files.size()>=400){partial=true;notes.put("达到 400 个文件扫描上限");}
            for(File file:files) {
                check();String name=file.getName().toLowerCase(Locale.ROOT);
                if(name.endsWith("-wal")||name.endsWith("-shm")||name.endsWith("-journal"))continue;
                if(file.length()<16)continue;
                examined++;status("snapshot",examined);
                if(!sqliteHeader(file)) {
                    if(other.length()<40&&(name.endsWith(".db")||ScanScope.related(name)))other.put(relative(file));
                    if(opaque.length()<40&&ScanScope.related(name)&&!ScanScope.sensitive(name)) {
                        JSONObject cache=new JSONObject();cache.put("path",relative(file));cache.put("sizeBytes",file.length());cache.put("modifiedMs",file.lastModified());
                        File wal=new File(file.getPath()+"-wal").getCanonicalFile();
                        if(Snapshot.inside(wal,base)&&wal.isFile()){cache.put("walSizeBytes",wal.length());cache.put("walModifiedMs",wal.lastModified());}
                        String type=relative(file).startsWith("files/mmkv/")?"mmkv-not-decoded":"non-sqlite-possibly-encrypted";
                        cache.put("format",type);cache.put("eventDecodingReady",false);opaque.put(cache);
                    }
                    continue;
                }
                if(sqliteFiles>=24){partial=true;notes.put("达到 24 个数据库上限");break;}
                if(file.length()>FILE_BYTES||copied>=TOTAL_BYTES){partial=true;notes.put("缓存超出临时快照大小限制："+relative(file));continue;}
                sqliteFiles++;
                JSONObject db=inspect(file);
                if(databases.toString().length()+db.toString().length()>1_200_000){partial=true;notes.put("达到报告大小上限");break;}
                databases.put(db);
            }
            state=partial?"partial":"ok";
            report.put("conclusion",opaque.length()>0?"发现非 SQLite 消息库或 MMKV 缓存，尚未解码为用户、笔记及互动事件；不能据此自动私信。":
                candidates>0?"发现候选消息/互动缓存，可结合两次扫描对比。尚未识别具体点赞/收藏事件。":"本次未找到明确候选表；其他目录、格式和未同步数据不在此结论范围内。");
        } catch(Cancelled error) {state="cancelled";put("error","scan-cancelled");}
          catch(BudgetExceeded error) {state="partial";notes.put("达到 40 秒扫描时限，未更新有效基线");}
          catch(Exception error) {put("error",error.getClass().getSimpleName()+": "+safe(error.getMessage()));}
        put("status",state);put("filesExamined",examined);put("sqliteFiles",sqliteFiles);put("candidateTables",candidates);
        put("snapshotBytesCopied",copied);put("finishedEpochMs",System.currentTimeMillis());
        if(work!=null)try {
            JSONObject previous=ReportFiles.read(new File(work,"baseline.json"));
            report.put("difference",ReportDiff.compare(previous,report));
            ReportFiles.write(new File(work,"report.json"),report);
            if("ok".equals(state))ReportFiles.write(new File(work,"baseline.json"),report);
            JSONObject done=new JSONObject();done.put("state",state);done.put("phase","finished");done.put("updatedEpochMs",System.currentTimeMillis());
            done.put("filesExamined",examined);done.put("error",report.optString("error"));
            ReportFiles.write(new File(work,"status.json"),done);
        }catch(Exception error){put("persistenceError",safe(error.getMessage()));}
    }

    private JSONObject inspect(File file)throws Exception {
        JSONObject db=new JSONObject();db.put("path",relative(file));
        try(Snapshot snapshot=Snapshot.capture(file,base,work,Math.min(FILE_BYTES,TOTAL_BYTES-copied))) {
            copied+=snapshot.bytes;check();
            JSONObject metadata=new JSONObject();metadata.put("sizeBytes",snapshot.sourceSize);metadata.put("modifiedMs",snapshot.sourceModified);
            metadata.put("walSizeBytes",snapshot.walSize);metadata.put("walModifiedMs",snapshot.walModified);metadata.put("changeCounter",snapshot.changeCounter);
            db.put("sourceMetadata",metadata);db.put("snapshotStability","file metadata and header/tail samples unchanged during copy; best effort");
            SQLiteDatabase database=null;
            try {
                database=SQLiteDatabase.openDatabase(snapshot.database.getPath(),null,SQLiteDatabase.OPEN_READONLY|SQLiteDatabase.NO_LOCALIZED_COLLATORS,corrupt->{ });
                if(!database.isReadOnly())throw new IOException("snapshot-not-readonly");
                JSONArray tables=new JSONArray();
                try(Cursor names=database.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name LIMIT 61",null)) {
                    while(names.moveToNext()) {
                        check();if(tables.length()>=60){partial=true;db.put("tablesTruncated",true);break;}
                        String tableName=names.getString(0);if(tableName.length()>256){partial=true;continue;}
                        status("schema",examined);JSONObject table=new JSONObject();table.put("name",tableName);
                        JSONArray columns=new JSONArray();List<String> columnNames=new ArrayList<>();
                        try(Cursor fields=database.rawQuery("PRAGMA table_info("+identifier(tableName)+")",null)) {
                            int column=fields.getColumnIndexOrThrow("name");
                            while(fields.moveToNext()) {
                                if(columns.length()>=80){partial=true;table.put("columnsTruncated",true);break;}
                                String field=fields.getString(column);if(field.length()>256){partial=true;continue;}columns.put(field);columnNames.add(field);
                            }
                        }
                        table.put("columns",columns);boolean candidate=candidate(tableName,columnNames);table.put("candidate",candidate);
                        if(candidate) {
                            candidates++;check();
                            try(Cursor count=database.rawQuery("SELECT count(*) FROM (SELECT 1 FROM "+identifier(tableName)+" LIMIT 10001)",null)) {
                                if(count.moveToFirst()){long rows=count.getLong(0);table.put("rowCount",Math.min(rows,10000));table.put("rowCountCapped",rows>10000);table.put("hasRows",rows>0);}
                            }catch(Exception error){partial=true;table.put("rowCheckError",error.getClass().getSimpleName());}
                        }
                        tables.put(table);
                    }
                }
                db.put("tables",tables);
            }finally{if(database!=null)database.close();}
        }catch(Cancelled|BudgetExceeded error){throw error;}
         catch(Exception error){partial=true;db.put("error",error.getClass().getSimpleName()+": "+safe(error.getMessage()));}
        return db;
    }

    private void collect(File directory,List<File> files,int depth)throws Exception {
        check();if(depth<0||files.size()>=400)return;File actual=directory.getCanonicalFile();
        if(!Snapshot.inside(actual,base)||!actual.isDirectory()||!visited.add(actual.getPath()))return;
        File[] list=actual.listFiles();if(list==null){partial=true;return;}Arrays.sort(list,Comparator.comparing(File::getName));
        for(File file:list){check();File resolved=file.getCanonicalFile();if(!Snapshot.inside(resolved,base))continue;
            if(relative(resolved).startsWith("files/mmkv/")&&!ScanScope.selectedMmkv(resolved.getName()))continue;
            if(resolved.isDirectory())collect(resolved,files,depth-1);else if(resolved.isFile())files.add(resolved);if(files.size()>=400)return;}
    }
    private void check()throws Exception{if(work!=null&&new File(work,"cancel").exists())throw new Cancelled();if(deadline>0&&System.nanoTime()>deadline)throw new BudgetExceeded();}
    private void status(String phase,int count)throws Exception {
        JSONObject value=new JSONObject();value.put("state","running");value.put("phase",phase);value.put("filesExamined",count);value.put("updatedEpochMs",System.currentTimeMillis());ReportFiles.write(new File(work,"status.json"),value);
    }
    private void cleanOrphans()throws Exception {
        File root=new File(work,"snapshots");File[] entries=root.listFiles();if(entries!=null)for(File item:entries)if(item.getName().startsWith("scan-"))Snapshot.removePrivate(item,root);
    }
    private File workspace(String[] args)throws Exception {
        if(args.length!=2||!"--workdir".equals(args[0]))throw new IOException("expected --workdir");
        File path=new File(args[1]).getCanonicalFile();
        boolean allowed=path.equals(new File("/data/adb/modules/xhs_local_data_probe/state").getCanonicalFile())||
            path.equals(new File("/data/user/0/local.xhs.dataprobe/cache/engine").getCanonicalFile());
        if(!allowed||Snapshot.inside(path,new File(SOURCE)))throw new IOException("invalid-private-workspace");return path;
    }
    private String relative(File file){try{return file.getCanonicalPath().substring(base.getCanonicalPath().length()+1);}catch(Exception error){return file.getName();}}
    private void put(String key,Object value){try{report.put(key,value);}catch(Exception ignored){}}
    private static String safe(String message){if(message==null)return "unavailable";return message.length()>200?message.substring(0,200):message;}
    private static boolean sqliteHeader(File file)throws Exception{byte[] header=new byte[16];try(InputStream in=java.nio.file.Files.newInputStream(file.toPath(),java.nio.file.StandardOpenOption.READ,java.nio.file.LinkOption.NOFOLLOW_LINKS)){if(in.read(header)!=16)return false;}return Arrays.equals(header,new byte[]{83,81,76,105,116,101,32,102,111,114,109,97,116,32,51,0});}
    private static String identifier(String value){return "\""+value.replace("\"","\"\"")+"\"";}
    private static boolean candidate(String table,List<String> columns){
        String lower=table.toLowerCase(Locale.ROOT);if(lower.matches(".*(auth|credential|token|cookie|password|secret|session_key).*"))return false;
        if(lower.matches(".*(notification|notify|notice|interaction|praise|favorite|favourite|like_event|message|inbox).*"))return true;
        boolean actor=false,note=false,event=false;for(String column:columns){String c=column.toLowerCase(Locale.ROOT);actor|=c.matches(".*(user_?id|actor|sender|from_?uid|liker).*");note|=c.matches(".*(note_?id|item_?id|target_?id).*");event|=c.matches(".*(event_?type|action_?type|notification_?type).*");}return actor&&note&&event;
    }
    private static final class Cancelled extends Exception { }
    private static final class BudgetExceeded extends Exception { }

    private static JSONObject kernelEnvironment()throws Exception {
        JSONObject result=new JSONObject();result.put("release",readSmallFile("/proc/sys/kernel/osrelease",8192));result.put("version",readSmallFile("/proc/version",16384));result.put("selinux",readSmallFile("/sys/fs/selinux/enforce",16));
        JSONObject config=new JSONObject();Set<String> wanted=new HashSet<>(Arrays.asList("CONFIG_MODULES","CONFIG_MODULE_UNLOAD","CONFIG_MODVERSIONS","CONFIG_MODULE_SIG","CONFIG_MODULE_SIG_FORCE","CONFIG_IKCONFIG","CONFIG_IKCONFIG_PROC","CONFIG_KSU","CONFIG_LOCALVERSION"));
        File file=new File("/proc/config.gz");if(file.isFile()&&file.canRead())try(BufferedReader reader=new BufferedReader(new InputStreamReader(new GZIPInputStream(new FileInputStream(file)),StandardCharsets.UTF_8))){
            String line;int bytes=0;while((line=reader.readLine())!=null&&bytes<2_000_000){bytes+=line.length();int equal=line.indexOf('=');if(equal>0&&wanted.contains(line.substring(0,equal)))config.put(line.substring(0,equal),line.substring(equal+1));else if(line.startsWith("# CONFIG_")&&line.endsWith(" is not set")){String key=line.substring(2,line.length()-11);if(wanted.contains(key))config.put(key,"n");}}
        }catch(Exception ignored){result.put("configNote","内核配置读取不完整");}else result.put("configNote","未提供 /proc/config.gz，LKM 兼容性未确认");
        result.put("config",config);result.put("newKernelModuleLoaded",false);result.put("lkmAssessment","仅收集兼容信息；新的 LKM 仍需匹配源码、配置与签名策略");return result;
    }
    private static String readSmallFile(String path,int limit){try(FileInputStream in=new FileInputStream(path)){ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buffer=new byte[1024];int count;while((count=in.read(buffer))>0){if(bytes.size()+count>limit)break;bytes.write(buffer,0,count);}return new String(bytes.toByteArray(),StandardCharsets.UTF_8).trim();}catch(Exception ignored){return "unavailable";}}
}
