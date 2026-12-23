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
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

/**
 * 伪资源 ID 与 FNV-1a 哈希的纯逻辑测试。
 *
 * @author 焕晨HChen
 */
class ResInjectHashTest {

    @Test
    void fnv1a32HashMatchesKnownVectors() {
        assertEquals(0x811c9dc5, ResInject.fnv1a32Hash(""));
        assertEquals(0x4f9f2cab, ResInject.fnv1a32Hash("hello"));
        assertEquals(0xe40c292c, ResInject.fnv1a32Hash("a"));
        assertEquals(0xa9f37ed7, ResInject.fnv1a32Hash("foo"));
    }

    @Test
    void fnv1a32HashUsesUtf8Bytes() {
        assertEquals(0xc488f045, ResInject.fnv1a32Hash("中文"));
    }

    @Test
    void createFakeResIdUses0x7ePrefixAndHashLow24Bits() {
        String name = "com.example:string/title";
        int hash = ResInject.fnv1a32Hash(name);
        int id = ResInject.createFakeResId(name);
        assertEquals(0x7e000000 | (hash & 0x00ffffff), id);
        assertEquals(0x7e, id >>> 24);
        assertEquals(0x7e5cf8c0, id);
    }

    @Test
    void createFakeResIdIsDeterministicAndDistinct() {
        assertEquals(ResInject.createFakeResId("res_a"), ResInject.createFakeResId("res_a"));
        assertNotEquals(ResInject.createFakeResId("res_a"), ResInject.createFakeResId("res_b"));
    }
}
