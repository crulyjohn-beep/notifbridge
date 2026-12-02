package com.nb.bridge;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 中继模式的防重放：公共 broker 上密文是全公开的，谁都能把昨天那条原样再发一遍。
 * 这里用「会话号 + 递增序号 + 时间戳窗口」三个条件一起挡。
 *
 * 只用 java.*，可以在桌面直接测。
 */
public final class ReplayGuard {

    public static final int OK = 0;
    public static final int DUPLICATE = 1;
    public static final int STALE = 2;

    /** 记住最近多少个发送会话；超出后老会话的序号不再追踪。 */
    private static final int MAX_SESSIONS = 16;
    /** 时间戳允许的偏差（5 分钟），足以容忍手机之间的小幅时钟差。 */
    private static final long WINDOW_MS = 5 * 60 * 1000L;

    private final LinkedHashMap<String, Integer> seen =
            new LinkedHashMap<String, Integer>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) {
                    return size() > MAX_SESSIONS;
                }
            };

    public synchronized int check(String sid, int seq, long ts) {
        long now = System.currentTimeMillis();
        if (ts > 0 && Math.abs(now - ts) > WINDOW_MS) {
            return STALE;
        }
        if (seq > 0) {
            Integer max = seen.get(sid);
            if (max != null && seq <= max) {
                return DUPLICATE;
            }
            seen.put(sid, seq);
        }
        return OK;
    }
}
