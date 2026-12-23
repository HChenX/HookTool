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

import android.os.Bundle;

import java.lang.reflect.Proxy;
import java.util.List;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * 热重载参数接口的测试假实现。
 */
public final class TestParams {
    private TestParams() {
    }

    public static XposedModuleInterface.PackageLoadedParam packageLoadedParam(
        String packageName, ClassLoader defaultClassLoader, boolean firstPackage) {
        return (XposedModuleInterface.PackageLoadedParam) Proxy.newProxyInstance(
            XposedModuleInterface.PackageLoadedParam.class.getClassLoader(),
            new Class<?>[]{XposedModuleInterface.PackageLoadedParam.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getPackageName" -> packageName;
                case "getDefaultClassLoader" -> defaultClassLoader;
                case "isFirstPackage" -> firstPackage;
                default -> null;
            }
        );
    }

    public static final class HotReloadedParam implements XposedModuleInterface.HotReloadedParam {
        private final Object mState;
        private List<XposedInterface.HookHandle> mHandles = List.of();
        private String mProcessName = "test";

        public HotReloadedParam(Object state) {
            mState = state;
        }

        public HotReloadedParam withHandles(List<XposedInterface.HookHandle> handles) {
            mHandles = handles;
            return this;
        }

        public HotReloadedParam withProcessName(String processName) {
            mProcessName = processName;
            return this;
        }

        @Override
        public Bundle getExtras() {
            return null;
        }

        @Override
        public Object getSavedInstanceState() {
            return mState;
        }

        @Override
        public List<XposedInterface.HookHandle> getOldHookHandles() {
            return mHandles;
        }

        @Override
        public boolean isSystemServer() {
            return false;
        }

        @Override
        public String getProcessName() {
            return mProcessName;
        }
    }

    public static final class HotReloadingParam implements XposedModuleInterface.HotReloadingParam {
        public Object savedState;
        public boolean saveCalled;

        @Override
        public Bundle getExtras() {
            return null;
        }

        @Override
        public void setSavedInstanceState(Object outState) {
            savedState = outState;
            saveCalled = true;
        }
    }
}
