package edu.wfust.learning.ai;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 线程安全且容量严格有界的 LRU 内存回退映射（JDK 21 虚拟线程友好，使用 ReentrantLock 替代 synchronized）：
 * 杜绝 512m 容器下无界 ConcurrentHashMap OOM，以及单用户超限触发全站 map.clear() 的雪崩 DoS。
 */
public final class BoundedLruMap<K, V> {
    private final ReentrantLock lock = new ReentrantLock();
    private final LinkedHashMap<K, V> map;

    public BoundedLruMap(int maxEntries) {
        int cap = Math.max(16, maxEntries);
        this.map = new LinkedHashMap<>(Math.min(64, cap), 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > cap;
            }
        };
    }

    public V get(K key) {
        if (key == null) {
            return null;
        }
        lock.lock();
        try {
            return map.get(key);
        } finally {
            lock.unlock();
        }
    }

    public void put(K key, V value) {
        if (key == null || value == null) {
            return;
        }
        lock.lock();
        try {
            map.put(key, value);
        } finally {
            lock.unlock();
        }
    }

    public V remove(K key) {
        if (key == null) {
            return null;
        }
        lock.lock();
        try {
            return map.remove(key);
        } finally {
            lock.unlock();
        }
    }

    public int size() {
        lock.lock();
        try {
            return map.size();
        } finally {
            lock.unlock();
        }
    }
}
