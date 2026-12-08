package local.xhs.dataprobe;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;

/** Read-only release check. Installation stays with KernelSU Manager. */
public final class CloudUpdate {
    public static final String REPOSITORY="lqh2169176614-hub/xhs-kernelsu-data-probe";
    public static final String ENDPOINT="https://github.com/"+REPOSITORY+"/releases/latest/download/update.json";
    public static void main(String[] args)throws Exception {
        JSONObject result;
        try {
            JSONObject installed=ModuleInfo.inspect(new File("/data/adb/modules/xhs_local_data_probe/module.prop"),new File("/data/adb/modules_update/xhs_local_data_probe/module.prop"));
            String installedCode=installed.optString("installedVersionCode");
            long code=installedCode.matches("[0-9]+")?Long.parseLong(installedCode):0;
            String endpoint=installed.optString("updateJson");if(endpoint.isEmpty())endpoint=ENDPOINT;
            URL source=new URL(endpoint);
            if(!source.getProtocol().equals("https")||!source.getHost().equals("github.com")||source.getUserInfo()!=null||source.getQuery()!=null||source.getRef()!=null||source.getPort()!=-1)throw new Exception("invalid-update-endpoint");
            java.util.regex.Matcher match=java.util.regex.Pattern.compile("/([A-Za-z0-9-]+)/([A-Za-z0-9_.-]+)/releases/latest/download/update\\.json").matcher(source.getPath());
            if(!match.matches())throw new Exception("invalid-update-repository");
            String repository=match.group(1)+"/"+match.group(2);
            HttpsURLConnection connection=(HttpsURLConnection)source.openConnection();
            connection.setConnectTimeout(8000);connection.setReadTimeout(8000);
            connection.setRequestProperty("Cache-Control","no-cache");connection.setRequestProperty("User-Agent","XHS-Local-Module-Update");
            try {
                int status=connection.getResponseCode();if(status!=200)throw new Exception("HTTP "+status);
                try(InputStream input=connection.getInputStream()) {
                    ByteArrayOutputStream data=new ByteArrayOutputStream();byte[] buffer=new byte[4096];int count;
                    while((count=input.read(buffer))!=-1){if(data.size()+count>65536)throw new Exception("update-manifest-invalid-size");data.write(buffer,0,count);}
                    result=validate(new JSONObject(new String(data.toByteArray(),StandardCharsets.UTF_8)),code,repository);
                }
            }finally{connection.disconnect();}
            result.put("installedVersion",installed.optString("installedVersion"));
            result.put("rebootRequired",installed.optBoolean("rebootRequired"));result.put("pendingVersion",installed.optString("pendingVersion"));
        }catch(Exception error){result=new JSONObject().put("status","error").put("remoteUpdateChecked",false).put("error",error.getClass().getSimpleName()+": "+error.getMessage());}
        System.out.println(result);
        System.out.flush();
        // Android networking may leave non-daemon runtime threads after main returns.
        System.exit(0);
    }
    public static JSONObject validate(JSONObject manifest,long installedCode)throws Exception {
        return validate(manifest,installedCode,REPOSITORY);
    }
    public static JSONObject validate(JSONObject manifest,long installedCode,String repository)throws Exception {
        String version=manifest.getString("version");
        if(!version.matches("v[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}"))throw new Exception("invalid-release-version");
        String[] parts=version.substring(1).split("\\.");
        long expected=Long.parseLong(parts[0])*1_000_000+Long.parseLong(parts[1])*1000+Long.parseLong(parts[2]);
        if(manifest.getLong("versionCode")!=expected||expected<=0)throw new Exception("release-version-code-mismatch");
        String zip=manifest.getString("zipUrl"),sha=manifest.getString("sha256");
        String expectedUrl="https://github.com/"+repository+"/releases/download/"+version+"/xhs-kernelsu-data-probe-"+version+".zip";
        if(!zip.equals(expectedUrl)||!sha.matches("[a-f0-9]{64}"))throw new Exception("invalid-release-download");
        return new JSONObject().put("status",expected>installedCode?"update-available":"up-to-date")
            .put("remoteUpdateChecked",true).put("version",version).put("versionCode",expected)
            .put("installedVersionCode",installedCode).put("zipUrl",zip).put("sha256",sha).put("updateJson","https://github.com/"+repository+"/releases/latest/download/update.json");
    }
}
