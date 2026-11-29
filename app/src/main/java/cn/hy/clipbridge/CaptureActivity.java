package cn.hy.clipbridge;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * 透明 Activity：被 BridgeService 拉起后短暂取得前台焦点，读一次剪贴板并立即结束。
 *
 * 这是 Android 10+ 后台读取剪贴板的可行方式（需要悬浮窗权限才能从后台启动）。
 */
public class CaptureActivity extends Activity {

    private static final String TAG = "ClipBridge";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean finished;
    private int attempts;

    private final Runnable timeout = this::fail;
    private final Runnable retry = this::capture;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        handler.postDelayed(timeout, 1500L);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !finished) {
            // 焦点刚切换时剪贴板 appop 可能还没更新，稍等再读
            handler.postDelayed(retry, 120L);
        }
    }

    private void capture() {
        if (finished) {
            return;
        }
        String text = readClipboard();
        if (text == null) {
            if (attempts++ < 2) {
                handler.postDelayed(retry, 250L);
            } else {
                fail();
            }
            return;
        }
        ClipStore.get().update(text, "live");
        BridgeService.deliverLive(true);
        end();
    }

    private String readClipboard() {
        try {
            ClipboardManager manager =
                    (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (manager == null) {
                return null;
            }
            ClipData clip = manager.getPrimaryClip();
            if (clip == null) {
                // 可能被系统拦截（无焦点），也可能剪贴板本来为空
                return null;
            }
            if (clip.getItemCount() == 0) {
                return "";
            }
            CharSequence text = clip.getItemAt(0).coerceToText(this);
            return text == null ? "" : text.toString();
        } catch (Exception e) {
            Log.w(TAG, "capture read: " + e.getMessage());
            return null;
        }
    }

    private void fail() {
        if (finished) {
            return;
        }
        BridgeService.deliverLive(false);
        end();
    }

    private void end() {
        finished = true;
        handler.removeCallbacksAndMessages(null);
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (!finished) {
            BridgeService.deliverLive(false);
            finished = true;
        }
        super.onDestroy();
    }
}
