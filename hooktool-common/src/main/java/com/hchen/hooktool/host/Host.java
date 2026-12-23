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
package com.hchen.hooktool.host;

import androidx.annotation.NonNull;

import java.util.Objects;

/**
 * 宿主环境持有者。
 * <p>
 * 这是 common 层的通用宿主抽象入口：业务代码统一通过 {@link #get()} 获取当前 {@link HostEnv}
 * （日志、类加载器、模块路径等能力）。不要与 hooktool-xposed 的
 * {@code com.hchen.hooktool.entry.ModuleData} 混淆——后者是 Xposed 框架内部运行数据的存储类，
 * 仅供框架实现内部使用，不是 common 层的公共入口。
 *
 * @author 焕晨HChen
 */
public final class Host {
    private static volatile HostEnv sEnv = NoopHostEnv.INSTANCE;

    private Host() {
    }

    /**
     * 设置宿主环境。
     *
     * @param env 宿主环境实现
     */
    public static void set(@NonNull HostEnv env) {
        sEnv = Objects.requireNonNull(env, "host environment must not be null");
    }

    /**
     * 恢复为默认宿主环境。
     */
    public static void reset() {
        sEnv = NoopHostEnv.INSTANCE;
    }

    /**
     * 获取当前宿主环境。
     *
     * @return 宿主环境
     */
    @NonNull
    public static HostEnv get() {
        return sEnv;
    }
}
