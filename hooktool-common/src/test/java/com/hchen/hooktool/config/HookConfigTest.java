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
package com.hchen.hooktool.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

/**
 * HookConfig 日志展开路径快照的行为测试。
 *
 * @author 焕晨HChen
 */
class HookConfigTest {

    @BeforeEach
    void setUp() {
        HookConfig.setLogExpandPaths(Set.of());
        HookConfig.setLogExpandIgnoreClassNames(Set.of());
    }

    @AfterEach
    void tearDown() {
        HookConfig.setLogExpandPaths(Set.of());
        HookConfig.setLogExpandIgnoreClassNames(Set.of());
    }

    @Test
    void setLogExpandPathsCopiesInputIntoImmutableSnapshot() {
        Set<String> source = new HashSet<>();
        source.add("com.example.hook");
        HookConfig.setLogExpandPaths(source);

        Set<String> snapshot = HookConfig.getLogExpandPaths();
        assertEquals(Set.of("com.example.hook"), snapshot);

        source.add("com.example.other");
        assertFalse(HookConfig.getLogExpandPaths().contains("com.example.other"));
        assertEquals(Set.of("com.example.hook"), HookConfig.getLogExpandPaths());

        assertThrows(UnsupportedOperationException.class, () -> snapshot.add("com.example.new"));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.remove("com.example.hook"));
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
    }

    @Test
    void getLogExpandPathsReturnsSameSnapshotReference() {
        HookConfig.setLogExpandPaths(Set.of("com.example.hook"));

        Set<String> first = HookConfig.getLogExpandPaths();
        Set<String> second = HookConfig.getLogExpandPaths();

        assertSame(first, second);
    }

    @Test
    void setLogExpandPathsReplacesSnapshotReference() {
        HookConfig.setLogExpandPaths(Set.of("com.example.hook"));
        Set<String> before = HookConfig.getLogExpandPaths();

        HookConfig.setLogExpandPaths(Set.of("com.example.other"));
        Set<String> after = HookConfig.getLogExpandPaths();

        assertNotSame(before, after);
        assertEquals(Set.of("com.example.other"), after);
    }

    @Test
    void setLogExpandIgnoreClassNamesCopiesInputIntoImmutableSnapshot() {
        Set<String> source = new HashSet<>();
        source.add("com.example.Hook");
        HookConfig.setLogExpandIgnoreClassNames(source);

        Set<String> snapshot = HookConfig.getLogExpandIgnoreClassNames();
        assertEquals(Set.of("com.example.Hook"), snapshot);

        source.add("com.example.Other");
        assertFalse(HookConfig.getLogExpandIgnoreClassNames().contains("com.example.Other"));

        assertThrows(UnsupportedOperationException.class, () -> snapshot.add("com.example.New"));
    }

    @Test
    void getLogExpandIgnoreClassNamesReturnsSameSnapshotReference() {
        HookConfig.setLogExpandIgnoreClassNames(Set.of("com.example.Hook"));

        assertSame(HookConfig.getLogExpandIgnoreClassNames(),
            HookConfig.getLogExpandIgnoreClassNames());
    }

    @Test
    void setLogExpandIgnoreClassNamesReplacesSnapshotReference() {
        HookConfig.setLogExpandIgnoreClassNames(Set.of("com.example.Hook"));
        Set<String> before = HookConfig.getLogExpandIgnoreClassNames();

        HookConfig.setLogExpandIgnoreClassNames(Set.of("com.example.Other"));
        Set<String> after = HookConfig.getLogExpandIgnoreClassNames();

        assertNotSame(before, after);
        assertEquals(Set.of("com.example.Other"), after);
    }

    @Test
    void defaultEmptySnapshotIsImmutable() {
        HookConfig.setLogExpandPaths(Set.of());
        HookConfig.setLogExpandIgnoreClassNames(Set.of());

        assertTrue(HookConfig.getLogExpandPaths().isEmpty());
        assertTrue(HookConfig.getLogExpandIgnoreClassNames().isEmpty());
        assertThrows(UnsupportedOperationException.class,
            () -> HookConfig.getLogExpandPaths().add("com.example.hook"));
    }

    @Test
    void logOffAndNullSafetyChecks() {
        int previousLevel = HookConfig.getLogLevel();
        try {
            HookConfig.setLogLevel(HookConfig.LOG_OFF);
            assertEquals(HookConfig.LOG_OFF, HookConfig.getLogLevel());
            assertTrue(HookConfig.LOG_OFF < HookConfig.LOG_E);
            assertThrows(NullPointerException.class, () -> HookConfig.setLogTag(null));
            assertThrows(NullPointerException.class, () -> HookConfig.setPrefsName(null));
        } finally {
            HookConfig.setLogLevel(previousLevel);
        }
    }
}
