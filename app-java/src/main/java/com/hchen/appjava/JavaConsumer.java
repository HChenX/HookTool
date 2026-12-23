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
package com.hchen.appjava;

import com.hchen.hooktool.reflect.Reflect;
import com.hchen.hooktool.hook.Hook;
import com.hchen.hooktool.res.ResInject;
import com.hchen.hooktool.shell.ShellTool;
import com.hchen.hooktool.util.device.DeviceTool;

import java.lang.reflect.Method;

/**
 * 纯 Java 消费方示例。
 * <p>
 * 覆盖 reflect、shell、utils 叶子库与 xposed、res 组件库的纯 Java API，
 * 不引入 Kotlin 运行时。
 *
 * @author 焕晨HChen
 */
public final class JavaConsumer {
    private JavaConsumer() {
    }

    /**
     * 读取设备型号、ROM 类型与 Root 状态。
     *
     * @return 单行描述信息
     */
    public static String describe() {
        Class<?> build = Reflect.findClass("android.os.Build");
        Object model = Reflect.getStaticObjectField(build, "MODEL");

        String rom;
        if (DeviceTool.isHyperOS()) {
            rom = "HyperOS";
        } else if (DeviceTool.isMiui()) {
            rom = "MIUI";
        } else if (DeviceTool.isColorOS()) {
            rom = "ColorOS";
        } else {
            rom = "other";
        }

        return "model=" + model + ", rom=" + rom + ", root=" + ShellTool.isRootAvailable();
    }

    /**
     * 演示带缓存的方法查找。
     *
     * @return 方法的声明类名与方法名
     */
    public static String lookupSample() {
        Method method = Reflect.findMethodExact(Thread.class, "getName");
        return method.getDeclaringClass().getName() + "#" + method.getName();
    }

    /**
     * 演示 hooktool-xposed 的纯 Java 用法：按类名（默认 ClassLoader）安装 Hook，
     * 并用 {@link Hook#returnResult(Object)} 一行式返回固定结果。
     *
     * @return 已安装 Hook 的目标描述
     */
    public static String hookSample() {
        try {
            Hook.hookMethod("android.os.Build$VERSION", "getRelease", Hook.returnResult("HookTool"));
            return "hooked android.os.Build$VERSION#getRelease";
        } catch (Throwable t) {
            return "hook unavailable: " + t;
        }
    }

    /**
     * 演示 hooktool-res 的纯 Java API：由资源名称生成伪资源 ID。
     *
     * @param resName 资源名称
     * @return 伪资源 ID
     */
    public static int fakeResIdSample(String resName) {
        return ResInject.createFakeResId(resName);
    }
}
