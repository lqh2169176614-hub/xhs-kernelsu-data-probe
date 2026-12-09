package local.xhs.dataprobe;

import org.json.JSONObject;

/** Keep the phone-side reader attached while the user opts in to the local Wi-Fi service. */
public final class LanReaderStartup {
    private static final long FRESH_HEARTBEAT_MS=15000L;
    private LanReaderStartup() {}

    public static boolean running(JSONObject worker,long now) {
        return worker!=null&&"running".equals(worker.optString("state"))&&
            worker.optLong("updatedEpochMs")>0&&now-worker.optLong("updatedEpochMs")<=FRESH_HEARTBEAT_MS;
    }

    public static boolean shouldStart(boolean hasNote,boolean mainAppRunning,JSONObject worker,boolean autoAttempted,long now) {
        return hasNote&&mainAppRunning&&!autoAttempted&&!running(worker,now);
    }

    public static String waitingMessage(boolean hasNote,boolean mainAppRunning,JSONObject worker,long now) {
        if(running(worker,now))return "点赞/收藏读取运行中，手机每 10 秒检查新互动。";
        if(!hasNote)return "请先在手机模块 WebUI 读取并选择目标笔记。";
        if(!mainAppRunning)return "已开启等待；请在手机打开主账号小红书，随后自动开始读取。";
        return "正在启动点赞/收藏读取，等待首条数据。";
    }
}
