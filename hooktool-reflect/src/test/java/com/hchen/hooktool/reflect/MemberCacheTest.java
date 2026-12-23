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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * MemberCache 失败缓存测试：命中负缓存时不重复查找，同时保留当前调用点的异常堆栈。
 */
class MemberCacheTest {

    @Test
    void negativeCacheSkipsLookupWithoutFreezingStackTrace() {
        MemberCache<String> cache = new MemberCache<>();
        AtomicInteger lookups = new AtomicInteger();

        ReflectException first = assertThrows(ReflectException.class, () -> firstCallSite(cache, lookups));
        ReflectException second = assertThrows(ReflectException.class, () -> secondCallSite(cache, lookups));

        assertEquals(1, lookups.get());
        assertTrue(cache.isMissing(String.class, "absent"));
        assertTrue(hasFrame(first, "firstCallSite"));
        assertTrue(hasFrame(second, "secondCallSite"));
    }

    @Test
    void softSlotSurvivesMinorGcWithoutThrashing() {
        MemberCache<Object> cache = new MemberCache<>();
        AtomicInteger lookups = new AtomicInteger();

        Object first = cache.get(String.class, "soft-key",
            key -> {
                lookups.incrementAndGet();
                return MemberCache.Slot.of(new Object());
            },
            () -> new IllegalStateException("unexpected"));

        System.gc();

        Object second = cache.get(String.class, "soft-key",
            key -> {
                lookups.incrementAndGet();
                return MemberCache.Slot.of(new Object());
            },
            () -> new IllegalStateException("unexpected"));

        assertEquals(1, lookups.get());
        assertTrue(first == second);
    }

    private static String firstCallSite(MemberCache<String> cache, AtomicInteger lookups) {
        return cache.get(String.class, "absent",
            key -> {
                lookups.incrementAndGet();
                return MemberCache.Slot.empty();
            },
            () -> new ReflectException(ReflectException.Kind.METHOD_NOT_FOUND, "absent", "missing"));
    }

    private static String secondCallSite(MemberCache<String> cache, AtomicInteger lookups) {
        return cache.get(String.class, "absent",
            key -> {
                lookups.incrementAndGet();
                return MemberCache.Slot.empty();
            },
            () -> new ReflectException(ReflectException.Kind.METHOD_NOT_FOUND, "absent", "missing"));
    }

    private static boolean hasFrame(Throwable throwable, String methodName) {
        for (StackTraceElement element : throwable.getStackTrace()) {
            if (methodName.equals(element.getMethodName())) {
                return true;
            }
        }
        return false;
    }
}
