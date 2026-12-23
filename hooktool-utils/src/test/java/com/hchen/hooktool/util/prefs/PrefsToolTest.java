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
package com.hchen.hooktool.util.prefs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import android.content.SharedPreferences;

import com.hchen.hooktool.config.HookConfig;
import com.hchen.hooktool.host.Host;
import com.hchen.hooktool.host.HostEnv;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * PrefsTool 默认配置名解析顺序测试。
 */
class PrefsToolTest {

    @AfterEach
    void tearDown() {
        HookConfig.setPrefsName("");
        Host.reset();
    }

    @Test
    void prefersExplicitNameOverConfigAndPackageName() {
        HookConfig.setPrefsName("configured");
        Host.set(new StubHostEnv("com.Example.Module"));

        assertEquals("explicit", PrefsTool.initPrefsName("explicit"));
    }

    @Test
    void fallsBackToConfiguredNameThenLowercasePackageName() {
        Host.set(new StubHostEnv("com.Example.Module"));
        HookConfig.setPrefsName("configured");
        assertEquals("configured", PrefsTool.initPrefsName(""));

        HookConfig.setPrefsName("");
        assertEquals("com.example.module_prefs", PrefsTool.initPrefsName(""));
    }

    @Test
    void throwsWhenNoNameSourceIsAvailable() {
        HookConfig.setPrefsName("");
        Host.set(new StubHostEnv(""));

        assertThrows(IllegalArgumentException.class, () -> PrefsTool.initPrefsName(""));
    }

    private static final class StubHostEnv implements HostEnv {
        private final String mPackageName;

        private StubHostEnv(String packageName) {
            mPackageName = packageName;
        }

        @Override
        public boolean isXposedEnvironment() {
            return false;
        }

        @Override
        public void log(int priority, String tag, String message, Throwable throwable) {
        }

        @Override
        public ClassLoader defaultClassLoader() {
            return null;
        }

        @Override
        public String modulePath() {
            return "";
        }

        @Override
        public String modulePackageName() {
            return mPackageName;
        }

        @Override
        public SharedPreferences remotePrefs(String name) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int apiVersion() {
            return 0;
        }
    }
}
