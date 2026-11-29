package cn.hy.clipbridge;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.SecureRandom;
import java.util.Locale;

/** 桥接服务的固定端口与访问令牌。 */
public final class BridgeSettings {

    /** HTTP 监听端口（仅绑定 127.0.0.1）。 */
    public static final int PORT = 8737;

    private static final String PREFS = "bridge";
    private static final String KEY_TOKEN = "token";

    private BridgeSettings() {
    }

    public static synchronized String token(Context context) {
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String token = sp.getString(KEY_TOKEN, null);
        if (token == null || token.isEmpty()) {
            token = randomToken();
            sp.edit().putString(KEY_TOKEN, token).apply();
        }
        return token;
    }

    public static synchronized String regenerateToken(Context context) {
        String token = randomToken();
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_TOKEN, token).apply();
        return token;
    }

    private static String randomToken() {
        byte[] bytes = new byte[8];
        new SecureRandom().nextBytes(bytes);
        StringBuilder sb = new StringBuilder(16);
        for (byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }
}
