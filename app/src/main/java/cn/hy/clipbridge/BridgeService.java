package cn.hy.clipbridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 前台服务：在 127.0.0.1:8737 上提供极简 HTTP 通道，供脚本/第三方程序读写剪贴板。
 *
 * 读：返回快照（后台无法直接读剪贴板）；带 live=1 时拉起透明 Activity 抢一次焦点实时读取。
 * 写：随时可用。
 */
public class BridgeService extends Service {

    private static final String TAG = "ClipBridge";
    public static final String ACTION_STOP = "cn.hy.clipbridge.action.STOP";
    public static final int PORT = BridgeSettings.PORT;

    /** 供界面查询状态（同进程）。 */
    public static volatile boolean running = false;
    public static volatile String lastError = "";

    private static final Object LIVE_LOCK = new Object();
    private static boolean liveDone = false;
    private static boolean liveOk = false;

    private ServerSocket serverSocket;
    private Thread acceptThread;
    private ExecutorService workers;
    private NotificationManager notificationManager;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        workers = Executors.newFixedThreadPool(4);
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startAsForeground();
        startServer();
        return START_STICKY;
    }

    private void startAsForeground() {
        Notification notification = buildNotification("正在启动…");
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(1, notification);
        }
    }

    private void createChannel() {
        NotificationChannel channel = new NotificationChannel(
                "bridge", "剪贴桥通道", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("本机剪贴板 HTTP 桥接服务");
        channel.setShowBadge(false);
        notificationManager.createNotificationChannel(channel);
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, BridgeService.class).setAction(ACTION_STOP);
        PendingIntent stopIntent = PendingIntent.getService(
                this, 1, stop, PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = new Notification.Builder(this, "bridge");
        builder.setSmallIcon(android.R.drawable.ic_menu_share)
                .setContentTitle("剪贴桥通道运行中")
                .setContentText(text)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setShowWhen(false)
                .addAction(android.R.drawable.ic_delete, "停止", stopIntent);
        return builder.build();
    }

    private void updateNotification(String text) {
        if (notificationManager != null) {
            notificationManager.notify(1, buildNotification(text));
        }
    }

    private void startServer() {
        if (running) {
            return;
        }
        try {
            ServerSocket socket = new ServerSocket();
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT));
            serverSocket = socket;
            running = true;
            lastError = "";
        } catch (Exception e) {
            running = false;
            lastError = "端口 " + PORT + " 绑定失败：" + e.getMessage();
            Log.e(TAG, lastError, e);
            updateNotification("启动失败：" + e.getMessage());
            stopSelf();
            return;
        }

        updateNotification("监听 127.0.0.1:" + PORT);
        acceptThread = new Thread(() -> {
            while (running) {
                try {
                    Socket client = serverSocket.accept();
                    workers.execute(() -> handle(client));
                } catch (Exception e) {
                    if (running) {
                        Log.w(TAG, "accept: " + e.getMessage());
                    }
                    break;
                }
            }
        }, "clipbridge-accept");
        acceptThread.start();
    }

    /** Android 15 对 dataSync 前台服务有累计时长限制，超时后主动收尾。 */
    @Override
    public void onTimeout(int startId, int fgsType) {
        lastError = "系统回收了后台通道（前台服务超时），请重新启动";
        stopSelf();
    }

    @Override
    public void onDestroy() {
        running = false;
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException ignored) {
        }
        if (acceptThread != null) {
            acceptThread.interrupt();
        }
        if (workers != null) {
            workers.shutdownNow();
        }
        serverSocket = null;
        acceptThread = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    // ---------------------------------------------------------------- HTTP

    private void handle(Socket socket) {
        try {
            socket.setSoTimeout(10000);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                respond(socket, 400, "text/plain; charset=utf-8", "bad request");
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                respond(socket, 400, "text/plain; charset=utf-8", "bad request");
                return;
            }
            String method = parts[0];
            String target = parts[1];

            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            line.substring(colon + 1).trim());
                }
            }

            int contentLength = 0;
            String lengthHeader = headers.get("content-length");
            if (lengthHeader != null) {
                try {
                    contentLength = Integer.parseInt(lengthHeader.trim());
                } catch (NumberFormatException ignored) {
                }
            }
            // curl 等客户端对较大请求体会先发 Expect: 100-continue
            String expect = headers.get("expect");
            if (contentLength > 0 && expect != null
                    && expect.toLowerCase(Locale.ROOT).contains("100-continue")) {
                OutputStream out = socket.getOutputStream();
                out.write("HTTP/1.1 100 Continue\r\n\r\n"
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
            }
            byte[] rawBody = contentLength > 0
                    ? readN(in, Math.min(contentLength, 1024 * 1024)) : new byte[0];
            String body = new String(rawBody, StandardCharsets.UTF_8);

            String path = target;
            String query = "";
            int mark = target.indexOf('?');
            if (mark >= 0) {
                path = target.substring(0, mark);
                query = target.substring(mark + 1);
            }

            route(socket, method, path, parseQuery(query), headers, body);
        } catch (Exception e) {
            Log.w(TAG, "handle: " + e.getMessage());
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void route(Socket socket, String method, String path,
                       Map<String, String> params, Map<String, String> headers,
                       String body) throws IOException {

        if ("GET".equals(method) && "/".equals(path)) {
            respond(socket, 200, "text/plain; charset=utf-8", usage());
            return;
        }
        if ("GET".equals(method) && "/health".equals(path)) {
            respond(socket, 200, "application/json; charset=utf-8", "{\"ok\":true}");
            return;
        }
        if (!authorized(params, headers)) {
            respond(socket, 401, "application/json; charset=utf-8",
                    "{\"ok\":false,\"error\":\"unauthorized\"}");
            return;
        }

        if ("/clip".equals(path) || "/clip/live".equals(path)) {
            if ("GET".equals(method)) {
                boolean wantLive = "/clip/live".equals(path) || isTrue(params.get("live"));
                if (wantLive && !liveCapture()) {
                    respond(socket, 503, "application/json; charset=utf-8",
                            clipJson(false, "live_capture_failed"));
                    return;
                }
                if (isTrue(params.get("raw"))) {
                    respond(socket, 200, "text/plain; charset=utf-8", ClipStore.get().text());
                } else {
                    respond(socket, 200, "application/json; charset=utf-8", clipJson(true, null));
                }
                return;
            }
            if ("POST".equals(method) || "PUT".equals(method)) {
                String text = body;
                String contentType = headers.get("content-type");
                if (contentType != null
                        && contentType.toLowerCase(Locale.ROOT).contains("application/json")) {
                    try {
                        text = new JSONObject(body).optString("text", "");
                    } catch (Exception e) {
                        respond(socket, 400, "application/json; charset=utf-8",
                                "{\"ok\":false,\"error\":\"bad_json\"}");
                        return;
                    }
                }
                writeClipboard(text, "http");
                respond(socket, 200, "application/json; charset=utf-8",
                        "{\"ok\":true,\"length\":" + text.length() + "}");
                return;
            }
            if ("DELETE".equals(method)) {
                writeClipboard("", "http");
                respond(socket, 200, "application/json; charset=utf-8", "{\"ok\":true}");
                return;
            }
            respond(socket, 405, "application/json; charset=utf-8",
                    "{\"ok\":false,\"error\":\"method_not_allowed\"}");
            return;
        }

        respond(socket, 404, "application/json; charset=utf-8",
                "{\"ok\":false,\"error\":\"not_found\"}");
    }

    private boolean authorized(Map<String, String> params, Map<String, String> headers) {
        String given = params.get("token");
        if (given == null) {
            given = headers.get("x-clip-token");
        }
        if (given == null) {
            String auth = headers.get("authorization");
            if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
                given = auth.substring(7).trim();
            }
        }
        String expected = BridgeSettings.token(this);
        if (given == null || given.length() != expected.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < expected.length(); i++) {
            diff |= given.charAt(i) ^ expected.charAt(i);
        }
        return diff == 0;
    }

    private void writeClipboard(String text, String source) {
        String value = text == null ? "" : text;
        try {
            ClipboardManager manager =
                    (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (manager != null) {
                manager.setPrimaryClip(ClipData.newPlainText("ClipBridge", value));
            }
        } catch (Exception e) {
            Log.w(TAG, "write clipboard: " + e.getMessage());
        }
        ClipStore.get().update(value, source);
    }

    private String clipJson(boolean ok, String error) {
        ClipStore store = ClipStore.get();
        JSONObject json = new JSONObject();
        try {
            json.put("ok", ok);
            if (error != null) {
                json.put("error", error);
            }
            json.put("text", store.text());
            json.put("time", store.time());
            json.put("timeText", store.time() == 0 ? "" : formatTime(store.time()));
            json.put("source", store.source());
        } catch (Exception ignored) {
        }
        return json.toString();
    }

    private String usage() {
        return "剪贴桥 HTTP 通道\n"
                + "GET  /clip?token=…          读取快照(JSON)\n"
                + "GET  /clip?raw=1&token=…    读取快照(纯文本)\n"
                + "GET  /clip/live?token=…     实时读取(需悬浮窗权限)\n"
                + "POST /clip?token=…          写入剪贴板(请求体为文本)\n"
                + "DELETE /clip?token=…        清空剪贴板\n"
                + "GET  /health                健康检查\n";
    }

    private static String formatTime(long millis) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                .format(new Date(millis));
    }

    // ------------------------------------------------------------ 实时读取

    /**
     * 拉起透明 Activity 抢占一次前台焦点，从而绕过 Android 10+ 的后台读取限制。
     * 需要悬浮窗权限，否则后台启动 Activity 会被拦截。
     */
    private boolean liveCapture() {
        if (!Settings.canDrawOverlays(this)) {
            return false;
        }
        synchronized (LIVE_LOCK) {
            liveDone = false;
            liveOk = false;
        }
        Intent intent = new Intent(this, CaptureActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_NO_ANIMATION
                | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        try {
            startActivity(intent);
        } catch (Exception e) {
            Log.w(TAG, "start capture: " + e.getMessage());
            return false;
        }
        synchronized (LIVE_LOCK) {
            long deadline = System.currentTimeMillis() + 2500L;
            while (!liveDone) {
                long wait = deadline - System.currentTimeMillis();
                if (wait <= 0) {
                    break;
                }
                try {
                    LIVE_LOCK.wait(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return liveDone && liveOk;
        }
    }

    /** 由 CaptureActivity 回调。 */
    static void deliverLive(boolean ok) {
        synchronized (LIVE_LOCK) {
            liveOk = ok;
            liveDone = true;
            LIVE_LOCK.notifyAll();
        }
    }

    // ---------------------------------------------------------------- 工具

    private static boolean isTrue(String value) {
        return "1".equals(value) || "true".equalsIgnoreCase(value) || "yes".equalsIgnoreCase(value);
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> result = new HashMap<>();
        if (query == null || query.isEmpty()) {
            return result;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq >= 0 ? pair.substring(0, eq) : pair;
            String value = eq >= 0 ? pair.substring(eq + 1) : "";
            result.put(urlDecode(key), urlDecode(value));
        }
        return result;
    }

    private static String urlDecode(String value) {
        try {
            return java.net.URLDecoder.decode(value, "UTF-8");
        } catch (Exception e) {
            return value;
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(128);
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                break;
            }
            if (c != '\r') {
                buffer.write(c);
            }
        }
        if (c == -1 && buffer.size() == 0) {
            return null;
        }
        return new String(buffer.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static byte[] readN(InputStream in, int count) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(count);
        byte[] chunk = new byte[4096];
        int remaining = count;
        while (remaining > 0) {
            int read = in.read(chunk, 0, Math.min(chunk.length, remaining));
            if (read < 0) {
                break;
            }
            buffer.write(chunk, 0, read);
            remaining -= read;
        }
        return buffer.toByteArray();
    }

    private static void respond(Socket socket, int code, String contentType, String body)
            throws IOException {
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + code + " " + reason(code) + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + data.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Connection: close\r\n"
                + "\r\n";
        OutputStream out = socket.getOutputStream();
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(data);
        out.flush();
    }

    private static String reason(int code) {
        switch (code) {
            case 200:
                return "OK";
            case 400:
                return "Bad Request";
            case 401:
                return "Unauthorized";
            case 404:
                return "Not Found";
            case 405:
                return "Method Not Allowed";
            case 503:
                return "Service Unavailable";
            default:
                return "Unknown";
        }
    }
}
