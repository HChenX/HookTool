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
package com.hchen.hooktool.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hchen.hooktool.config.HookConfig;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Set;

/**
 * LogExpand 日志标签推断与缓存行为测试。
 *
 * @author 焕晨HChen
 */
class LogExpandTest {
    private static final String TEST_LOG_TAG = "LogExpandTestTag";
    private static final String TEST_PACKAGE = "com.hchen.hooktool.log";

    @BeforeEach
    void setUp() {
        HookConfig.setLogTag(TEST_LOG_TAG);
        HookConfig.setLogExpandPaths(Set.of());
        HookConfig.setLogExpandIgnoreClassNames(Set.of());
        tagCache().clear();
    }

    @AfterEach
    void tearDown() {
        HookConfig.setLogTag("Unknown");
        HookConfig.setLogExpandPaths(Set.of());
        HookConfig.setLogExpandIgnoreClassNames(Set.of());
        tagCache().clear();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> tagCache() {
        try {
            Field field = LogExpand.class.getDeclaredField("TAG_CACHE");
            field.setAccessible(true);
            return (Map<String, String>) field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void emptyPathsShortCircuitReturnLogTag() {
        assertEquals(TEST_LOG_TAG, LogExpand.getTag());
        assertTrue(tagCache().isEmpty());
    }

    @Test
    void matchingPathReturnsDerivedTag() {
        HookConfig.setLogExpandPaths(Set.of(TEST_PACKAGE));

        assertEquals("LogExpand", LogExpand.getTag());
    }

    @Test
    void repeatedCallsReturnSameCachedTag() {
        HookConfig.setLogExpandPaths(Set.of(TEST_PACKAGE));

        String first = LogExpand.getTag();
        String second = LogExpand.getTag();

        assertEquals("LogExpand", first);
        assertSame(first, second);
        assertTrue(tagCache().containsKey("com.hchen.hooktool.log.LogExpand"));
    }

    @Test
    void changingPathsRefreshesTagCache() {
        HookConfig.setLogExpandPaths(Set.of(TEST_PACKAGE));
        assertEquals("LogExpand", LogExpand.getTag());
        assertFalse(tagCache().isEmpty());

        HookConfig.setLogExpandPaths(Set.of("com.example.other"));
        assertEquals(TEST_LOG_TAG, LogExpand.getTag());
        assertTrue(tagCache().isEmpty());

        HookConfig.setLogExpandPaths(Set.of(TEST_PACKAGE));
        assertEquals("LogExpand", LogExpand.getTag());
        assertFalse(tagCache().isEmpty());
    }

    @Test
    void changingIgnoreClassNamesRefreshesTagCache() {
        HookConfig.setLogExpandPaths(Set.of(TEST_PACKAGE));
        assertEquals("LogExpand", LogExpand.getTag());
        assertTrue(tagCache().containsKey("com.hchen.hooktool.log.LogExpand"));

        HookConfig.setLogExpandIgnoreClassNames(
            Set.of("com.hchen.hooktool.log.LogExpand"));
        assertEquals("LogExpandTest", LogExpand.getTag());
        assertFalse(tagCache().containsKey("com.hchen.hooktool.log.LogExpand"));
        assertTrue(tagCache().containsKey("com.hchen.hooktool.log.LogExpandTest"));
    }

    @Test
    void prefixMatchRequiresDotBoundary() {
        HookConfig.setLogExpandPaths(Set.of("com.hchen.hooktool.log.LogExp"));
        assertEquals(TEST_LOG_TAG, LogExpand.getTag());

        HookConfig.setLogExpandPaths(Set.of("com.hchen.hooktool.log.LogExpand"));
        assertEquals("LogExpand", LogExpand.getTag());
    }
}
