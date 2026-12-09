package local.xhs.dataprobe;

import android.os.Build;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Opt-in, private-network-only encrypted control endpoint for the desktop console. */
public final class LanConsole {
    public static final int PORT=39121;
    private static final String MODULE="/data/adb/modules/xhs_local_data_probe";
    private static final String STATE=MODULE+"/state";
    private static final int MAX_BODY=65536;
    private static final long REQUEST_WINDOW_MS=300000L;
    private final File state=new File(STATE);
    private final File stopFile=new File(state,"lan-stop");
    private final File keyFile=new File(state,"lan-key");
    private final File serverFile=new File(state,"lan-server.json");
    private final File readerAutoAttemptedFile=new File(state,"lan-reader-auto-attempted");
    private final SecureRandom random=new SecureRandom();
    private final Map<String,Long> consumedNonces=new ConcurrentHashMap<>();
    private byte[] key;
    private List<Subnet> localSubnets=Collections.emptyList();
    private String cachedAppVersion;
    private volatile String readerMessage="本地 Wi-Fi 服务刚启动。";

    public static void main(String[] args)throws Exception {
        if(args.length!=2||!"--workdir".equals(args[0]))throw new Exception("invalid-lan-console-arguments");
        File supplied=new File(args[1]).getCanonicalFile();
        if(!supplied.getPath().equals(STATE))throw new Exception("invalid-lan-console-workspace");
        try {new LanConsole().serve();}
        finally {File lock=new File(STATE,"lan-server.lock");new File(lock,"pid").delete();lock.delete();}
    }

    private void serve()throws Exception {
        if(!state.isDirectory()&&!state.mkdirs())throw new Exception("lan-state-unavailable");
        key=loadOrCreateKey();localSubnets=localSubnets();
        if(localSubnets.isEmpty()){writeServerState("error",new JSONArray(),"wifi-private-network-not-available");return;}
        stopFile.delete();
        readerAutoAttemptedFile.delete();
        ThreadPoolExecutor clients=new ThreadPoolExecutor(4,4,0L,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(16),task->{
            Thread worker=new Thread(task,"xhs-lan-client");worker.setDaemon(true);return worker;
        });
        try(ServerSocket server=new ServerSocket()) {
            server.setReuseAddress(true);server.bind(new InetSocketAddress(PORT),16);server.setSoTimeout(1000);
            ensureReader();
            writeServerState("running",addresses(),"");
            long nextReaderCheck=System.currentTimeMillis()+5000;
            while(!stopFile.exists()) {
                long now=System.currentTimeMillis();
                if(now>=nextReaderCheck){ensureReader();writeServerState("running",addresses(),"");nextReaderCheck=now+5000;}
                try {
                    Socket client=server.accept();
                    if(!isAllowedPeer(client.getInetAddress())) {client.close();continue;}
                    try {clients.execute(()->handle(client));}
                    catch(java.util.concurrent.RejectedExecutionException full){client.close();}
                } catch(SocketTimeoutException ignored) { }
            }
        } catch(Exception error) {
            writeServerState("error",addresses(),safeError(error));throw error;
        } finally {
            clients.shutdownNow();clients.awaitTermination(2,TimeUnit.SECONDS);
            writeServerState("stopped",addresses(),"");
            stopFile.delete();
            File lock=new File(state,"lan-server.lock");
            File pid=new File(lock,"pid");pid.delete();lock.delete();
        }
    }

    private void handle(Socket socket) {
        try(Socket client=socket) {
            client.setSoTimeout(5000);client.setTcpNoDelay(true);
            Request request=readRequest(client.getInputStream());
            JSONObject response;
            if(!"POST".equals(request.method)||!"/api/v1/exchange".equals(request.path)||
                    !request.contentType.toLowerCase(java.util.Locale.ROOT).startsWith("application/json")) {
                writeHttp(client.getOutputStream(),404,new JSONObject().put("error","not-found"));return;
            }
            JSONObject encrypted=new JSONObject(new String(request.body,StandardCharsets.UTF_8));
            JSONObject plain;
            try {plain=LanCrypto.open(encrypted,key);}
            catch(Exception denied) {writeHttp(client.getOutputStream(),200,LanCrypto.seal(new JSONObject().put("ok",false).put("error","authentication-failed"),key,random));return;}
            JSONObject reply;
            try {validateFreshRequest(encrypted.optString("nonce"),plain);reply=dispatch(plain);}
            catch(Exception denied) {reply=new JSONObject().put("ok",false).put("requestId",plain.optString("requestId"))
                .put("error",safeError(denied));}
            writeHttp(client.getOutputStream(),200,LanCrypto.seal(reply,key,random));
        } catch(Exception ignored) {
            try {socket.close();} catch(Exception ignoredClose) { }
        }
    }

    private void validateFreshRequest(String nonce,JSONObject request)throws Exception {
        long timestamp=request.getLong("timestamp"),now=System.currentTimeMillis();
        if(Math.abs(now-timestamp)>REQUEST_WINDOW_MS)throw new Exception("stale-request");
        String id=request.optString("requestId");
        if(!id.matches("[a-f0-9]{32}")||nonce.length()<12||nonce.length()>32)throw new Exception("invalid-request-id");
        long expiry=now-REQUEST_WINDOW_MS;
        for(Map.Entry<String,Long> entry:consumedNonces.entrySet())if(entry.getValue()<expiry)consumedNonces.remove(entry.getKey(),entry.getValue());
        if(consumedNonces.size()>8192)throw new Exception("request-rate-limited");
        if(consumedNonces.putIfAbsent(nonce,now)!=null)throw new Exception("replayed-request");
    }

    private JSONObject dispatch(JSONObject request)throws Exception {
        String action=request.getString("action");JSONObject result;
        if("status".equals(action))result=status();
        else if("start".equals(action))result=readerAction("start");
        else if("stop".equals(action))result=readerAction("stop");
        else if("set-scope".equals(action))result=readerScope(request.getString("scopeMode"));
        else throw new Exception("unsupported-action");
        return new JSONObject().put("ok",true).put("requestId",request.getString("requestId"))
            .put("observedEpochMs",System.currentTimeMillis()).put("data",result);
    }

    private JSONObject readerAction(String action)throws Exception {
        if(DirectConfig.read(state)==null)throw new Exception("select-note-in-phone-module-first");
        if("start".equals(action)&&!mainAppRunning())throw new Exception("open-main-xiaohongshu-first");
        ProcessBuilder builder=new ProcessBuilder("/system/bin/sh",MODULE+"/reader.sh",action);
        builder.redirectErrorStream(true);builder.environment().put("CLASSPATH",MODULE+"/probe.apk");
        Process process=builder.start();ByteArrayOutputStream output=new ByteArrayOutputStream();
        try(InputStream input=process.getInputStream()) {byte[] buffer=new byte[1024];int count;while((count=input.read(buffer))!=-1){if(output.size()+count>8192)break;output.write(buffer,0,count);}}
        if(!process.waitFor(20,TimeUnit.SECONDS)){process.destroyForcibly();throw new Exception("reader-command-timeout");}
        String text=new String(output.toByteArray(),StandardCharsets.UTF_8).trim();
        if(process.exitValue()!=0)throw new Exception(text.isEmpty()?"reader-command-failed":text);
        return status().put("message",text);
    }

    private JSONObject readerScope(String mode)throws Exception {
        if(!DirectConfig.MODE_FIXED.equals(mode)&&!DirectConfig.MODE_ALL.equals(mode))throw new Exception("invalid-scope-mode");
        JSONObject previous=DirectConfig.read(state);if(previous==null)throw new Exception("select-note-in-phone-module-first");
        if(mode.equals(previous.optString("scopeMode",DirectConfig.MODE_FIXED)))return status().put("message","读取模式没有变化。");
        JSONObject worker=ReportFiles.read(new File(state,"direct-worker.json"));
        boolean running=LanReaderStartup.running(worker,System.currentTimeMillis());
        if(running) {
            runReaderCommand("stop");
            File lock=new File(state,"direct-reader.lock");long deadline=System.currentTimeMillis()+12000;
            while(System.currentTimeMillis()<deadline&&lock.exists())Thread.sleep(250);
            if(lock.exists())throw new Exception("reader-stop-timeout");
        }
        DirectConfig.setMode(state,mode);
        String label=DirectConfig.MODE_ALL.equals(mode)?"全部笔记":"固定笔记";
        if(running){readerMessage="已切换为"+label+"；当前读取请求结束后会自动重启并重建基线。";return status().put("message",readerMessage);}
        if(mainAppRunning())return readerAction("start").put("message","已切换为"+label+"，正在重建基线并继续读取。");
        readerMessage="已切换为"+label+"。请在手机打开主账号小红书，或稍后手动启动读取。";
        return status().put("message",readerMessage);
    }

    private String runReaderCommand(String action)throws Exception {
        ProcessBuilder builder=new ProcessBuilder("/system/bin/sh",MODULE+"/reader.sh",action);
        builder.redirectErrorStream(true);builder.environment().put("CLASSPATH",MODULE+"/probe.apk");
        Process process=builder.start();ByteArrayOutputStream output=new ByteArrayOutputStream();
        try(InputStream input=process.getInputStream()){byte[] buffer=new byte[1024];int count;while((count=input.read(buffer))!=-1){if(output.size()+count>8192)break;output.write(buffer,0,count);}}
        if(!process.waitFor(20,TimeUnit.SECONDS)){process.destroyForcibly();throw new Exception("reader-command-timeout");}
        if(process.exitValue()!=0)throw new Exception("reader-command-failed");
        return new String(output.toByteArray(),StandardCharsets.UTF_8).trim();
    }

    /** Starting this opt-in local console also starts monitoring when prerequisites are ready. */
    private void ensureReader() {
        boolean hasNote=DirectConfig.read(state)!=null;
        boolean appRunning=mainAppRunning();
        JSONObject worker=ReportFiles.read(new File(state,"direct-worker.json"));
        long now=System.currentTimeMillis();
        boolean running=LanReaderStartup.running(worker,now);
        if(hasNote&&running){markAutoReaderAttempted();readerMessage=LanReaderStartup.waitingMessage(true,appRunning,worker,now);return;}
        if(readerAutoAttemptedFile.exists()){readerMessage="自动启动已尝试；如已手动停止，请在电脑端点击“开始自动读取”。";return;}
        readerMessage=LanReaderStartup.waitingMessage(hasNote,appRunning,worker,now);
        if(!LanReaderStartup.shouldStart(hasNote,appRunning,worker,false,now))return;
        markAutoReaderAttempted();
        try {
            readerAction("start");
            readerMessage="已请求启动点赞/收藏读取，等待首条数据。手机每 10 秒检查新互动。";
        } catch(Exception error) {
            readerMessage="自动启动未完成；请在电脑控制台点「开始自动读取」。";
        }
    }

    private void markAutoReaderAttempted(){
        try {if(!readerAutoAttemptedFile.exists())readerAutoAttemptedFile.createNewFile();}catch(Exception ignored){ }
    }

    private JSONObject status()throws Exception {
        JSONObject props=properties(readText(new File(MODULE,"module.prop")));
        JSONObject worker=ReportFiles.read(new File(state,"direct-worker.json"));
        JSONObject snapshot=ReportFiles.read(new File(state,"direct-view.json"));
        return new JSONObject().put("connected",true).put("serial",deviceId()).put("model",Build.MODEL)
            .put("android",Build.VERSION.RELEASE).put("root",true).put("xhsInstalled",packageInstalled())
            .put("mainAppRunning",mainAppRunning()).put("moduleInstalled",props.optString("id").equals("xhs_local_data_probe"))
            .put("moduleEnabled",!new File(MODULE,"disable").isFile()).put("moduleVersion",props.optString("version"))
            .put("appVersion",appVersion()).put("reader",worker==null?new JSONObject().put("state","idle"):worker)
            .put("snapshot",snapshot).put("readerConfig",DirectConfig.read(state)).put("readerMessage",readerMessage).put("sendingReady",false);
    }

    private String deviceId()throws Exception {
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(key);
        StringBuilder out=new StringBuilder();for(int index=0;index<8;index++)out.append(String.format(java.util.Locale.ROOT,"%02x",digest[index]));
        return "wifi-"+out;
    }

    private static JSONObject properties(String text)throws Exception {
        JSONObject result=new JSONObject();for(String line:text.split("\\r?\\n")){int at=line.indexOf('=');if(at>0&&!line.startsWith("#"))result.put(line.substring(0,at),line.substring(at+1));}return result;
    }

    private synchronized String appVersion() {
        if(cachedAppVersion!=null)return cachedAppVersion;
        try {
            Process process=new ProcessBuilder("/system/bin/dumpsys","package","com.xingin.xhs").redirectErrorStream(true).start();
            try(InputStream input=process.getInputStream()) {
                ByteArrayOutputStream data=new ByteArrayOutputStream();byte[] buffer=new byte[2048];int count;
                while((count=input.read(buffer))!=-1){if(data.size()+count>2*1024*1024)break;data.write(buffer,0,count);}
                String text=new String(data.toByteArray(),StandardCharsets.UTF_8);
                java.util.regex.Matcher match=java.util.regex.Pattern.compile("(?m)^\\s*versionName=([^\\s]+)").matcher(text);
                cachedAppVersion=match.find()?match.group(1):"";return cachedAppVersion;
            }
        }catch(Exception ignored){cachedAppVersion="";return cachedAppVersion;}
    }

    private static boolean packageInstalled() {
        try {Process process=new ProcessBuilder("/system/bin/pm","path","com.xingin.xhs").redirectErrorStream(true).start();
            try(InputStream input=process.getInputStream()){byte[] bytes=new byte[2048];return input.read(bytes)>0;}}
        catch(Exception ignored){return false;}
    }

    private static boolean mainAppRunning() {
        try {
            Process process=new ProcessBuilder("/system/bin/pidof","com.xingin.xhs").redirectErrorStream(true).start();
            String pids=readStream(process.getInputStream(),4096).trim();
            for(String pid:pids.split("\\s+"))if(pid.matches("[0-9]+")) {
                String proc=readText(new File("/proc/"+pid+"/status"));java.util.regex.Matcher match=java.util.regex.Pattern.compile("(?m)^Uid:\\s+(\\d+)").matcher(proc);
                if(match.find()&&Long.parseLong(match.group(1))<100000)return true;
            }
        }catch(Exception ignored){ }
        return false;
    }

    private byte[] loadOrCreateKey()throws Exception {
        if(keyFile.isFile()) {
            try{return LanCrypto.keyFromHex(readText(keyFile).trim());}catch(Exception invalid){if(!keyFile.delete())throw new Exception("invalid-lan-key-file");}
        }
        byte[] created=new byte[32];random.nextBytes(created);StringBuilder hex=new StringBuilder();
        for(byte value:created)hex.append(String.format(java.util.Locale.ROOT,"%02x",value));
        File temporary=new File(state,"lan-key.tmp");
        try(FileOutputStream output=new FileOutputStream(temporary)){output.write(hex.toString().getBytes(StandardCharsets.US_ASCII));output.flush();output.getFD().sync();}
        temporary.setReadable(false,false);temporary.setWritable(false,false);temporary.setReadable(true,true);temporary.setWritable(true,true);
        if(!temporary.renameTo(keyFile))throw new Exception("lan-key-write-failed");
        return created;
    }

    private static String readText(File file) {
        if(!file.isFile())return "";
        try(FileInputStream input=new FileInputStream(file)) {ByteArrayOutputStream data=new ByteArrayOutputStream();byte[] buffer=new byte[4096];int count;while((count=input.read(buffer))!=-1){if(data.size()+count>4*1024*1024)break;data.write(buffer,0,count);}return new String(data.toByteArray(),StandardCharsets.UTF_8);}
        catch(Exception ignored){return "";}
    }

    private static String readStream(InputStream input,int maximum)throws Exception {
        try(InputStream source=input;ByteArrayOutputStream data=new ByteArrayOutputStream()) {
            byte[] buffer=new byte[512];int count;while((count=source.read(buffer))!=-1){if(data.size()+count>maximum)throw new Exception("process-output-too-large");data.write(buffer,0,count);}
            return new String(data.toByteArray(),StandardCharsets.UTF_8);
        }
    }

    private static List<Subnet> localSubnets()throws Exception {
        List<Subnet> result=new ArrayList<>();Enumeration<NetworkInterface> interfaces=NetworkInterface.getNetworkInterfaces();
        if(interfaces==null)return result;
        while(interfaces.hasMoreElements()) {
            NetworkInterface network=interfaces.nextElement();if(!network.isUp()||network.isLoopback())continue;
            for(java.net.InterfaceAddress entry:network.getInterfaceAddresses()) {
                InetAddress address=entry.getAddress();short prefix=entry.getNetworkPrefixLength();
                if(address instanceof Inet4Address&&isPrivate(address)&&prefix>=1&&prefix<=32)result.add(new Subnet((Inet4Address)address,prefix));
            }
        }
        return result;
    }

    private JSONArray addresses()throws Exception {
        JSONArray result=new JSONArray();for(Subnet subnet:localSubnets)result.put(subnet.address.getHostAddress());return result;
    }

    private static boolean isPrivate(InetAddress address) {
        if(!(address instanceof Inet4Address))return false;byte[] bytes=address.getAddress();int a=bytes[0]&255,b=bytes[1]&255;
        return a==10||(a==172&&b>=16&&b<=31)||(a==192&&b==168);
    }

    private boolean isAllowedPeer(InetAddress peer) {
        if(!isPrivate(peer))return false;
        for(Subnet subnet:localSubnets)if(subnet.contains((Inet4Address)peer))return true;
        return false;
    }

    private static String safeError(Exception error) {
        String message=error.getMessage();if(message==null||message.isEmpty())return error.getClass().getSimpleName();
        return message.replaceAll("[^A-Za-z0-9_.-]","-").substring(0,Math.min(message.length(),120));
    }

    private void writeServerState(String stateName,JSONArray addressList,String error) {
        try {ReportFiles.write(serverFile,new JSONObject().put("state",stateName).put("port",PORT).put("addresses",addressList)
            .put("updatedEpochMs",System.currentTimeMillis()).put("error",error).put("readerMessage",readerMessage));}catch(Exception ignored){ }
    }

    private static Request readRequest(InputStream input)throws Exception {
        BufferedInputStream stream=input instanceof BufferedInputStream?(BufferedInputStream)input:new BufferedInputStream(input);
        String line=readLine(stream,4096);String[] first=line.split(" ",3);if(first.length!=3)throw new Exception("invalid-http-request");
        Map<String,String> headers=new HashMap<>();int total=0;
        while(true){line=readLine(stream,8192);total+=line.length();if(total>8192)throw new Exception("http-header-too-large");if(line.isEmpty())break;
            int at=line.indexOf(':');if(at<=0)throw new Exception("invalid-http-header");headers.put(line.substring(0,at).trim().toLowerCase(java.util.Locale.ROOT),line.substring(at+1).trim());}
        if(headers.containsKey("transfer-encoding"))throw new Exception("chunked-http-not-supported");
        int length;try{length=Integer.parseInt(headers.getOrDefault("content-length","-1"));}catch(NumberFormatException invalid){throw new Exception("invalid-content-length");}
        if(length<0||length>MAX_BODY)throw new Exception("invalid-content-length");
        byte[] body=new byte[length];int position=0;while(position<length){int count=stream.read(body,position,length-position);if(count<0)throw new Exception("short-http-body");position+=count;}
        return new Request(first[0],first[1],headers.getOrDefault("content-type",""),body);
    }

    private static String readLine(InputStream input,int maximum)throws Exception {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();int value;
        while((value=input.read())!=-1){if(value=='\n')break;if(value!='\r'){if(bytes.size()>=maximum)throw new Exception("http-line-too-long");bytes.write(value);}}
        if(value<0&&bytes.size()==0)throw new Exception("http-closed");return new String(bytes.toByteArray(),StandardCharsets.US_ASCII);
    }

    private static void writeHttp(OutputStream output,int code,JSONObject body)throws Exception {
        byte[] content=body.toString().getBytes(StandardCharsets.UTF_8);String reason=code==200?"OK":code==404?"Not Found":"Bad Request";
        String head="HTTP/1.1 "+code+" "+reason+"\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: "+content.length+
            "\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n";
        output.write(head.getBytes(StandardCharsets.US_ASCII));output.write(content);output.flush();
    }

    private static final class Request {
        final String method,path,contentType;final byte[] body;
        Request(String method,String path,String contentType,byte[] body){this.method=method;this.path=path;this.contentType=contentType;this.body=body;}
    }

    private static final class Subnet {
        final Inet4Address address;final short prefix;
        Subnet(Inet4Address address,short prefix){this.address=address;this.prefix=prefix;}
        boolean contains(Inet4Address candidate) {
            byte[] local=address.getAddress(),remote=candidate.getAddress();int bits=prefix;
            for(int index=0;index<4;index++){int count=Math.min(8,bits);int mask=count==0?0:(0xff<<(8-count))&0xff;if(((local[index]&255)&mask)!=((remote[index]&255)&mask))return false;bits-=count;}
            return true;
        }
    }
}
