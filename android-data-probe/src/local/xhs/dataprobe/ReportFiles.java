package local.xhs.dataprobe;

import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

public final class ReportFiles {
    public static void write(File file,JSONObject value)throws Exception {
        File parent=file.getCanonicalFile().getParentFile();if(!parent.mkdirs()&&!parent.isDirectory())throw new Exception("state-directory-unavailable");
        File temporary=new File(parent,file.getName()+".tmp");
        Files.write(temporary.toPath(),value.toString().getBytes(StandardCharsets.UTF_8));
        try{Files.move(temporary.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        catch(java.nio.file.AtomicMoveNotSupportedException error){Files.move(temporary.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING);}
    }
    public static JSONObject read(File file){
        try{if(!file.isFile()||file.length()>2_000_000)return null;return new JSONObject(new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8));}
        catch(Exception ignored){return null;}
    }
}
