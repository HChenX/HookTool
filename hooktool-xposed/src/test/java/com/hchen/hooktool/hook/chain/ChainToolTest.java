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
package com.hchen.hooktool.hook.chain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.hchen.hooktool.entry.XposedTestSupport;
import com.hchen.hooktool.hook.AbsHook;
import com.hchen.hooktool.hook.FakeXposed;
import com.hchen.hooktool.hook.HookRegistry;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * ChainTool 测试：批量安装中途失败时自动回滚。
 */
class ChainToolTest {

    static class BatchTarget {
        public void ping() {
        }

        public void ping(int value) {
        }

        public void ping(String value) {
        }
    }

    private FakeXposed fake;

    @BeforeEach
    void setUp() {
        HookRegistry.clear();
        fake = new FakeXposed();
        XposedTestSupport.installWrapper(fake);
    }

    @AfterEach
    void tearDown() {
        HookRegistry.clear();
    }

    @Test
    void successfulBatchInstallInstallsAllMatchedMethods() {
        ChainTool.buildChain(BatchTarget.class).findAllMethod("ping").hook(new AbsHook() {
        });

        assertEquals(3, fake.builders.size());
        assertEquals(3, fake.handles.size());
        for (FakeXposed.FakeHookHandle handle : fake.handles) {
            assertEquals(0, handle.unhookCount);
        }
    }

    @Test
    void rollsBackInstalledHandlesWhenBatchInstallFailsMidway() {
        fake.failAtHookCall = 1;

        assertThrows(IllegalStateException.class, () ->
            ChainTool.buildChain(BatchTarget.class).findAllMethod("ping").hook(new AbsHook() {
            }));

        assertEquals(1, fake.handles.size());
        assertEquals(1, fake.handles.get(0).unhookCount);
        assertEquals(0, HookRegistry.getActiveCount());
    }

    @Test
    void rollsBackAllPreviouslyInstalledHandles() {
        fake.failAtHookCall = 2;

        assertThrows(IllegalStateException.class, () ->
            ChainTool.buildChain(BatchTarget.class).findAllMethod("ping").hook(new AbsHook() {
            }));

        assertEquals(2, fake.handles.size());
        assertEquals(1, fake.handles.get(0).unhookCount);
        assertEquals(1, fake.handles.get(1).unhookCount);
        assertEquals(0, HookRegistry.getActiveCount());
    }
}
