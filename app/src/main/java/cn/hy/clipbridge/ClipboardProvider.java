package cn.hy.clipbridge;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;

/**
 * 给第三方 App 的 ContentProvider 通道：
 *
 * <pre>
 * content://cn.hy.clipbridge.clip/clipboard
 *   query                读取最近快照（_id, text, time, source）
 *   insert / update      写入剪贴板，values 里放 text
 *   call("get", null, …) 读取快照
 *   call("set", text, …) 写入剪贴板
 * </pre>
 *
 * 第三方需在清单中声明 READ_CLIP / WRITE_CLIP 权限。
 */
public class ClipboardProvider extends ContentProvider {

    public static final String AUTHORITY = "cn.hy.clipbridge.clip";
    private static final String[] COLUMNS = {"_id", "text", "time", "source"};

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        ClipStore store = ClipStore.get();
        MatrixCursor cursor = new MatrixCursor(COLUMNS);
        cursor.addRow(new Object[]{1, store.text(), store.time(), store.source()});
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        return "vnd.android.cursor.item/vnd.cn.hy.clipbridge.clip";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        writeClipboard(values == null ? null : values.getAsString("text"));
        return uri;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        writeClipboard(values == null ? null : values.getAsString("text"));
        return 1;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        writeClipboard("");
        return 1;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle out = new Bundle();
        if ("get".equals(method)) {
            ClipStore store = ClipStore.get();
            out.putString("text", store.text());
            out.putLong("time", store.time());
            out.putString("source", store.source());
        } else if ("set".equals(method)) {
            String text = extras != null && extras.containsKey("text")
                    ? extras.getString("text") : arg;
            writeClipboard(text);
            out.putBoolean("ok", true);
        } else {
            out.putBoolean("ok", false);
        }
        return out;
    }

    private void writeClipboard(String text) {
        Context context = getContext();
        if (context == null) {
            return;
        }
        String value = text == null ? "" : text;
        try {
            ClipboardManager manager =
                    (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (manager != null) {
                manager.setPrimaryClip(ClipData.newPlainText("ClipBridge", value));
            }
        } catch (Exception ignored) {
            // 写入失败不应让调用方崩溃
        }
        ClipStore.get().update(value, "provider");
    }
}
