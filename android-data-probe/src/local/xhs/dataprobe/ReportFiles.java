package local.xhs.dataprobe;

import org.json.JSONObject;
import java.io.File;
import java.io.Writer;
import java.util.Iterator;
import org.json.JSONArray;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

public final class ReportFiles {
    public static void write(File file,JSONObject value)throws Exception {
        File parent=file.getCanonicalFile().getParentFile();if(!parent.mkdirs()&&!parent.isDirectory())throw new Exception("state-directory-unavailable");
        File temporary=new File(parent,file.getName()+".tmp");
        try(Writer output=Files.newBufferedWriter(temporary.toPath(),StandardCharsets.UTF_8)){writeJson(output,value);}
        try{Files.move(temporary.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        catch(java.nio.file.AtomicMoveNotSupportedException error){Files.move(temporary.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING);}
    }
    public static JSONObject read(File file){
        try{if(!file.isFile())return null;return new JSONObject(new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8));}
        catch(Exception ignored){return null;}
    }
    public static void writeJson(Writer output,Object value)throws Exception {
        if(value==null||value==JSONObject.NULL)output.write("null");
        else if(value instanceof JSONObject){
            output.write('{');Iterator<String> keys=((JSONObject)value).keys();boolean first=true;
            while(keys.hasNext()){
                String key=keys.next();if(!first)output.write(',');first=false;
                output.write(JSONObject.quote(key));output.write(':');writeJson(output,((JSONObject)value).get(key));
            }
            output.write('}');
        }else if(value instanceof JSONArray){
            output.write('[');JSONArray array=(JSONArray)value;
            for(int index=0;index<array.length();index++){if(index>0)output.write(',');writeJson(output,array.get(index));}
            output.write(']');
        }else if(value instanceof Number)output.write(JSONObject.numberToString((Number)value));
        else if(value instanceof Boolean)output.write(value.toString());
        else output.write(JSONObject.quote(String.valueOf(value)));
    }
}
