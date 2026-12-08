import local.xhs.dataprobe.ReportView;
import local.xhs.dataprobe.ReportFiles;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

public class ReportViewTest {
    private static int checks;
    static void check(boolean condition,String message){checks++;if(!condition)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception {
        Path state=Files.createTempDirectory("xhs-report-view-");
        try{
            JSONArray columns=new JSONArray();String longName=new String(new char[240]).replace('\0','x');
            for(int index=0;index<27;index++)columns.put("field"+index+longName);
            JSONArray tables=new JSONArray();for(int index=0;index<23;index++)tables.put(new JSONObject().put("name","table"+index).put("columns",columns).put("candidate",true).put("rowCount",50000));
            JSONArray databases=new JSONArray();for(int index=0;index<65;index++)databases.put(new JSONObject().put("path","databases/"+index+".db").put("tables",tables));
            JSONObject report=new JSONObject().put("status","ok").put("createdEpochMs",1000).put("databases",databases).put("filesExamined",651).put("conclusion","test report");
            ReportFiles.write(state.resolve("report.json").toFile(),report);long originalSize=Files.size(state.resolve("report.json"));
            check(originalSize>2_000_000,"regression fixture exceeds the former report byte limit");
            JSONObject summary=ReportView.publish(state.toFile(),report);String revision=summary.getString("viewRevision");Path pages=state.resolve("report-views").resolve(revision);
            check(summary.getInt("databaseCount")==65&&!summary.has("databases"),"initial summary contains counts and no eager database array");
            check(Files.size(state.resolve("view-summary.json"))<16384,"initial bridge payload remains small with a large original report");
            int seen=0;
            for(int page=0;page<4;page++){
                JSONObject items=ReportFiles.read(pages.resolve("databases-"+page+".json").toFile());
                seen+=items.getJSONArray("items").length();check(items.getJSONArray("items").length()<=20,"each database view page has bounded display rows");
                check(items.getJSONArray("items").getJSONObject(0).has("tableCount")&&!items.getJSONArray("items").getJSONObject(0).has("tables"),"database rows do not eagerly include table contents");
            }
            check(seen==65,"paging retains every database instead of reinstating a scan quota");
            JSONObject firstTables=ReportFiles.read(pages.resolve("tables-0-0.json").toFile());
            check(firstTables.getJSONArray("items").length()==10&&firstTables.getBoolean("hasMore"),"table rows are loaded in separate pages");
            JSONObject first=firstTables.getJSONArray("items").getJSONObject(0);
            check(first.getInt("columnCount")==27&&first.getJSONArray("columns").length()==20&&first.getBoolean("columnsPreviewOnly"),"column preview declares that full fields remain in the export");
            check(first.getLong("rowCount")==50000,"display pages retain uncapped exact aggregate counts");
            check(ReportFiles.read(pages.resolve("tables-0-2.json").toFile()).getJSONArray("items").length()==3,"last table page retains records beyond the first page");
            check(Files.size(state.resolve("report.json"))==originalSize&&report.getJSONArray("databases").length()==65,"preparing display pages leaves the original report complete");
            try(java.util.stream.Stream<Path> files=Files.list(pages)){for(Path file:(Iterable<Path>)files::iterator)check(Files.size(file)<131072,"no display page creates a giant bridge response");}
            String oldRevision=revision;
            JSONObject next=ReportView.publish(state.toFile(),new JSONObject().put("databases",new JSONArray()));
            check(!next.getString("viewRevision").equals(oldRevision)&&!Files.exists(pages),"new report revision replaces and cleans old display pages");
            check(Files.exists(state.resolve("report.json")),"display-page cleanup never removes the complete original report");
            System.out.println("PASS "+checks+" large report paging checks");
        }finally{try(java.util.stream.Stream<Path> paths=Files.walk(state)){for(Path path:(Iterable<Path>)paths.sorted(Comparator.reverseOrder())::iterator)Files.delete(path);}}
    }
}
