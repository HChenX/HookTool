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
package com.hchen.hooktool.res;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * {@link ResInject.ScopedResIdCache} 跨 Resources 隔离与容量上限测试。
 */
class ResInjectCacheTest {

    @Test
    void sameResIdIsIsolatedAcrossDistinctResourcesScopes() {
        ResInject.ScopedResIdCache cache = new ResInject.ScopedResIdCache(64);
        Object resA = new Object();
        Object resB = new Object();
        int sharedId = 0x7f080001;

        cache.put(resA, sharedId, "from-pkg-a");
        cache.put(resB, sharedId, "from-pkg-b");

        assertEquals("from-pkg-a", cache.get(resA, sharedId));
        assertEquals("from-pkg-b", cache.get(resB, sharedId));
        assertEquals(2, cache.scopeCount());

        cache.clear();
        assertNull(cache.get(resA, sharedId));
        assertNull(cache.get(resB, sharedId));
        assertEquals(0, cache.scopeCount());
    }

    @Test
    void respectsMaxEntriesPerScope() {
        ResInject.ScopedResIdCache cache = new ResInject.ScopedResIdCache(2);
        Object res = new Object();

        cache.put(res, 1, "one");
        cache.put(res, 2, "two");
        cache.put(res, 3, "three");

        assertEquals("one", cache.get(res, 1));
        assertEquals("two", cache.get(res, 2));
        assertNull(cache.get(res, 3));
    }
}
