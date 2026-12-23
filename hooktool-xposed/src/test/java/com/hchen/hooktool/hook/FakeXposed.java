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

import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.ParcelFileDescriptor;


import java.io.FileNotFoundException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import io.github.libxposed.api.XposedInterface;

/**
 * 测试用的 XposedInterface 假实现，记录安装的 HookBuilder 与句柄。
 */
public final class FakeXposed implements XposedInterface {
    public final List<FakeHookBuilder> builders = new ArrayList<>();
    public final List<FakeHookHandle> handles = new ArrayList<>();
    public int hookCallCount;
    public int failAtHookCall = -1;
    public Predicate<Executable> failWhen;

    @Override
    public HookBuilder hook(Executable origin) {
        int index = hookCallCount++;
        if (index == failAtHookCall || (failWhen != null && failWhen.test(origin))) {
            throw new IllegalStateException("Fake hook failure for: " + origin);
        }
        FakeHookBuilder builder = new FakeHookBuilder(origin, this);
        builders.add(builder);
        return builder;
    }

    @Override
    public HookBuilder hookClassInitializer(Class<?> origin) {
        int index = hookCallCount++;
        if (index == failAtHookCall) {
            throw new IllegalStateException("Fake hook failure for: " + origin);
        }
        FakeHookBuilder builder = new FakeHookBuilder(null, this);
        builders.add(builder);
        return builder;
    }
    @Override
    public String getFrameworkName() {
        return "FakeXposed";
    }
    @Override
    public String getFrameworkVersion() {
        return "1.0";
    }

    @Override
    public long getFrameworkVersionCode() {
        return 1L;
    }

    @Override
    public long getFrameworkProperties() {
        return 0L;
    }

    @Override
    public boolean deoptimize(Executable executable) {
        return false;
    }
    @Override
    public Invoker<?, Method> getInvoker(Method method) {
        throw new UnsupportedOperationException();
    }
    @Override
    public <T> CtorInvoker<T> getInvoker(Constructor<T> constructor) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void log(int priority, String tag, String msg) {
    }

    @Override
    public void log(int priority, String tag, String msg, Throwable tr) {
    }
    @Override
    public SharedPreferences getRemotePreferences(String group) {
        throw new UnsupportedOperationException();
    }
    @Override
    public ApplicationInfo getModuleApplicationInfo() {
        throw new UnsupportedOperationException();
    }
    @Override
    public String[] listRemoteFiles() {
        throw new UnsupportedOperationException();
    }
    @Override
    public ParcelFileDescriptor openRemoteFile(String name) throws FileNotFoundException {
        throw new UnsupportedOperationException();
    }

    public static final class FakeHookBuilder implements XposedInterface.HookBuilder {
        public final Executable executable;
        public int priority = XposedInterface.PRIORITY_DEFAULT;
        public XposedInterface.ExceptionMode exceptionMode;
        public String id;
        public XposedInterface.Hooker hooker;
        public FakeHookHandle handle;
        private final FakeXposed owner;

        FakeHookBuilder(Executable executable, FakeXposed owner) {
            this.executable = executable;
            this.owner = owner;
        }

        @Override
        public XposedInterface.HookBuilder setPriority(int priority) {
            this.priority = priority;
            return this;
        }

        @Override
        public XposedInterface.HookBuilder setExceptionMode(XposedInterface.ExceptionMode mode) {
            this.exceptionMode = mode;
            return this;
        }

        @Override
        public XposedInterface.HookHandle intercept(XposedInterface.Hooker hooker) {
            this.hooker = hooker;
            this.handle = new FakeHookHandle(executable);
            owner.handles.add(this.handle);
            return this.handle;
        }

        @Override
        public XposedInterface.HookBuilder setId(String id) {
            this.id = id;
            return this;
        }
    }

    public static final class FakeHookHandle implements XposedInterface.HookHandle {
        private final Executable mExecutable;
        public int unhookCount;
        public boolean failOnUnhook;

        public FakeHookHandle(Executable executable) {
            mExecutable = executable;
        }
        @Override
        public Executable getExecutable() {
            return mExecutable;
        }

        @Override
        public void unhook() {
            unhookCount++;
            if (failOnUnhook) {
                throw new IllegalStateException("Fake unhook failure.");
            }
        }
        @Override
        public String getId() {
            return null;
        }
        @Override
        public XposedInterface.HookHandle replaceHook(XposedInterface.Hooker hooker) {
            return this;
        }
    }
}