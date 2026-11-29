package cn.hy.clipbridge;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {

    private final Handler ui = new Handler(Looper.getMainLooper());

    private ClipboardManager clipboard;
    private EditText editor;
    private TextView status;
    private TextView tokenView;
    private Button serviceButton;

    private final Runnable statusTick = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            ui.postDelayed(this, 1000L);
        }
    };

    private final ClipboardManager.OnPrimaryClipChangedListener clipListener =
            new ClipboardManager.OnPrimaryClipChangedListener() {
                @Override
                public void onPrimaryClipChanged() {
                    runOnUiThread(() -> {
                        String text = readClip();
                        if (text != null) {
                            ClipStore.get().update(text, "app");
                            if (editor != null && !editor.hasFocus()) {
                                editor.setText(text);
                            }
                            refreshStatus();
                        }
                    });
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        buildUi();
        refreshStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (clipboard != null) {
            clipboard.addPrimaryClipChangedListener(clipListener);
        }
        ui.post(statusTick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (clipboard != null) {
            clipboard.removePrimaryClipChangedListener(clipListener);
        }
        ui.removeCallbacks(statusTick);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && editor != null) {
            String text = readClip();
            if (text != null) {
                ClipStore.get().update(text, "app");
                if (!editor.hasFocus()) {
                    editor.setText(text);
                }
                refreshStatus();
            }
        }
    }

    // ------------------------------------------------------------------ UI

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(20);
        root.setPadding(padding, padding, padding, padding);
        scroll.addView(root);
        setContentView(scroll);
        applyInsets(scroll);

        root.addView(text("剪贴桥 ClipBridge", 24, true));

        addTop(root, text("在本机提供一个读取 / 写入剪贴板的通道，供脚本或其他程序转发。\n"
                + "Android 10+ 限制后台读取剪贴板：快照只在 App 位于前台时更新；写入不受限制。"
                + "授权悬浮窗后可用 live 接口实时读取。", 13, false), 8);

        status = text("", 12, false);
        status.setTypeface(Typeface.MONOSPACE);
        status.setTextIsSelectable(true);
        addTop(root, status, 16);

        editor = new EditText(this);
        editor.setHint("剪贴板内容");
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setMinLines(3);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        addTop(root, editor, 16);

        LinearLayout buttonRow = new LinearLayout(this);
        buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        Button readButton = new Button(this);
        readButton.setText("读取");
        readButton.setOnClickListener(v -> readIntoEditor());
        Button writeButton = new Button(this);
        writeButton.setText("写入");
        writeButton.setOnClickListener(v -> writeFromEditor());
        Button clearButton = new Button(this);
        clearButton.setText("清空");
        clearButton.setOnClickListener(v -> {
            editor.setText("");
            writeFromEditor();
        });
        buttonRow.addView(readButton, weighted(4));
        buttonRow.addView(writeButton, weighted(4));
        buttonRow.addView(clearButton, weighted(4));
        addTop(root, buttonRow, 8);

        serviceButton = new Button(this);
        serviceButton.setOnClickListener(v -> toggleService());
        addTop(root, serviceButton, 16);

        Button overlayButton = new Button(this);
        overlayButton.setText("授予悬浮窗权限（后台实时读取）");
        overlayButton.setOnClickListener(v -> openOverlaySettings());
        addTop(root, overlayButton, 8);

        LinearLayout tokenRow = new LinearLayout(this);
        tokenRow.setOrientation(LinearLayout.HORIZONTAL);
        tokenRow.setGravity(Gravity.CENTER_VERTICAL);
        tokenRow.addView(text("访问令牌", 13, false));
        tokenView = text("", 13, true);
        tokenView.setTypeface(Typeface.MONOSPACE);
        tokenView.setTextIsSelectable(true);
        LinearLayout.LayoutParams tokenParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tokenParams.leftMargin = dp(12);
        tokenRow.addView(tokenView, tokenParams);
        Button regenButton = new Button(this);
        regenButton.setText("换新");
        regenButton.setOnClickListener(v -> {
            BridgeSettings.regenerateToken(this);
            refreshStatus();
        });
        tokenRow.addView(regenButton);
        addTop(root, tokenRow, 16);

        TextView usageView = text("用法（手机本机）：\n"
                + "GET  /clip?token=…            读取快照 JSON\n"
                + "GET  /clip?raw=1&token=…      读取快照纯文本\n"
                + "GET  /clip?live=1&token=…     实时读取（需悬浮窗）\n"
                + "POST /clip?token=…            写入剪贴板（Body 为文本）\n"
                + "GET  /health                  健康检查\n\n"
                + "电脑经 adb：\n"
                + "adb forward tcp:8737 tcp:8737\n"
                + "curl \"http://127.0.0.1:8737/clip?token=…\"\n"
                + "curl -X POST \"http://127.0.0.1:8737/clip?token=…\" --data-binary \"要写入的文本\"\n\n"
                + "ContentProvider（第三方需声明 READ_CLIP / WRITE_CLIP 权限）：\n"
                + "content://cn.hy.clipbridge.clip/clipboard", 12, false);
        usageView.setTypeface(Typeface.MONOSPACE);
        usageView.setTextIsSelectable(true);
        addTop(root, usageView, 20);
    }

    private TextView text(String content, float sizeSp, boolean bold) {
        TextView view = new TextView(this);
        view.setText(content);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        if (bold) {
            view.setTypeface(view.getTypeface(), Typeface.BOLD);
        }
        return view;
    }

    private void addTop(LinearLayout parent, View view, int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topDp);
        parent.addView(view, params);
    }

    private LinearLayout.LayoutParams weighted(int horizontalMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        int margin = dp(horizontalMarginDp);
        params.leftMargin = margin;
        params.rightMargin = margin;
        return params;
    }

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private void applyInsets(View view) {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            view.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        } else {
            view.setFitsSystemWindows(true);
        }
    }

    // -------------------------------------------------------------- 操作

    private void refreshStatus() {
        if (status == null) {
            return;
        }
        ClipStore store = ClipStore.get();
        StringBuilder sb = new StringBuilder();
        sb.append("服务   : ").append(BridgeService.running ? "运行中" : "未启动").append('\n');
        sb.append("监听   : http://127.0.0.1:").append(BridgeSettings.PORT).append('\n');
        sb.append("悬浮窗 : ").append(canDrawOverlays() ? "已授权" : "未授权").append('\n');
        sb.append("快照   : ");
        if (store.time() == 0) {
            sb.append("空");
        } else {
            sb.append(formatTime(store.time())).append("  (").append(store.source()).append(')');
        }
        if (!BridgeService.lastError.isEmpty()) {
            sb.append('\n').append("错误   : ").append(BridgeService.lastError);
        }
        status.setText(sb.toString());
        if (serviceButton != null) {
            serviceButton.setText(BridgeService.running ? "停止通道" : "启动通道");
        }
        if (tokenView != null) {
            tokenView.setText(BridgeSettings.token(this));
        }
    }

    private void readIntoEditor() {
        String text = readClip();
        if (text == null) {
            toast("读取失败：系统限制了剪贴板访问");
            return;
        }
        ClipStore.get().update(text, "app");
        editor.setText(text);
        refreshStatus();
    }

    private void writeFromEditor() {
        String text = editor.getText().toString();
        try {
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("ClipBridge", text));
            }
            ClipStore.get().update(text, "app");
            toast("已写入剪贴板");
        } catch (Exception e) {
            toast("写入失败：" + e.getMessage());
        }
        refreshStatus();
    }

    private String readClip() {
        try {
            if (clipboard == null) {
                return null;
            }
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                return "";
            }
            CharSequence text = clip.getItemAt(0).coerceToText(this);
            return text == null ? "" : text.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private void toggleService() {
        if (BridgeService.running) {
            stopService(new Intent(this, BridgeService.class));
            ui.postDelayed(this::refreshStatus, 400L);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        startForegroundService(new Intent(this, BridgeService.class));
        ui.postDelayed(this::refreshStatus, 700L);
    }

    private void openOverlaySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            toast("无法打开悬浮窗设置：" + e.getMessage());
        }
    }

    private boolean canDrawOverlays() {
        return Build.VERSION.SDK_INT >= 23 && Settings.canDrawOverlays(this);
    }

    private static String formatTime(long millis) {
        return new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(millis));
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
