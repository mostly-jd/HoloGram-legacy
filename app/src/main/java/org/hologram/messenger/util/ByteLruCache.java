package org.hologram.messenger.util;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Resizable LRU for API 16, including a byte budget of zero. */
public abstract class ByteLruCache<K, V> {
    private static final class Entry<V> {
        final V value;
        final long bytes;

        Entry(V value, long bytes) { this.value = value; this.bytes = bytes; }
    }

    private final LinkedHashMap<K, Entry<V>> entries = new LinkedHashMap<>(16, 0.75f, true);
    private long limit;
    private long size;

    protected ByteLruCache(long limit) { this.limit = Math.max(0, limit); }
    protected abstract long sizeOf(K key, V value);

    public synchronized V get(K key) {
        Entry<V> entry = entries.get(key);
        return entry == null ? null : entry.value;
    }

    public synchronized void put(K key, V value) {
        remove(key);
        long bytes = Math.max(1L, sizeOf(key, value));
        if (bytes > limit) return;
        trim(limit - bytes);
        entries.put(key, new Entry<>(value, bytes));
        size += bytes;
    }

    public synchronized void remove(K key) {
        Entry<V> entry = entries.remove(key);
        if (entry != null) size -= entry.bytes;
    }

    public synchronized void setLimit(long bytes) {
        limit = Math.max(0, bytes);
        trim(limit);
    }

    public synchronized long size() { return size; }

    public synchronized void clear() {
        entries.clear();
        size = 0L;
    }

    private void trim(long bytes) {
        if (size <= bytes) return;
        Iterator<Map.Entry<K, Entry<V>>> iter = entries.entrySet().iterator();
        while (size > bytes && iter.hasNext()) {
            size -= iter.next().getValue().bytes;
            iter.remove();
        }
    }
}
