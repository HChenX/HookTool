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

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedInterfaceWrapper;

/**
 * 测试辅助：把假的 XposedInterface 包装后注入包级私有的 ModuleData.setWrapper。
 */
public final class XposedTestSupport {
    private XposedTestSupport() {
    }

    public static XposedInterfaceWrapper installWrapper(XposedInterface base) {
        XposedInterfaceWrapper wrapper = new XposedInterfaceWrapper();
        wrapper.attachFramework(base, () -> {
        });
        ModuleData.setWrapper(wrapper);
        return wrapper;
    }
}
