/*
 * This file is part of HookTool.
 *
 * HookTool is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation; either version 2.1 of the License, or
 * (at your option) any later version.
 *
 * HookTool is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with HookTool. If not, see <https://www.gnu.org/licenses/lgpl-2.1>.
 *
 * Copyright (C) 2024–2026 HChenX
 */
package com.hchen.hooktool.reflect;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * 基于对象身份（{@code ==} 与 {@link System#identityHashCode(Object)}）的并发弱键映射。
 * <p>
 * 读路径完全无锁；键被 GC 回收后通过 {@link ReferenceQueue} 惰性清理，避免内存泄漏，
 * 也不会受宿主对象自定义或可变 {@code equals}/{@code hashCode} 的影响。
 *
 * @param <K> 键类型
 * @param <V> 值类型
 * @author 焕晨HChen
 */
final class WeakIdentityMap<K, V> {
    private final ConcurrentHashMap<Key, V> mMap = new ConcurrentHashMap<>();
    private final ReferenceQueue<K> mQueue = new ReferenceQueue<>();

    V get(K key) {
        Objects.requireNonNull(key, "key must not be null");
        return mMap.get(new ProbeKey(key));
    }

    V computeIfAbsent(K key, Supplier<V> factory) {
        Objects.requireNonNull(key, "key must not be null");
        V existing = mMap.get(new ProbeKey(key));
        if (existing != null) return existing;

        expungeStaleEntries();
        WeakKey<K> weakKey = new WeakKey<>(key, mQueue);
        V created = factory.get();
        V raced = mMap.putIfAbsent(weakKey, created);
        return raced != null ? raced : created;
    }

    V compute(K key, UnaryOperator<V> remappingFunction) {
        Objects.requireNonNull(key, "key must not be null");
        Objects.requireNonNull(remappingFunction, "remappingFunction must not be null");
        expungeStaleEntries();
        boolean[] ran = new boolean[1];
        V existing = mMap.computeIfPresent(new ProbeKey(key), (k, v) -> {
            ran[0] = true;
            return remappingFunction.apply(v);
        });
        if (ran[0]) return existing;
        return mMap.compute(new WeakKey<>(key, mQueue), (k, v) -> remappingFunction.apply(v));
    }

    V computeIfPresent(K key, UnaryOperator<V> remappingFunction) {
        Objects.requireNonNull(key, "key must not be null");
        Objects.requireNonNull(remappingFunction, "remappingFunction must not be null");
        expungeStaleEntries();
        return mMap.computeIfPresent(new ProbeKey(key), (k, v) -> remappingFunction.apply(v));
    }

    V remove(K key) {
        Objects.requireNonNull(key, "key must not be null");
        expungeStaleEntries();
        return mMap.remove(new ProbeKey(key));
    }

    boolean remove(K key, V expectedValue) {
        Objects.requireNonNull(key, "key must not be null");
        expungeStaleEntries();
        return mMap.remove(new ProbeKey(key), expectedValue);
    }

    void clear() {
        mMap.clear();
        while (mQueue.poll() != null) {
            // drain queue
        }
    }

    Collection<V> liveValues() {
        expungeStaleEntries();
        // 同时清理已被 GC 清空引用但尚未入队的键，确保统计结果准确。
        for (Map.Entry<Key, V> entry : mMap.entrySet()) {
            if (entry.getKey().referent() == null) {
                mMap.remove(entry.getKey(), entry.getValue());
            }
        }
        return mMap.values();
    }

    void expungeStaleEntries() {
        Reference<? extends K> ref;
        while ((ref = mQueue.poll()) != null) {
            mMap.remove(ref);
        }
    }

    private interface Key {
        Object referent();

        int identityHash();
    }

    private static final class ProbeKey implements Key {
        private final Object mReferent;
        private final int mHash;

        ProbeKey(Object referent) {
            mReferent = referent;
            mHash = System.identityHashCode(referent);
        }

        @Override
        public Object referent() {
            return mReferent;
        }

        @Override
        public int identityHash() {
            return mHash;
        }

        @Override
        public int hashCode() {
            return mHash;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof Key other)) return false;
            return mHash == other.identityHash() && mReferent == other.referent();
        }
    }

    private static final class WeakKey<K> extends WeakReference<K> implements Key {
        private final int mHash;

        WeakKey(K referent, ReferenceQueue<K> queue) {
            super(referent, queue);
            mHash = System.identityHashCode(referent);
        }

        @Override
        public Object referent() {
            return get();
        }

        @Override
        public int identityHash() {
            return mHash;
        }

        @Override
        public int hashCode() {
            return mHash;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof Key other)) return false;
            if (mHash != other.identityHash()) return false;
            Object self = get();
            return self != null && self == other.referent();
        }
    }
}
