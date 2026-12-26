package mcjty.lostcities.varia;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntSupplier;

public class TimedCache<K, V> {

    private static class Entry<V> {
        private final V value;
        private volatile long lastAccess;
        private final AtomicInteger activeUsers = new AtomicInteger();

        private Entry(V value, long lastAccess) {
            this.value = value;
            this.lastAccess = lastAccess;
        }
    }

    private final ConcurrentMap<K, Entry<V>> cache = new ConcurrentHashMap<>();
    private final IntSupplier ttlSecondsSupplier;
    private final AtomicLong nextCleanupAt;
    private long sweeps;
    private long removed;
    private long totalNanos;
    private long maxNanos;

    /** 当前物理条目与自上次清空以来的全表清扫统计，不保留键和值。 */
    public record Snapshot(int entries, long sweeps, long removed, long totalNanos, long maxNanos) {}

    /** 查询不触发清扫，也不刷新任何键的访问时间。 */
    public synchronized Snapshot snapshot() {
        return new Snapshot(cache.size(), sweeps, removed, totalNanos, maxNanos);
    }

    public TimedCache(IntSupplier ttlSecondsSupplier) {
        this.ttlSecondsSupplier = ttlSecondsSupplier;
        this.nextCleanupAt = new AtomicLong(System.currentTimeMillis());
    }

    /** 清空时重置本表统计，保持原有下一次清扫的调度时间。 */
    public void clear() {
        cache.clear();
        synchronized (this) {
            sweeps = removed = totalNanos = maxNanos = 0;
        }
    }

    public V get(K key) {
        long now = System.currentTimeMillis();
        Entry<V> entry = cache.get(key);
        if (entry == null) {
            maybeCleanup(now);
            return null;
        }
        if (isExpired(entry, now)) {
            cache.remove(key, entry);
            maybeCleanup(now);
            return null;
        }
        entry.lastAccess = now;
        maybeCleanup(now);
        return entry.value;
    }

    public void put(K key, V value) {
        long now = System.currentTimeMillis();
        cache.put(key, new Entry<>(value, now));
        maybeCleanup(now);
    }

    public V computeIfAbsent(K key, Function<K, V> supplier) {
        long now = System.currentTimeMillis();
        Entry<V> cached = cache.get(key);
        if (cached != null && !isExpired(cached, now)) {
            cached.lastAccess = now;
            maybeCleanup(now);
            return cached.value;
        }
        Entry<V> entry = cache.compute(key, (k, current) -> {
            if (current != null && !isExpired(current, now)) {
                current.lastAccess = now;
                return current;
            }
            V value = supplier.apply(k);
            return value == null ? null : new Entry<>(value, now);
        });
        maybeCleanup(now);
        return entry == null ? null : entry.value;
    }

    public <R> R withPinnedValue(K key, Function<K, V> supplier, Function<V, R> action) {
        long now = System.currentTimeMillis();
        Entry<V> entry = cache.compute(key, (k, current) -> {
            if (current == null || isExpired(current, now) && current.activeUsers.get() == 0) {
                V value = supplier.apply(k);
                current = value == null ? null : new Entry<>(value, now);
            }
            if (current != null) {
                current.lastAccess = now;
                current.activeUsers.incrementAndGet();
            }
            return current;
        });
        if (entry == null) {
            maybeCleanup(now);
            return null;
        }
        try {
            return action.apply(entry.value);
        } finally {
            entry.lastAccess = System.currentTimeMillis();
            entry.activeUsers.decrementAndGet();
            maybeCleanup(entry.lastAccess);
        }
    }

    private boolean isExpired(Entry<V> entry, long now) {
        return now - entry.lastAccess >= getTtlMillis();
    }

    private void maybeCleanup(long now) {
        long scheduledAt = nextCleanupAt.get();
        if (now < scheduledAt || !nextCleanupAt.compareAndSet(scheduledAt, now + getCleanupIntervalMillis())) {
            return;
        }
        cleanup(now);
    }

    /** 只对原有全表清扫计时，逐键重检过期和使用状态，单键访问不增加计数。 */
    private void cleanup(long now) {
        long start = System.nanoTime();
        long ttlMillis = getTtlMillis();
        // 单线程遍历中复用同一删除函数，计入实际删除量，避免把并发插入误算成清扫差值。
        int[] expired = {0};
        BiFunction<K, Entry<V>, Entry<V>> expire = (key, entry) -> {
            if ((ttlMillis <= 0 || now - entry.lastAccess >= ttlMillis) && entry.activeUsers.get() == 0) {
                expired[0]++;
                return null;
            }
            return entry;
        };
        cache.forEach((key, ignored) -> cache.computeIfPresent(key, expire));
        long elapsed = System.nanoTime() - start;
        synchronized (this) {
            sweeps++;
            removed += expired[0];
            totalNanos += elapsed;
            maxNanos = Math.max(maxNanos, elapsed);
        }
    }

    private long getCleanupIntervalMillis() {
        long ttlMillis = getTtlMillis();
        return Math.max(1000L, ttlMillis / 2);
    }

    private long getTtlMillis() {
        int ttlSeconds = ttlSecondsSupplier.getAsInt();
        if (ttlSeconds <= 0) {
            return 0L;
        }
        return ttlSeconds * 1000L;
    }
}
