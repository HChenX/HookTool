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

import java.util.HashMap;
import java.util.Map;

/**
 * 替换规则匹配（含 * 通配包名）的纯逻辑测试，不依赖 Android Resources。
 *
 * @author 焕晨HChen
 */
class ResInjectRuleMatchTest {

    private static Map<String, ResInject.ReplacementType> rules() {
        Map<String, ResInject.ReplacementType> map = new HashMap<>();
        map.put("com.example:string/title", ResInject.ReplacementType.ID);
        map.put("*:string/shared", ResInject.ReplacementType.DENSITY);
        return map;
    }

    @Test
    void exactPackageTypeNameMatches() {
        assertEquals(ResInject.ReplacementType.ID,
            ResInject.findReplacement(rules(), "com.example", "string", "title"));
    }

    @Test
    void wildcardPackageMatches() {
        assertEquals(ResInject.ReplacementType.DENSITY,
            ResInject.findReplacement(rules(), "com.other.app", "string", "shared"));
    }

    @Test
    void missReturnsNull() {
        assertNull(ResInject.findReplacement(rules(), "com.example", "string", "missing"));
        assertNull(ResInject.findReplacement(rules(), "com.example", "color", "title"));
        assertNull(ResInject.findReplacement(new HashMap<>(), "com.example", "string", "title"));
    }

    @Test
    void exactRuleWinsOverWildcardRule() {
        Map<String, ResInject.ReplacementType> map = new HashMap<>();
        map.put("com.example:string/title", ResInject.ReplacementType.OBJECT);
        map.put("*:string/title", ResInject.ReplacementType.ID);
        assertEquals(ResInject.ReplacementType.OBJECT,
            ResInject.findReplacement(map, "com.example", "string", "title"));
        assertEquals(ResInject.ReplacementType.ID,
            ResInject.findReplacement(map, "com.other", "string", "title"));
    }

    @Test
    void nullNamesMiss() {
        assertNull(ResInject.findReplacement(rules(), null, "string", "title"));
        assertNull(ResInject.findReplacement(rules(), "com.example", null, "title"));
        assertNull(ResInject.findReplacement(rules(), "com.example", "string", null));
    }
}
