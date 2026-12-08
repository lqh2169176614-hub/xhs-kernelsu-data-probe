package local.xhs.dataprobe;

import java.util.Locale;

/** Keep business-cache diagnostics separate from downloaded application assets. */
public final class ScanScope {
    public static boolean related(String name) {
        String lower=name.toLowerCase(Locale.ROOT);
        return lower.equals("msgdb") || lower.startsWith("msgdb-") || lower.startsWith("hedwig.db") ||
            lower.startsWith("localrelationdb") || lower.startsWith("im_") ||
            lower.contains("notification") || lower.contains("notice") || lower.contains("inbox") ||
            lower.contains("message") || lower.contains("praise") || lower.contains("favorite");
    }

    public static boolean sensitive(String name) {
        return name.toLowerCase(Locale.ROOT).matches(".*(auth|credential|token|cookie|password|secret|session_key|login|device|did_value).*");
    }

    public static boolean selectedMmkv(String name) {
        return related(name) && !sensitive(name) && !name.toLowerCase(Locale.ROOT).endsWith(".crc");
    }

    public static boolean selectedDatabase(String name) {
        String lower=name.toLowerCase(Locale.ROOT);
        if(sensitive(name)||lower.startsWith(".")||lower.matches(".*(-wal|-shm|-journal|\\.(crc|apk|dex|so|zip|png|jpg|jpeg|webp|mp4|mp3))$"))return false;
        return lower.endsWith(".db")||lower.endsWith(".sqlite")||lower.endsWith(".sqlite3")||
            related(name)||!lower.contains(".");
    }

    public static int priority(String relative) {
        String name=relative.substring(relative.lastIndexOf('/')+1);
        if(related(name)&&!sensitive(name))return 0;
        if(relative.startsWith("databases/"))return 1;
        return 2;
    }
}
