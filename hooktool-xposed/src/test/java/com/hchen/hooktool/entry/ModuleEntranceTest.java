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
package com.hchen.hooktool.entry;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.os.Bundle;

import com.hchen.hooktool.hook.AbsHook;
import com.hchen.hooktool.hook.FakeXposed;
import com.hchen.hooktool.hook.HookRegistry;
import com.hchen.hooktool.hook.RecordingHostEnv;
import com.hchen.hooktool.hook.TestParams;
import com.hchen.hooktool.host.Host;
import com.hchen.hooktool.reflect.ReflectEnv;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * ModuleEntrance 热重载流程测试：键冲突拒绝、状态恢复与旧句柄解除。
 */
class ModuleEntranceTest {

    static class TestEntrance extends ModuleEntrance {
        boolean allowed = true;
        String lastAllowedPackage;
        boolean failOnHotReloaded;
        Map<String, Object> reloadingState = new HashMap<>();
        int hotReloadedCount;
        ClassLoader restoredClassLoader;

        @Override
        public void loadConfig() {
        }

        @Override
        public boolean isHotReloadingAllowed(String packageName) {
            lastAllowedPackage = packageName;
            return allowed;
        }

        @Override
        public Map<String, Object> handleHotReloading(Bundle extras) {
            return reloadingState;
        }

        @Override
        public void handleHotReloaded(XposedModuleInterface.HotReloadedParam param,
                                      ClassLoader classLoader) {
            hotReloadedCount++;
            restoredClassLoader = classLoader;
            if (failOnHotReloaded) {
                throw new IllegalStateException("boom");
            }
        }
    }

    private RecordingHostEnv env;
    private ClassLoader loader;

    @BeforeEach
    void setUp() {
        HookRegistry.clear();
        env = new RecordingHostEnv();
        Host.set(env);
        loader = ModuleEntranceTest.class.getClassLoader();
        ModuleData.setClassLoader(loader);
    }

    @AfterEach
    void tearDown() {
        HookRegistry.clear();
        Host.reset();
        ReflectEnv.setDefaultClassLoader(null);
    }

    @Test
    void hotReloadingRejectsStateKeyCollision() {
        TestEntrance entrance = new TestEntrance();
        entrance.reloadingState.put("dup", "module");

        List<AbsHook> hooks = new ArrayList<>();
        hooks.add(new AbsHook() {
            @Override
            public void onHotReloading(Bundle extras, Map<String, Object> state) {
                state.put("dup", "hook");
            }
        });

        TestParams.HotReloadingParam param = new TestParams.HotReloadingParam();
        assertFalse(entrance.onHotReloading(param));
        assertFalse(param.saveCalled);
        assertNull(param.savedState);
        // 拒绝时不得清空注册表。
        assertTrue(HookRegistry.getActiveHooks().contains(hooks.get(0)));
    }

    @Test
    void hotReloadingSavesMergedStateAndClearsRegistry() {
        TestEntrance entrance = new TestEntrance();
        entrance.reloadingState.put("module", 1);

        AbsHook hook = new AbsHook() {
            @Override
            public void onHotReloading(Bundle extras, Map<String, Object> state) {
                state.put("hook", 2);
            }
        };

        TestParams.HotReloadingParam param = new TestParams.HotReloadingParam();
        assertTrue(entrance.onHotReloading(param));
        assertTrue(param.saveCalled);

        @SuppressWarnings("unchecked")
        Map<String, Object> saved = (Map<String, Object>) param.savedState;
        assertEquals(1, saved.get("module"));
        assertEquals(2, saved.get("hook"));
        assertSame(loader, saved.get(ModuleData.MODULE_HOST_CLASSLOADER));
        assertEquals(0, HookRegistry.getActiveCount());
    }

    @Test
    void hotReloadedRestoresClassLoaderPackageAndHookState() {
        ClassLoader alternate = new ClassLoader() {
        };
        Map<String, Object> state = new HashMap<>();
        state.put(ModuleData.MODULE_HOST_CLASSLOADER, alternate);
        state.put("module_entrance_package", "com.example.target");

        List<Map<String, Object>> hookStates = new ArrayList<>();
        List<AbsHook> hooks = new ArrayList<>();
        hooks.add(new AbsHook() {
            @Override
            public void onHotReloaded(Object thisObject, Map<String, Object> inState) {
                hookStates.add(inState);
            }
        });

        TestEntrance entrance = new TestEntrance();
        entrance.onHotReloaded(new TestParams.HotReloadedParam(state));

        assertSame(alternate, ModuleData.getClassLoader());
        assertEquals(1, entrance.hotReloadedCount);
        assertSame(alternate, entrance.restoredClassLoader);
        assertEquals(1, hookStates.size());
        assertSame(state, hookStates.get(0));

        // 包名已恢复：下一次策略回调能拿到保存时的包名。
        entrance.onHotReloading(new TestParams.HotReloadingParam());
        assertEquals("com.example.target", entrance.lastAllowedPackage);
    }

    @Test
    void hotReloadedUnhooksEachOldHandleExactlyOnce() {
        FakeXposed.FakeHookHandle first = new FakeXposed.FakeHookHandle(null);
        FakeXposed.FakeHookHandle second = new FakeXposed.FakeHookHandle(null);
        List<XposedInterface.HookHandle> handles = List.of(first, second);

        Map<String, Object> state = new HashMap<>();
        state.put(ModuleData.MODULE_HOST_CLASSLOADER, loader);
        TestEntrance entrance = new TestEntrance();
        entrance.onHotReloaded(new TestParams.HotReloadedParam(state).withHandles(handles));

        assertEquals(1, first.unhookCount);
        assertEquals(1, second.unhookCount);
    }

    @Test
    void hotReloadedUnhookFailureDoesNotBlockRemainingHandles() {
        FakeXposed.FakeHookHandle broken = new FakeXposed.FakeHookHandle(null);
        broken.failOnUnhook = true;
        FakeXposed.FakeHookHandle ok = new FakeXposed.FakeHookHandle(null);

        Map<String, Object> state = new HashMap<>();
        state.put(ModuleData.MODULE_HOST_CLASSLOADER, loader);
        TestEntrance entrance = new TestEntrance();

        assertDoesNotThrow(() -> entrance.onHotReloaded(
            new TestParams.HotReloadedParam(state)
                .withHandles(List.<XposedInterface.HookHandle>of(broken, ok))));

        assertEquals(1, broken.unhookCount);
        assertEquals(1, ok.unhookCount);
        assertEquals(1, entrance.hotReloadedCount);
    }

    @Test
    void unhookAllLogsWarningAndContinues() throws Exception {
        FakeXposed.FakeHookHandle broken = new FakeXposed.FakeHookHandle(null);
        broken.failOnUnhook = true;
        FakeXposed.FakeHookHandle ok = new FakeXposed.FakeHookHandle(null);

        Method method = ModuleEntrance.class.getDeclaredMethod("unhookAll", List.class);
        method.setAccessible(true);
        method.invoke(null, List.<XposedInterface.HookHandle>of(broken, ok));

        assertEquals(1, ok.unhookCount);
        assertTrue(env.logs.stream().anyMatch(message -> message.contains("Failed to unhook")));
    }

    @Test
    void hotReloadedFailureBeforeUnhookStillUnhooksInFinally() {
        TestEntrance entrance = new TestEntrance();
        FakeXposed.FakeHookHandle handle = new FakeXposed.FakeHookHandle(null);
        Map<String, Object> state = new HashMap<>(); // 缺少 classloader，提前抛 NPE

        assertThrows(NullPointerException.class, () -> entrance.onHotReloaded(
            new TestParams.HotReloadedParam(state)
                .withHandles(List.<XposedInterface.HookHandle>of(handle))));
        assertEquals(1, handle.unhookCount);
    }

    @Test
    void hotReloadedFailureAfterUnhookDoesNotUnhookTwice() {
        TestEntrance entrance = new TestEntrance();
        entrance.failOnHotReloaded = true;
        FakeXposed.FakeHookHandle handle = new FakeXposed.FakeHookHandle(null);

        Map<String, Object> state = new HashMap<>();
        state.put(ModuleData.MODULE_HOST_CLASSLOADER, loader);

        assertThrows(IllegalStateException.class, () -> entrance.onHotReloaded(
            new TestParams.HotReloadedParam(state)
                .withHandles(List.<XposedInterface.HookHandle>of(handle))));
        assertEquals(1, handle.unhookCount);
    }

    @Test
    void hotReloadPreservesMultiPackageClassLoaders() {
        ClassLoader pkgALoader = new ClassLoader() {
        };
        ClassLoader pkgBLoader = new ClassLoader() {
        };
        TestEntrance oldEntrance = new TestEntrance();
        oldEntrance.onPackageLoaded(TestParams.packageLoadedParam("com.example.a", pkgALoader, true));
        oldEntrance.onPackageLoaded(TestParams.packageLoadedParam("com.example.b", pkgBLoader, false));
        assertSame(pkgALoader, oldEntrance.getPackageClassLoader("com.example.a"));
        assertSame(pkgBLoader, oldEntrance.getPackageClassLoader("com.example.b"));

        TestParams.HotReloadingParam reloadingParam = new TestParams.HotReloadingParam();
        assertTrue(oldEntrance.onHotReloading(reloadingParam));

        TestEntrance newEntrance = new TestEntrance();
        newEntrance.onHotReloaded(new TestParams.HotReloadedParam(reloadingParam.savedState));
        assertSame(pkgALoader, newEntrance.getPackageClassLoader("com.example.a"));
        assertSame(pkgBLoader, newEntrance.getPackageClassLoader("com.example.b"));
    }
}
