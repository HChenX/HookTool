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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * TypedArray 越界索引判断的纯逻辑测试。
 *
 * @author 焕晨HChen
 */
class TypedArrayIndexTest {
    private static final int NUM_ENTRIES = 6;
    private static final int RESOURCE_ID = 3;

    @Test
    void acceptsIndicesWithinData() {
        assertTrue(ResInject.isValidTypedArrayIndex(0, NUM_ENTRIES, RESOURCE_ID, 18));
        assertTrue(ResInject.isValidTypedArrayIndex(1, NUM_ENTRIES, RESOURCE_ID, 18));
        assertTrue(ResInject.isValidTypedArrayIndex(2, NUM_ENTRIES, RESOURCE_ID, 18));
        assertFalse(ResInject.isValidTypedArrayIndex(3, NUM_ENTRIES, RESOURCE_ID, 18));
    }

    @Test
    void acceptsTheEntryRejectedByTheOldOffByOneBound() {
        // 旧公式 index >= data.length - RESOURCE_ID - 1 且 index 已乘 NUM_ENTRIES：
        // index 1 -> 6 >= 10 - 3 - 1 = 6，被旧判断误判越界；新判断 6 + 3 = 9 < 10 正确放行。
        assertTrue(ResInject.isValidTypedArrayIndex(1, NUM_ENTRIES, RESOURCE_ID, 10));
        assertFalse(ResInject.isValidTypedArrayIndex(1, NUM_ENTRIES, RESOURCE_ID, 9));
    }

    @Test
    void rejectsNegativeAndInvalidParameters() {
        assertFalse(ResInject.isValidTypedArrayIndex(-1, NUM_ENTRIES, RESOURCE_ID, 18));
        assertFalse(ResInject.isValidTypedArrayIndex(0, 0, RESOURCE_ID, 18));
        assertFalse(ResInject.isValidTypedArrayIndex(0, NUM_ENTRIES, -1, 18));
        assertFalse(ResInject.isValidTypedArrayIndex(0, NUM_ENTRIES, RESOURCE_ID, 0));
        assertFalse(ResInject.isValidTypedArrayIndex(0, NUM_ENTRIES, RESOURCE_ID, 3));
        assertTrue(ResInject.isValidTypedArrayIndex(0, NUM_ENTRIES, RESOURCE_ID, 4));
    }

    @Test
    void doesNotOverflowOnHugeIndex() {
        assertFalse(ResInject.isValidTypedArrayIndex(Integer.MAX_VALUE, NUM_ENTRIES, RESOURCE_ID, Integer.MAX_VALUE));
        assertFalse(ResInject.isValidTypedArrayIndex(357913942, NUM_ENTRIES, RESOURCE_ID, 18));
    }
}
