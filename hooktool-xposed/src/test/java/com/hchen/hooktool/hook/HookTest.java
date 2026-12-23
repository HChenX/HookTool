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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hchen.hooktool.entry.XposedTestSupport;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;

import io.github.libxposed.api.XposedInterface;

/**
 * Hook 门面测试：默认类加载器类名重载、一行式工厂与混合重载的 thisObject 跟踪。
 */
class HookTest {

    static class Target {
        public String greet(String name) {
            return "hi:" + name;
        }

        public Target() {
        }

        public Target(String name) {
        }
    }

    static class MixedTarget {
        public static String describe(String value) {
            return "static:" + value;
        }

        public String describe() {
            return "instance";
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

    private static Method greetMethod() throws NoSuchMethodException {
        return Target.class.getDeclaredMethod("greet", String.class);
    }

    private FakeXposed.FakeHookBuilder installGreet(AbsHook hook) {
        Hook.hookMethod(Target.class, "greet", String.class, hook);
        return fake.builders.get(fake.builders.size() - 1);
    }

    // ------------------------- 默认 ClassLoader 类名重载 -------------------------

    @Test
    void classNameOverloadsResolveWithDefaultClassLoader() throws Exception {
        String className = Target.class.getName();
        AbsHook hook = new AbsHook() {
        };

        assertNotNull(Hook.hookMethod(className, "greet", String.class, hook));
        assertEquals(Target.class.getDeclaredMethod("greet", String.class),
            fake.builders.get(0).executable);

        assertNotNull(Hook.hookMethodIfExists(className, "greet", String.class, hook));
        assertNull(Hook.hookMethodIfExists(className, "absent", hook));

        assertNotNull(Hook.hookConstructor(className, String.class, hook));
        assertNotNull(Hook.hookConstructorIfExists(className, String.class, hook));
        assertNull(Hook.hookConstructorIfExists(className, int.class, hook));

        assertEquals(1, Hook.hookAllMethod(className, "greet", hook).length);
        assertEquals(0, Hook.hookAllMethodIfExists(className, "absent", hook).length);
        assertEquals(2, Hook.hookAllConstructor(className, hook).length);
        assertEquals(2, Hook.hookAllConstructorIfExists(className, hook).length);
        assertEquals(0, Hook.hookAllConstructorIfExists("no.such.Class", hook).length);

        assertNotNull(Hook.hookClassInitializer(className, hook));
        assertNotNull(Hook.hookClassInitializerIfExists(className, hook));
        assertNull(Hook.hookClassInitializerIfExists("no.such.Class", hook));
    }

    // ------------------------------- 一行式工厂 -------------------------------

    @Test
    void returnResultSkipsOriginalMethod() throws Throwable {
        FakeXposed.FakeHookBuilder builder = installGreet(Hook.returnResult("short"));
        AbsHookTest.FakeChain chain = new AbsHookTest.FakeChain(greetMethod(), this, "x");

        assertEquals("short", builder.hooker.intercept(chain));
        assertFalse(chain.proceeded);
    }

    @Test
    void doNothingSkipsOriginalMethod() throws Throwable {
        FakeXposed.FakeHookBuilder builder = installGreet(Hook.doNothing());
        AbsHookTest.FakeChain chain = new AbsHookTest.FakeChain(greetMethod(), this, "x");

        assertNull(builder.hooker.intercept(chain));
        assertFalse(chain.proceeded);
    }

    @Test
    void setArgReplacesArgument() throws Throwable {
        FakeXposed.FakeHookBuilder builder = installGreet(Hook.setArg(0, "patched"));
        AbsHookTest.FakeChain chain = new AbsHookTest.FakeChain(greetMethod(), this, "x");

        Object result = builder.hooker.intercept(chain);

        assertEquals("original", result);
        assertArrayEquals(new Object[]{"patched"}, chain.proceededArgs);
    }

    // -------------------- 混合 static / 实例重载的 thisObject 语义 --------------------

    @Test
    void hookAllMethodMixedStaticAndInstanceTracksThisObjectOnSameHook() throws Throwable {
        final Object[] restoredThis = new Object[1];
        AbsHook hook = new AbsHook() {
            @Override
            public void onHotReloaded(Object thisObject, Map<String, Object> inState) {
                restoredThis[0] = thisObject;
            }
        };

        XposedInterface.HookHandle[] handles = Hook.hookAllMethod(MixedTarget.class, "describe", hook);
        assertEquals(2, handles.length);
        assertTrue(hook.mHasInstanceMethod);
        assertEquals(MixedTarget.class.getName(), hook.mKey);

        FakeXposed.FakeHookBuilder instanceBuilder = null;
        FakeXposed.FakeHookBuilder staticBuilder = null;
        for (FakeXposed.FakeHookBuilder builder : fake.builders) {
            if (Modifier.isStatic(builder.executable.getModifiers())) {
                staticBuilder = builder;
            } else {
                instanceBuilder = builder;
            }
        }
        assertNotNull(instanceBuilder);
        assertNotNull(staticBuilder);

        MixedTarget instance = new MixedTarget();
        instanceBuilder.hooker.intercept(new AbsHookTest.FakeChain(instanceBuilder.executable, instance));
        assertSame(instance, hook.mThisObject.get());

        // 静态重载调用的 thisObject 为 null，不得清空已记录的实例宿主引用。
        staticBuilder.hooker.intercept(new AbsHookTest.FakeChain(staticBuilder.executable, null, "v"));
        assertSame(instance, hook.mThisObject.get());

        Map<String, Object> saved = HookRegistry.saveState(null);
        assertSame(instance, saved.get("__hooktool_thisObject:" + MixedTarget.class.getName()));

        // 模拟热重载：新钩子实例重新安装后从状态快照恢复。
        HookRegistry.clear();
        final Object[] restoredAfterReload = new Object[1];
        AbsHook reloaded = new AbsHook() {
            @Override
            public void onHotReloaded(Object thisObject, Map<String, Object> inState) {
                restoredAfterReload[0] = thisObject;
            }
        };
        Hook.hookAllMethod(MixedTarget.class, "describe", reloaded);
        assertTrue(reloaded.mHasInstanceMethod);

        HookRegistry.restoreState(new TestParams.HotReloadedParam(saved));
        assertSame(instance, reloaded.mThisObject.get());
        assertSame(instance, restoredAfterReload[0]);
    }
}
