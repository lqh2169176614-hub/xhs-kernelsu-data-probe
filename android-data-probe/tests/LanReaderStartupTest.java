import local.xhs.dataprobe.LanReaderStartup;
import org.json.JSONObject;

public final class LanReaderStartupTest {
    private static int checks;
    private static void check(boolean value,String label){checks++;if(!value)throw new AssertionError(label);}
    public static void main(String[] args)throws Exception {
        long now=100000;
        JSONObject fresh=new JSONObject().put("state","running").put("updatedEpochMs",now-1000);
        JSONObject stale=new JSONObject().put("state","running").put("updatedEpochMs",now-20000);
        check(LanReaderStartup.running(fresh,now),"fresh worker is reported as live");
        check(!LanReaderStartup.running(stale,now),"stale heartbeat is not shown as live");
        check(!LanReaderStartup.shouldStart(false,true,null,false,now),"reader waits for a configured note");
        check(!LanReaderStartup.shouldStart(true,false,null,false,now),"reader waits for the main app");
        check(!LanReaderStartup.shouldStart(true,true,fresh,false,now),"a live reader is not restarted on each Wi-Fi poll");
        check(!LanReaderStartup.shouldStart(true,true,stale,true,now),"an explicit stop is not overridden by automatic restart");
        check(LanReaderStartup.shouldStart(true,true,stale,false,now),"reader starts when prerequisites are ready");
        check(LanReaderStartup.waitingMessage(false,true,null,now).contains("选择目标笔记"),"missing note gets an actionable message");
        check(LanReaderStartup.waitingMessage(true,false,null,now).contains("打开主账号小红书"),"closed app gets an actionable message");
        check(LanReaderStartup.waitingMessage(true,true,fresh,now).contains("10 秒"),"live state explains the polling cadence");
        System.out.println("PASS "+checks+" local Wi-Fi reader autostart checks");
    }
}
