package me.ddggdd135.slimeae.tasks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import me.ddggdd135.slimeae.core.NetworkInfo;

/** 主线程按需采样。仅查询时复制、排序最近的样本，累计计数覆盖整次测量。 */
public final class NetworkMetrics {
    static final int WINDOW = 2048;
    final Timing maintain = new Timing("维护");
    final Timing verify = new Timing("拓扑巡检");
    final Timing enqueue = new Timing("刷新入队");
    final Timing refresh = new Timing("刷新总计");
    final Timing topology = new Timing("拓扑重建");
    final Timing storage = new Timing("存储刷新");
    final Timing recipe = new Timing("配方刷新");
    final Timing recipeIndex = new Timing("配方索引预加载");
    private long indexInputs, maxIndexOverrun;
    final Timing restore = new Timing("恢复应用");
    private final Map<NetworkInfo, Long> enqueued = new IdentityHashMap<>();
    private long starts, networkTotal, queueTotal, maxWait;
    private int networks, maxNetworks, queued, maxQueued;
    long emptyRestores, applied;
    private long displayChecks, displayWrites;
    private long controllerRounds, controllerNodes, updatedNodes;

    public void recipeIndexBatch(int inputs, long start, long end, long deadline) {
        recipeIndex.record(start, end, deadline);
        indexInputs += inputs;
        maxIndexOverrun = Math.max(maxIndexOverrun, end - deadline);
    }

    public void controllerUpdated(int nodes, int updates) {
        controllerRounds++;
        controllerNodes += nodes;
        updatedNodes += updates;
    }

    public void displayChecked() {
        displayChecks++;
    }

    public void displayChanged() {
        displayWrites++;
    }

    void begin(boolean starting, int size) {
        if (starting) starts++;
        networks = size;
        networkTotal += size;
        maxNetworks = Math.max(maxNetworks, size);
    }

    void queueSize(int size) {
        queued = size;
        queueTotal += size;
        maxQueued = Math.max(maxQueued, size);
    }

    void enqueued(NetworkInfo info) {
        enqueued.put(info, maintain.count);
    }

    void dequeued(NetworkInfo info) {
        Long frame = enqueued.remove(info);
        if (frame != null) maxWait = Math.max(maxWait, maintain.count - frame);
    }

    public List<String> report() {
        List<String> lines = new ArrayList<>();
        lines.add("&6网络维护 " + maintain.count + " 次，启动轮次 " + starts
                + "，网络数（当前/峰值/累计）" + networks + "/" + maxNetworks + "/" + networkTotal);
        lines.add("&e刷新前队长（当前/峰值/累计）" + queued + "/" + maxQueued + "/" + queueTotal
                + "，最长出队等待 " + maxWait + " 维护帧，恢复空轮 " + emptyRestores + "，已应用 " + applied);
        lines.add("&e装配室菜单检查 " + displayChecks + "，显示刷新 " + displayWrites);
        lines.add("&e控制器更新 " + controllerRounds + " 轮，累计节点 " + controllerNodes + "，实际回调 " + updatedNodes);
        lines.add("&e配方索引处理输入 " + indexInputs + "，单批最大超出 " + maxIndexOverrun + " ns");
        lines.add("&e最近各 " + WINDOW + " 次分位数（纳秒），次数和超限累计");
        for (Timing section : List.of(maintain, verify, enqueue, refresh, topology, storage, recipe, recipeIndex, restore)) {
            lines.add(section.summary());
        }
        return lines;
    }

    static final class Timing {
        private final String name;
        private final long[] samples = new long[WINDOW];
        private long count, over;

        Timing(String name) {
            this.name = name;
        }

        void finish(long start, long deadline) {
            record(start, System.nanoTime(), deadline);
        }

        void record(long start, long end, long deadline) {
            samples[(int) (count++ % WINDOW)] = end - start;
            if (end > deadline) over++;
        }

        String summary() {
            String prefix = "&f" + name + " n=" + count;
            if (count == 0) return prefix;
            int n = (int) Math.min(count, WINDOW);
            long[] sorted = Arrays.copyOf(samples, n);
            Arrays.sort(sorted);
            return prefix + " P50=" + sorted[(n - 1) / 2] + " P95=" + sorted[(95 * n - 1) / 100]
                    + " 超限=" + over;
        }
    }
}
