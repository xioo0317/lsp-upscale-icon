package cn.hy.clipbridge;

/**
 * 进程内的剪贴板快照。
 *
 * Android 10+ 只允许持有焦点的应用读取剪贴板，后台服务读不到实时内容，
 * 因此外部通道读取的是这里缓存的最近一次快照。
 */
public final class ClipStore {

    private static final ClipStore INSTANCE = new ClipStore();

    private String text = "";
    private long time = 0L;
    private String source = "";

    private ClipStore() {
    }

    public static ClipStore get() {
        return INSTANCE;
    }

    public synchronized void update(String newText, String newSource) {
        text = newText == null ? "" : newText;
        time = System.currentTimeMillis();
        source = newSource == null ? "" : newSource;
    }

    public synchronized String text() {
        return text;
    }

    public synchronized long time() {
        return time;
    }

    public synchronized String source() {
        return source;
    }
}
