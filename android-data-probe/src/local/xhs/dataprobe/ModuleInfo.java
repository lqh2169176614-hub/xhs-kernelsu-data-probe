package local.xhs.dataprobe;

import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/** Report the installed metadata, separately from the version of an open WebUI page. */
public final class ModuleInfo {
    private static final String ID="xhs_local_data_probe";
    public static void main(String[] args)throws Exception {
        System.out.println(inspect(new File("/data/adb/modules/"+ID+"/module.prop"),new File("/data/adb/modules_update/"+ID+"/module.prop")));
    }
    public static JSONObject inspect(File installed,File pending)throws Exception {
        Map<String,String> current=read(installed),staged=read(pending);
        boolean valid=ID.equals(current.get("id")),hasUpdate=valid&&current.getOrDefault("updateJson","").startsWith("https://");
        boolean reboot=ID.equals(staged.get("id"))&&!staged.getOrDefault("versionCode","").equals(current.getOrDefault("versionCode",""));
        return new JSONObject().put("status",valid?"ok":"metadata-unavailable")
            .put("installedVersion",valid?current.getOrDefault("version",""):"")
            .put("installedVersionCode",valid?current.getOrDefault("versionCode",""):"")
            .put("updateConfigured",hasUpdate).put("updateJson",valid?current.getOrDefault("updateJson",""):"")
            .put("rebootRequired",reboot).put("pendingVersion",reboot?staged.getOrDefault("version",""):"")
            .put("remoteUpdateChecked",false);
    }
    private static Map<String,String> read(File source)throws Exception {
        Map<String,String> values=new HashMap<>();
        if(!source.isFile()||source.length()>16384)return values;
        for(String line:new String(Files.readAllBytes(source.toPath()),StandardCharsets.UTF_8).split("\n")) {
            int equals=line.indexOf('=');if(equals<1)continue;
            String key=line.substring(0,equals).trim(),value=line.substring(equals+1).trim();
            if(key.matches("id|version|versionCode|updateJson")&&value.length()<=512)values.put(key,value);
        }
        return values;
    }
}
