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


import com.hchen.hooktool.host.HostEnv;

import java.util.ArrayList;
import java.util.List;

/**
 * 测试用 HostEnv，记录日志而不是写入 Android 系统日志。
 */
public final class RecordingHostEnv implements HostEnv {
    public final List<String> logs = new ArrayList<>();

    @Override
    public boolean isXposedEnvironment() {
        return true;
    }

    @Override
    public void log(int priority, String tag, String message,
                    Throwable throwable) {
        logs.add(message);
    }
    @Override
    public ClassLoader defaultClassLoader() {
        return Thread.currentThread().getContextClassLoader();
    }
    @Override
    public String modulePath() {
        return "";
    }
    @Override
    public String modulePackageName() {
        return "";
    }
    @Override
    public SharedPreferences remotePrefs(String name) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int apiVersion() {
        return 102;
    }
}