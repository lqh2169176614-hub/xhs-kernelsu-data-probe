package local.xhs.dataprobe;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

public final class MainActivity extends Activity {
    private TextView rootStatus, reportText, operationStatus;
    private Button rootButton, scanButton, exportButton,cancelButton;
    private String reportJson = "";
    private boolean busy = false;
    private boolean scanning;
    private static final int SAVE_REPORT = 10;
    private static final int INK = 0xff233a32, MUTED = 0xff77867d, ACCENT = 0xffe8516b;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(0xfff5f8f3);
        getWindow().setNavigationBarColor(0xfff5f8f3);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(24), dp(24), dp(24), dp(32));
        page.setBackgroundColor(0xfff5f8f3);
        scroll.addView(page);
        setContentView(scroll);

        page.addView(text("ON-DEVICE / READ ONLY", 10, MUTED, true));
        TextView title = text("小红书\n本机数据诊断", 29, INK, true);
        title.setPadding(0, dp(9), 0, dp(12)); page.addView(title);
        page.addView(text("确认本地缓存能否作为互动数据来源。", 13, MUTED, false));

        LinearLayout statusCard = card(page);
        statusCard.addView(text("权限与连接", 14, INK, true));
        rootStatus = text("Root 尚未检查", 16, INK, true);
        rootStatus.setPadding(0, dp(14), 0, dp(8)); statusCard.addView(rootStatus);
        statusCard.addView(text("此应用独立在手机运行，不需要电脑连接、USB 调试或 ADB。", 12, MUTED, false));
        rootButton = button("检查 Root", statusCard);
        rootButton.setOnClickListener(v -> runCheck(false));
        scanButton = button("读取小红书缓存结构", statusCard);
        scanButton.setOnClickListener(v -> runCheck(true));
        cancelButton=button("取消本次扫描",statusCard);cancelButton.setEnabled(false);
        cancelButton.setOnClickListener(v -> {
            cancelButton.setEnabled(false);operationStatus.setText("已请求取消扫描…");
            new Thread(()->{
                try{runRoot("touch "+quote(new File(getCacheDir(),"engine/cancel").getPath()),12);}
                catch(Exception error){runOnUiThread(()->operationStatus.setText("取消请求失败："+error.getMessage()));}
            },"cancel-scan").start();
        });
        operationStatus = text("准备就绪", 12, MUTED, false);
        operationStatus.setPadding(0, dp(12), 0, 0); statusCard.addView(operationStatus);

        LinearLayout explanation = card(page);
        explanation.addView(text("读取范围", 14, INK, true));
        explanation.addView(text("从私有临时快照读取表名、字段名和候选表的汇总计数，不提取记录字段值。快照结束后清理，不导出聊天正文或账号凭证。", 12, MUTED, false));
        TextView limit = text("检测到候选缓存，只能说明可能有数据源。它不代表能够实时监听、发送私信，也不代表平台无法检测。", 12, MUTED, false);
        limit.setPadding(0, dp(10), 0, 0); explanation.addView(limit);

        LinearLayout reportCard = card(page);
        reportCard.addView(text("诊断结果", 14, INK, true));
        reportText = text("尚未读取。\n\n首次使用：在 KernelSU → 超级用户中找到「小红书本机数据诊断」，开启 Root 后返回本应用检查。", 12, INK, false);
        reportText.setTextIsSelectable(true);
        reportText.setPadding(0, dp(14), 0, dp(8)); reportCard.addView(reportText);
        exportButton = button("导出结构报告 JSON", reportCard);
        exportButton.setEnabled(false);
        exportButton.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, "xhs-cache-schema.json");
            startActivityForResult(intent, SAVE_REPORT);
        });
        try {
            File previous = new File(getFilesDir(), "schema-report.json");
            if (previous.isFile()) {
                try (InputStream in = openFileInput(previous.getName())) {
                    reportJson = new String(readAll(in), StandardCharsets.UTF_8);
                    showReport(new JSONObject(reportJson), true);
                }
            }
        } catch (Exception ignored) { }
    }

    private void runCheck(boolean scan) {
        if (busy) return;
        scanning=scan;
        setBusy(true);
        operationStatus.setText(scan ? "正在读取本地结构，请保持应用在前台…" : "正在检查 KernelSU 授权…");
        new Thread(() -> {
            try {
                String id = runRoot("id", 12);
                if (!id.contains("uid=0(")) throw new Exception("未获得 Root。请在 KernelSU 中为本应用开启超级用户权限。");
                runOnUiThread(() -> rootStatus.setText("✓ 已取得 Root"));
                if (!scan) {
                    runOnUiThread(() -> operationStatus.setText("Root 可用，可以读取缓存结构。"));
                    return;
                }
                String apk = getApplicationInfo().sourceDir;
                String workspace = new File(getCacheDir(), "engine").getPath();
                String command = "umask 077; mkdir -p " + quote(workspace) + "; rm -f " + quote(workspace + "/cancel") +
                    "; CLASSPATH=" + quote(apk) + " /system/bin/app_process /system/bin local.xhs.dataprobe.RootProbe --workdir " + quote(workspace);
                String output = runRoot(command, 0);
                String marker = "XHS_PROBE_JSON:";
                int start = output.lastIndexOf(marker);
                if (start < 0) throw new Exception("诊断进程未返回结构报告。请确认 KernelSU 授权正常，系统允许启动诊断进程。");
                JSONObject report = new JSONObject(output.substring(start + marker.length()).trim());
                reportJson = report.toString(2);
                try (FileOutputStream file = openFileOutput("schema-report.json", MODE_PRIVATE)) {
                    file.write(reportJson.getBytes(StandardCharsets.UTF_8));
                }
                runOnUiThread(() -> showReport(report, false));
            } catch (Exception error) {
                runOnUiThread(() -> {
                    operationStatus.setText("诊断未完成");
                    reportText.setText(error.getMessage() + "\n\n此诊断不使用 ADB。请在 KernelSU 中授权本应用后再试。");
                });
            } finally { runOnUiThread(() -> setBusy(false)); }
        }, "schema-probe").start();
    }

    private String runRoot(String command, int seconds) throws Exception {
        Process process = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream stream = process.getInputStream()) {
                byte[] chunk = new byte[4096]; int count;
                while ((count = stream.read(chunk)) >= 0) {
                    captured.write(chunk, 0, count);
                }
            } catch (Exception ignored) { }
        });
        reader.start();
        try {
            if (seconds<=0)process.waitFor();
            else if (!process.waitFor(seconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new Exception("Root 命令超时。请检查 KernelSU 授权状态。");
            }
            reader.join();
            String result = new String(captured.toByteArray(), StandardCharsets.UTF_8).trim();
            if (process.exitValue() != 0) throw new Exception("Root 命令执行失败：" + result.substring(0, Math.min(result.length(), 400)));
            return result;
        } finally { if (process.isAlive()) process.destroyForcibly(); }
    }

    private void showReport(JSONObject report, boolean previous) {
        StringBuilder out = new StringBuilder();
        out.append(previous ? "上次保存的报告\n" : "本次诊断完成\n");
        JSONObject kernel = report.optJSONObject("kernelEnvironment");
        if (kernel != null) out.append("内核：").append(kernel.optString("release")).append("\n");
        out.append("扫描状态：").append(report.optString("status")).append("\n");
        if (report.has("error")) out.append("错误：").append(report.optString("error")).append("\n");
        JSONObject difference = report.optJSONObject("difference");
        if (difference != null) out.append(difference.optBoolean("available") ? "相对有效基线变化：" + difference.optInt("count") + " 项\n" : "首次有效扫描将建立变化对比基线\n");
        out.append("已检查文件：").append(report.optInt("filesExamined")).append("\n");
        out.append("SQLite 数据库：").append(report.optInt("sqliteFiles")).append("\n");
        out.append("候选互动缓存：").append(report.optInt("candidateTables")).append(" 张表\n\n");
        out.append(report.optString("conclusion")).append("\n");
        JSONArray databases = report.optJSONArray("databases");
        if (databases != null) for (int i = 0; i < databases.length(); i++) {
            JSONObject db = databases.optJSONObject(i);
            out.append("\n────────────\n").append(db.optString("path")).append("\n");
            if (db.has("error")) { out.append(db.optString("error")).append("\n"); continue; }
            JSONArray tables = db.optJSONArray("tables");
            if (tables != null) for (int j = 0; j < tables.length(); j++) {
                JSONObject table = tables.optJSONObject(j);
                out.append(table.optBoolean("candidate") ? "◇ 候选表 " : "• ").append(table.optString("name")).append("\n");
                JSONArray columns = table.optJSONArray("columns");
                if (columns != null) {
                    for (int k = 0; k < columns.length(); k++) {
                        if (k > 0) out.append(", ");
                        out.append(columns.optString(k));
                    }
                    out.append("\n");
                }
                if (table.has("rowCount")) out.append("汇总记录数：").append(table.optInt("rowCount")).append(table.optBoolean("rowCountCapped") ? "+（已截断）\n" : "\n");
            }
        }
        JSONArray other = report.optJSONArray("otherFileTypes");
        if (other != null && other.length() > 0) {
            out.append("\n非 SQLite 文件（未解密、未读取内容）：\n");
            for (int i = 0; i < other.length(); i++) out.append("• ").append(other.optString(i)).append("\n");
        }
        JSONArray notes = report.optJSONArray("notes");
        if (notes != null) for (int i = 0; i < notes.length(); i++) out.append("\n提示：").append(notes.optString(i));
        reportText.setText(out.toString());
        operationStatus.setText(previous ? "显示历史报告，点击读取可重新检查。" : "报告已保存在本应用，可导出后用于数据接入评估。");
        exportButton.setEnabled(true);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != SAVE_REPORT || result != RESULT_OK || data == null || data.getData() == null) return;
        try (OutputStream stream = getContentResolver().openOutputStream(data.getData())) {
            if (stream == null) throw new Exception("无法创建文件");
            stream.write(reportJson.getBytes(StandardCharsets.UTF_8));
            operationStatus.setText("结构报告已导出。");
        } catch (Exception error) { operationStatus.setText("导出失败：" + error.getMessage()); }
    }

    private void setBusy(boolean value) {
        busy = value; rootButton.setEnabled(!value); scanButton.setEnabled(!value);
        cancelButton.setEnabled(value&&scanning);
        exportButton.setEnabled(!value && !reportJson.isEmpty());
    }
    private String quote(String text) { return "'" + text.replace("'", "'\\''") + "'"; }
    private byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); byte[] buffer = new byte[4096]; int count;
        while ((count = in.read(buffer)) >= 0) bytes.write(buffer, 0, count);
        return bytes.toByteArray();
    }
    private int dp(int n) { return (int)(n * getResources().getDisplayMetrics().density + .5f); }
    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(color);
        view.setLineSpacing(dp(3), 1.15f); if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD); return view;
    }
    private LinearLayout card(LinearLayout page) {
        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL); card.setPadding(dp(20), dp(20), dp(20), dp(20));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable(); bg.setColor(Color.WHITE); bg.setCornerRadius(dp(14)); bg.setStroke(dp(1), 0xffe5ebe1); card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = dp(20); page.addView(card, lp); return card;
    }
    private Button button(String value, LinearLayout parent) {
        Button button = new Button(this); button.setText(value); button.setTextSize(12); button.setAllCaps(false); button.setTextColor(ACCENT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(48)); lp.topMargin = dp(9); parent.addView(button, lp); return button;
    }
}
