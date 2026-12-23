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
package com.hchen.hooktool.hook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.os.Bundle;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * HookRegistry 测试：注册、快照、重复键冲突与 saveState/restoreState。
 */
class HookRegistryTest {

    @BeforeEach
    void setUp() {
        HookRegistry.clear();
    }

    @AfterEach
    void tearDown() {
        HookRegistry.clear();
    }

    @Test
    void activeHookSnapshotTracksRegisteredHooks() {
        AbsHook first = new AbsHook() {
        };
        AbsHook second = new AbsHook() {
        };

        Set<AbsHook> snapshot = HookRegistry.getActiveHooks();
        assertTrue(snapshot.contains(first));
        assertTrue(snapshot.contains(second));
        assertEquals(2, HookRegistry.getActiveCount());

        HookRegistry.unregister(first);
        assertEquals(1, HookRegistry.getActiveCount());
        assertFalse(HookRegistry.getActiveHooks().contains(first));
        // 旧快照不受后续变更影响。
        assertTrue(snapshot.contains(first));
    }

    @Test
    void saveStateRejectsDuplicateStateKeys() {
        List<AbsHook> hooks = new ArrayList<>();
        hooks.add(new AbsHook() {
            @Override
            public void onHotReloading(Bundle extras, Map<String, Object> state) {
                state.put("dup", "first");
            }
        });
        hooks.add(new AbsHook() {
            @Override
            public void onHotReloading(Bundle extras, Map<String, Object> state) {
                state.put("dup", "second");
            }
        });

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> HookRegistry.saveState(null));
        assertTrue(error.getMessage().contains("dup"));
    }

    @Test
    void saveStateAndRestoreStateRoundTrip() {
        List<Object> restoredThis = new ArrayList<>();
        List<Map<String, Object>> restoredState = new ArrayList<>();
        AbsHook hook = new AbsHook() {
            @Override
            public void onHotReloading(Bundle extras, Map<String, Object> state) {
                state.put("answer", 42);
            }

            @Override
            public void onHotReloaded(Object thisObject, Map<String, Object> inState) {
                restoredThis.add(thisObject);
                restoredState.add(inState);
            }
        };

        Map<String, Object> saved = HookRegistry.saveState(null);
        assertEquals(42, saved.get("answer"));

        HookRegistry.restoreState(new TestParams.HotReloadedParam(saved));
        assertEquals(1, restoredThis.size());
        assertNull(restoredThis.get(0));
        assertEquals(42, restoredState.get(0).get("answer"));
    }

    @Test
    void restoreStateRestoresTrackedThisObjectForInstanceHook() {
        Object instance = new Object();
        final Object[] restored = new Object[1];
        AbsHook hook = new AbsHook() {
            @Override
            public void onHotReloaded(Object thisObject, Map<String, Object> inState) {
                restored[0] = thisObject;
            }
        };
        hook.mHasInstanceMethod = true;
        hook.mKey = "com.example.Target";

        Map<String, Object> inState = new HashMap<>();
        inState.put("__hooktool_thisObject:com.example.Target", instance);

        HookRegistry.restoreState(new TestParams.HotReloadedParam(inState));
        assertSame(instance, hook.mThisObject.get());
        assertSame(instance, restored[0]);
    }

    @Test
    void saveStateDoesNotSaveThisObjectForStaticOnlyHook() {
        AbsHook hook = new AbsHook() {
        };
        hook.mKey = "com.example.Target";
        hook.mThisObject = new WeakReference<>(new Object());

        Map<String, Object> saved = HookRegistry.saveState(null);
        assertNull(saved.get("__hooktool_thisObject:com.example.Target"));
    }

    @Test
    void tracksDistinctHooksByIdentityEvenWhenEqualsMatches() {
        class EqualHook extends AbsHook {
            @Override
            public boolean equals(Object obj) {
                return obj instanceof EqualHook;
            }

            @Override
            public int hashCode() {
                return 42;
            }
        }
        AbsHook first = new EqualHook();
        AbsHook second = new EqualHook();

        assertEquals(2, HookRegistry.getActiveCount());
        Set<AbsHook> snapshot = HookRegistry.getActiveHooks();
        assertTrue(snapshot.contains(first));
        assertTrue(snapshot.contains(second));

        HookRegistry.unregister(first);
        assertEquals(1, HookRegistry.getActiveCount());
        assertTrue(HookRegistry.getActiveHooks().contains(second));
    }
}
