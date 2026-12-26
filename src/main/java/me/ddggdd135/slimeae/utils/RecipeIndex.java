package me.ddggdd135.slimeae.utils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import javax.annotation.Nullable;

/** 一代配方表。输入保留原数组引用，只有完整的单类型候选列表可供外部读取。 */
final class RecipeIndex<K, I, R> {
    static final long BUDGET_NANOS = 1_000_000L;
    static final int MAX_INPUTS = 64;
    private static final int MAX_WAIT_FRAMES = 20;
    private final Map<K, List<I>> inputs = new ConcurrentHashMap<>();
    private final Map<K, List<R>> complete = new ConcurrentHashMap<>();
    private final Function<K, List<I>> load;
    private final BiFunction<K, I, R> build;
    private final LongSupplier clock;
    private final long started;

    // 下列游标仅由主线程推进。失效时整体替换 RecipeIndex，不会将旧批次写入新一代。
    private final ArrayDeque<K> pending;
    private List<I> current;
    private List<R> candidates;
    private int next, skippedFrames;
    private int batches, failures, overruns;
    private long processed, built, workNanos, maxOverrun, maxBatch;

    RecipeIndex(List<K> types, Function<K, List<I>> load, BiFunction<K, I, R> build, LongSupplier clock) {
        this.pending = new ArrayDeque<>(types);
        this.load = load;
        this.build = build;
        this.clock = clock;
        this.started = clock.getAsLong();
    }

    List<I> inputs(K type) {
        List<I> existing = inputs.get(type);
        if (existing != null) return existing;
        List<I> loaded = Collections.unmodifiableList(new ArrayList<>(load.apply(type)));
        existing = inputs.putIfAbsent(type, loaded);
        return existing == null ? loaded : existing;
    }

    /** 保留公开的同步整表请求；正常样板反查使用 find，不强制完成预加载。 */
    List<R> full(K type) {
        List<R> existing = complete.get(type);
        if (existing != null) return existing;
        List<R> all = new ArrayList<>();
        for (I input : inputs(type)) {
            R recipe = build.apply(type, input);
            if (recipe != null) all.add(recipe);
        }
        List<R> result = Collections.unmodifiableList(all);
        existing = complete.putIfAbsent(type, result);
        return existing == null ? result : existing;
    }

    @Nullable R find(K type, Predicate<I> possible, Predicate<R> matches) {
        List<R> ready = complete.get(type);
        if (ready != null) {
            for (R recipe : ready) {
                if (matches.test(recipe)) return recipe;
            }
        } else {
            // 不把尚未访问到的输入当作缺失。先筛材质，再为可能命中的输入构造原候选。
            for (I input : inputs(type)) {
                if (!possible.test(input)) continue;
                R recipe = build.apply(type, input);
                if (recipe != null && matches.test(recipe)) return recipe;
            }
        }
        return null;
    }

    boolean pending() {
        return !pending.isEmpty();
    }

    boolean needsTurn() {
        return skippedFrames >= MAX_WAIT_FRAMES;
    }

    record Batch(int number, int inputs, long start, long end, long deadline) {
        long overrun() {
            return Math.max(0, end - deadline);
        }
    }

    @Nullable Batch advance(long sharedDeadline, BiConsumer<K, Throwable> onFailure) {
        long start = clock.getAsLong();
        if (!pending()) return null;
        long deadline = Math.min(start + BUDGET_NANOS, sharedDeadline);
        int count = 0;
        boolean progressed = false;
        while (pending() && count < MAX_INPUTS && clock.getAsLong() < deadline) {
            progressed = true;
            K type = pending.getFirst();
            try {
                if (complete.containsKey(type)) {
                    finishType();
                    continue;
                }
                if (current == null) {
                    current = inputs(type);
                    candidates = new ArrayList<>();
                    // 附属提供的输入列表可能已耗完本帧预算。
                    if (!current.isEmpty()) continue;
                } else {
                    count++;
                    R recipe = build.apply(type, current.get(next++));
                    if (recipe != null) candidates.add(recipe);
                    if (next < current.size()) continue;
                }
                if (complete.putIfAbsent(type, Collections.unmodifiableList(candidates)) == null) {
                    built += candidates.size();
                }
                finishType();
            } catch (RuntimeException | LinkageError e) {
                failures++;
                finishType();
                onFailure.accept(type, e);
            }
        }
        if (!progressed) {
            skippedFrames++;
            return null;
        }
        skippedFrames = 0;
        Batch batch = new Batch(++batches, count, start, clock.getAsLong(), deadline);
        processed += count;
        workNanos += batch.end - start;
        maxBatch = Math.max(maxBatch, batch.end - start);
        if (batch.overrun() > 0) overruns++;
        maxOverrun = Math.max(maxOverrun, batch.overrun());
        return batch;
    }

    private void finishType() {
        pending.removeFirst();
        current = null;
        candidates = null;
        next = 0;
    }

    String summary() {
        return "配方索引预加载结束，耗时 " + (clock.getAsLong() - started) / 1_000_000 + " ms，主线程累计 "
                + workNanos / 1_000_000.0 + " ms，批次 " + batches + "，处理输入 " + processed
                + "，预加载候选 " + built + "，失败类型 " + failures + "，最慢批次 " + maxBatch
                + " ns，超限 " + overruns + " 次，最大超出 " + maxOverrun + " ns";
    }
}
