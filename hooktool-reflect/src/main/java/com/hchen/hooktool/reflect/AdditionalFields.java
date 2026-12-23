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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 附加字段存储。
 * <p>
 * 用于在不修改类定义的前提下为对象附加额外字段；键按对象身份（{@code ==}）匹配，
 * 不受宿主对象自定义或可变 {@code equals}/{@code hashCode} 的影响。
 * 值若直接或间接引用键，该条目不会被回收，需要调用方自行调用 {@link #remove(Object, String)}。
 * <p>
 * 底层采用无锁并发弱键映射，读写按目标对象并发隔离；键被回收后自动清理。
 *
 * @author 焕晨HChen
 */
final class AdditionalFields {
    private static final Object NULL_SENTINEL = new Object();
    private static final WeakIdentityMap<Object, ConcurrentHashMap<String, Object>> FIELDS =
        new WeakIdentityMap<>();

    private AdditionalFields() {
    }

    /**
     * 设置附加字段。
     *
     * @param target 目标对象
     * @param key    字段键
     * @param value  字段值
     * @return 该键原有的值
     */
    @Nullable
    static Object set(@NonNull Object target, @NonNull String key, @Nullable Object value) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(key, "key must not be null");
        Object wrapped = value == null ? NULL_SENTINEL : value;
        Object[] previous = new Object[1];
        FIELDS.compute(target, existing -> {
            ConcurrentHashMap<String, Object> map = existing != null ? existing : new ConcurrentHashMap<>();
            previous[0] = map.put(key, wrapped);
            return map;
        });
        return unwrap(previous[0]);
    }

    /**
     * 读取附加字段。
     *
     * @param target 目标对象
     * @param key    字段键
     * @return 字段值，不存在时返回 null
     */
    @Nullable
    static Object get(@NonNull Object target, @NonNull String key) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(key, "key must not be null");
        ConcurrentHashMap<String, Object> map = FIELDS.get(target);
        if (map == null) return null;
        return unwrap(map.get(key));
    }

    /**
     * 移除附加字段。
     *
     * @param target 目标对象
     * @param key    字段键
     * @return 被移除的值，不存在时返回 null
     */
    @Nullable
    static Object remove(@NonNull Object target, @NonNull String key) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(key, "key must not be null");
        Object[] removed = new Object[1];
        FIELDS.computeIfPresent(target, map -> {
            removed[0] = map.remove(key);
            return map.isEmpty() ? null : map;
        });
        return unwrap(removed[0]);
    }

    @Nullable
    private static Object unwrap(@Nullable Object value) {
        return value == NULL_SENTINEL ? null : value;
    }
}
