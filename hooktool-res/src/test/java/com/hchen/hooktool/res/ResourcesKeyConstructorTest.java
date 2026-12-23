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
package com.hchen.hooktool.res;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.res.loader.ResourcesLoader;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;

/**
 * ResourcesKey 构造器匹配逻辑测试（不依赖真实 ResourcesKey）。
 *
 * @author 焕晨HChen
 */
class ResourcesKeyConstructorTest {

    static final class SingleLoaderCtor {
        SingleLoaderCtor() {
        }

        SingleLoaderCtor(String resDir, int displayId, ResourcesLoader[] loaders, boolean flag) {
        }
    }

    static final class NoLoaderCtor {
        NoLoaderCtor(String value) {
        }

        NoLoaderCtor(int value) {
        }
    }

    static final class AmbiguousLoaderCtor {
        AmbiguousLoaderCtor(ResourcesLoader[] loaders) {
        }

        AmbiguousLoaderCtor(String value, ResourcesLoader[] loaders) {
        }
    }

    @Test
    void findsUniqueConstructorWithResourcesLoaderParameter() {
        Constructor<?> constructor = ResInject.findResourcesKeyConstructor(SingleLoaderCtor.class);
        assertNotNull(constructor);
        assertEquals(2, ResInject.resourcesLoaderParameterIndex(constructor.getParameterTypes()));
        assertEquals(4, constructor.getParameterCount());
    }

    @Test
    void throwsDiagnosticWhenNoCandidateExists() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> ResInject.findResourcesKeyConstructor(NoLoaderCtor.class));
        assertTrue(error.getMessage().contains("none is a candidate"));
        assertTrue(error.getMessage().contains("NoLoaderCtor(String)"));
        assertTrue(error.getMessage().contains("NoLoaderCtor(int)"));
    }

    @Test
    void throwsDiagnosticWhenMultipleCandidatesExist() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> ResInject.findResourcesKeyConstructor(AmbiguousLoaderCtor.class));
        assertTrue(error.getMessage().contains("2 candidates"));
        assertTrue(error.getMessage().contains("AmbiguousLoaderCtor(ResourcesLoader[])"));
        assertTrue(error.getMessage().contains("AmbiguousLoaderCtor(String, ResourcesLoader[])"));
    }

    @Test
    void resourcesLoaderParameterIndexRequiresSingleOccurrence() {
        assertEquals(2, ResInject.resourcesLoaderParameterIndex(
            new Class<?>[]{String.class, int.class, ResourcesLoader[].class}));
        assertEquals(-1, ResInject.resourcesLoaderParameterIndex(new Class<?>[]{String.class}));
        assertEquals(-1, ResInject.resourcesLoaderParameterIndex(
            new Class<?>[]{ResourcesLoader[].class, ResourcesLoader[].class}));
    }
}
