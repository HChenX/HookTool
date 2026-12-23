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
package com.hchen.app.hook;

import com.hchen.hooktool.hook.AbsHook;
import com.hchen.hooktool.hook.Hook;
import com.hchen.hooktool.log.AndroidLog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.github.libxposed.api.XposedInterface;

/**
 * Hook 门面的基础用法。
 * <p>
 * 统一使用默认类加载器的类名重载：无需先取 {@code Class}，写法最简。
 * 覆盖方法、构造函数、静态初始化块、同名方法批量安装与一行式工厂。
 *
 * @author 焕晨HChen
 */
public final class BasicHooks implements DemoHook {
    private static final String TAG = "BasicHooks";
    private static final String TARGET = "com.hchen.app.demo.Target";
    private final List<XposedInterface.HookHandle> mHandles = new ArrayList<>();

    @Override
    public void install() {
        mHandles.add(Hook.hookMethod(TARGET, "greet", String.class, new AbsHook() {
            @Override
            public void before() {
                AndroidLog.logD(TAG, "greet 参数: " + getArg(0));
                setArg(0, "hooktool");
            }

            @Override
            public void after() {
                AndroidLog.logD(TAG, "greet 返回值: " + getResult());
            }
        }));

        // proceed 可改写原方法调用，onThrow 可消费异常。
        mHandles.add(Hook.hookMethod(TARGET, "getSecret", new AbsHook() {
            @Override
            public Object proceed(XposedInterface.Chain chain) throws Throwable {
                return "hooked:" + chain.proceed();
            }

            @Override
            public boolean onThrow(Stage stage, Throwable throwable) {
                AndroidLog.logW(TAG, "getSecret 异常: " + stage, throwable);
                return true;
            }
        }));

        // 一行式工厂：returnResult 跳过原方法、doNothing 返回 null、setArg 替换参数。
        mHandles.add(Hook.hookMethod(TARGET, "add", int.class, int.class, Hook.returnResult(100)));
        mHandles.add(Hook.hookMethod(TARGET, "noise", Hook.doNothing()));
        mHandles.add(Hook.hookMethod(TARGET, "describe", String.class, Hook.setArg(0, "hooktool:")));

        mHandles.add(Hook.hookConstructor(TARGET, String.class, new AbsHook() {
            @Override
            public void after() {
                AndroidLog.logD(TAG, "构造完成: " + getThisObject());
            }
        }));

        mHandles.add(Hook.hookClassInitializer(TARGET, new AbsHook() {
            @Override
            public void after() {
                AndroidLog.logD(TAG, "静态初始化块执行完成");
            }
        }));

        Collections.addAll(mHandles, Hook.hookAllMethod(TARGET, "describe", new AbsHook() {
            @Override
            public void before() {
                AndroidLog.logD(TAG, "describe 被调用: " + getExecutable());
            }
        }));

        XposedInterface.HookHandle absent =
            Hook.hookMethodIfExists(TARGET, "absent", Hook.doNothing());
        AndroidLog.logD(TAG, "absent 方法安装结果: " + absent);
    }

    @Override
    public void uninstall() {
        for (XposedInterface.HookHandle handle : mHandles) {
            handle.unhook();
        }
        mHandles.clear();
    }
}
