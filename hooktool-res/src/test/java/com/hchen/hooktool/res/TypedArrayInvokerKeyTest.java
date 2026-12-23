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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import android.content.res.Resources;

import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * TypedArray Invoker 缓存键的签名映射测试。
 *
 * @author 焕晨HChen
 */
class TypedArrayInvokerKeyTest {

    private static final class FakeResources {
    }

    @Test
    void coversEveryHookedTypedArrayMethod() {
        String[] methods = {
            "getColor", "getColorStateList", "getBoolean", "getFloat", "getInt",
            "getInteger", "getString", "getText", "getFont", "getDimension",
            "getDimensionPixelOffset", "getDimensionPixelSize", "getLayoutDimension",
            "getDrawableForDensity", "getFraction"
        };
        for (String method : methods) {
            assertNotNull(ResInject.typedArrayInvokerKey(FakeResources.class, method), method);
        }
    }

    @Test
    void mapsAliasMethodsToTheirTargetSignature() {
        assertEquals(new ResInject.TypedArrayInvokerKey(
                FakeResources.class, "getLayoutDimension", "getDimensionPixelSize", List.of(int.class)),
            ResInject.typedArrayInvokerKey(FakeResources.class, "getLayoutDimension"));
        assertEquals(new ResInject.TypedArrayInvokerKey(
                FakeResources.class, "getInt", "getInteger", List.of(int.class)),
            ResInject.typedArrayInvokerKey(FakeResources.class, "getInt"));
    }

    @Test
    void keyContainsTheParameterSignature() {
        assertEquals(List.of(int.class, Resources.Theme.class),
            ResInject.typedArrayInvokerKey(FakeResources.class, "getColor").parameterTypes());
        assertEquals(List.of(int.class, int.class, Resources.Theme.class),
            ResInject.typedArrayInvokerKey(FakeResources.class, "getDrawableForDensity").parameterTypes());
        assertEquals(List.of(int.class, int.class, int.class),
            ResInject.typedArrayInvokerKey(FakeResources.class, "getFraction").parameterTypes());
    }

    @Test
    void keyDistinguishesDifferentSignatures() {
        assertNotEquals(
            ResInject.typedArrayInvokerKey(FakeResources.class, "getColor"),
            ResInject.typedArrayInvokerKey(FakeResources.class, "getDimension"));
        assertNotEquals(
            ResInject.typedArrayInvokerKey(FakeResources.class, "getDrawableForDensity"),
            ResInject.typedArrayInvokerKey(FakeResources.class, "getFraction"));
    }

    @Test
    void unknownMethodHasNoCacheKey() {
        assertNull(ResInject.typedArrayInvokerKey(FakeResources.class, "getNope"));
    }
}
