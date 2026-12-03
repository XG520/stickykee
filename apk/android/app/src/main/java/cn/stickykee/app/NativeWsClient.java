package cn.stickykee.app;

import android.util.Log;
import android.webkit.WebView;

import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/**
 * 原生业务 WebSocket 客户端（OkHttp）。
 *
 * 背景：JS WebSocket 跑在 WebView 里，APK 切后台后 pauseTimers 冻结 JS 定时器，
 * 心跳/重连停摆，运营商 NAT 很快掐断连接 → 回到前台是半开死连接，地图/卡片停在旧状态。
 *
 * 本客户端跑在 OkHttp 自带线程池，不受 WebView 冻结影响，后台/Doze 都能保活与自动重连。
 * 收到的每一帧（文本）经 evaluateJavascript 注入 WebView 的 window.__nativeWsFrame，
 * 由 JS 侧统一走原有消息分发逻辑（state/cmd/notify_apk/im/prefs/brand/reload/instances/call）。
 *
 * 二进制帧（语音中继 Opus）也透传给 JS：JS 侧用 base64 承载，由 __nativeWsFrame 收。
 *
 * 生命周期：由 NativeBridge.startNativeWs(url) 启动、stopNativeWs() 停止；
 * 连接断开（onClosed/onFailure）自动按指数退避重连（1s→2s→4s→…→15s 封顶），
 * 与 JS 侧 connectWS 的退避节奏对齐，但跑在原生线程不被冻结。
 */
public class NativeWsClient {

    private static final String TAG = "NativeWs";
    private static final long RECONNECT_CAP_MS = 15_000L;

    private static volatile NativeWsClient instance;

    private final OkHttpClient client;
    private WebSocket ws;
    private String url;
    private int retry = 1;
    private volatile boolean stopped = false;
    private final Object lock = new Object();

    private NativeWsClient() {
        client = new OkHttpClient.Builder()
                .readTimeout(0, TimeUnit.MILLISECONDS) // WS 长连接：不读超时，靠应用层 ping 保活
                .pingInterval(20, TimeUnit.SECONDS)   // OkHttp 自动发 WebSocket 控制 ping（NAT 活跃流量）
                .retryOnConnectionFailure(true)
                .build();
    }

    public static NativeWsClient get() {
        if (instance == null) {
            synchronized (NativeWsClient.class) {
                if (instance == null) instance = new NativeWsClient();
            }
        }
        return instance;
    }

    /** 启动连接（幂等：已在连接则先断开旧的）。 */
    public void start(String wsUrl) {
        synchronized (lock) {
            this.url = wsUrl;
            this.stopped = false;
            this.retry = 1;
            if (ws != null) { try { ws.cancel(); } catch (Exception ignored) {} ws = null; }
            connectLocked();
        }
    }

    /** 停止连接（登出/主动断开），不再自动重连。 */
    public void stop() {
        synchronized (lock) {
            this.stopped = true;
            if (ws != null) { try { ws.close(1000, "stop"); } catch (Exception ignored) {} ws = null; }
        }
    }

    /** 发送文本帧（应用层 ping、语音信令等）。发送失败不重连（onFailure 会兜底）。 */
    public boolean send(String text) {
        synchronized (lock) {
            if (ws == null) return false;
            try { return ws.send(text); } catch (Exception e) { return false; }
        }
    }

    /** 发送二进制帧（base64 编码后的 Opus）。 */
    public boolean sendBinary(byte[] data) {
        synchronized (lock) {
            if (ws == null) return false;
            try { return ws.send(okhttp3.RequestBody.create(data, okhttp3.MediaType.parse("application/octet-stream"))); }
            catch (Exception e) { return false; }
        }
    }

    private void connectLocked() {
        if (stopped || url == null) return;
        try {
            Request req = new Request.Builder().url(url).build();
            ws = client.newWebSocket(req, new Listener());
        } catch (Exception e) {
            Log.w(TAG, "connect failed: " + e.getMessage());
            scheduleReconnectLocked();
        }
    }

    private void scheduleReconnectLocked() {
        if (stopped) return;
        final int next = retry;
        retry = Math.min(retry * 2, 10);
        long delay = Math.min(1000L * next, RECONNECT_CAP_MS);
        NativeBridge.scheduler().schedule(new Runnable() {
            @Override
            public void run() {
                synchronized (lock) {
                    if (stopped) return;
                    connectLocked();
                }
            }
        }, delay, TimeUnit.MILLISECONDS);
    }

    private class Listener extends WebSocketListener {
        @Override
        public void onOpen(WebSocket webSocket, Response response) {
            Log.d(TAG, "onOpen");
            synchronized (lock) { retry = 1; }
            NativeBridge.dispatchNativeWsEvent("open", null);
        }

        @Override
        public void onMessage(WebSocket webSocket, String text) {
            // 文本帧：原样转发给 JS 消息分发（state/cmd/notify_apk/im/prefs/brand/reload/instances/call）
            NativeBridge.dispatchNativeWsFrame(text);
        }

        @Override
        public void onClosed(WebSocket webSocket, int code, String reason) {
            Log.d(TAG, "onClosed: " + code + " " + reason);
            NativeBridge.dispatchNativeWsEvent("close", null);
            synchronized (lock) {
                if (ws == webSocket) ws = null;
                scheduleReconnectLocked();
            }
        }

        @Override
        public void onFailure(WebSocket webSocket, Throwable t, Response response) {
            Log.w(TAG, "onFailure: " + (t == null ? "?" : t.getMessage()));
            NativeBridge.dispatchNativeWsEvent("close", null);
            synchronized (lock) {
                if (ws == webSocket) ws = null;
                scheduleReconnectLocked();
            }
        }
    }
}
