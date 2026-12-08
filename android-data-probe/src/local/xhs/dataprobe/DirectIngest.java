package local.xhs.dataprobe;

import org.json.JSONObject;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;

public final class DirectIngest {
    public static void main(String[] args)throws Exception {
        if(args.length!=2||!"--workdir".equals(args[0]))throw new Exception("invalid-direct-ingest-arguments");
        File state=new File(args[1]).getCanonicalFile();if(!state.getPath().equals("/data/adb/modules/xhs_local_data_probe/state"))throw new Exception("invalid-direct-workspace");
        File input=new File(state,"direct-input.log");long position=0;String pending="";
        while(!new File(state,"direct-stop").exists()){
            if(input.isFile())try(RandomAccessFile reader=new RandomAccessFile(input,"r")){
                if(reader.length()<position){position=0;pending="";}reader.seek(position);String line;
                while((line=reader.readLine())!=null){
                    position=reader.getFilePointer();String text=new String(line.getBytes(StandardCharsets.ISO_8859_1),StandardCharsets.UTF_8);
                    if(position==reader.length()&&reader.length()>0){reader.seek(position-1);if(reader.readByte()!='\n'){pending+=text;break;}}
                    text=pending+text;pending="";int start=text.indexOf("XHS_DIRECT_JSON:");if(start<0)continue;
                    try{
                        JSONObject batch=new JSONObject(text.substring(start+16).trim()),config=ReportFiles.read(new File(state,"note-config.json"));
                        if(config==null)throw new Exception("missing-selected-note");
                        JSONObject next=DirectState.advance(ReportFiles.read(new File(state,"direct-state.json")),batch,config);
                        ReportFiles.write(new File(state,"direct-state.json"),next);ReportFiles.write(new File(state,"direct-view.json"),DirectState.display(next));
                    }catch(Exception error){ReportFiles.write(new File(state,"direct-error.json"),new JSONObject().put("error",error.getClass().getSimpleName()+": "+error.getMessage()));}
                }
            }
            Thread.sleep(500);
        }
    }
}
