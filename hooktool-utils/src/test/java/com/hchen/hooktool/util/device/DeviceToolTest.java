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
package com.hchen.hooktool.util.device;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * DeviceTool 版本解析与 RangeMode 比较语义测试。
 */
class DeviceToolTest {

    @Test
    void parsesMiuiVersions() {
        assertEquals(15.0f, DeviceTool.parseMiuiVersion("V150"));
        assertEquals(12.5f, DeviceTool.parseMiuiVersion("V125"));
        assertEquals(12.0f, DeviceTool.parseMiuiVersion("v12"));
        assertEquals(14.0f, DeviceTool.parseMiuiVersion("V14.0.12.0"));
        assertEquals(-1f, DeviceTool.parseMiuiVersion(""));
        assertEquals(-1f, DeviceTool.parseMiuiVersion("unknown"));
    }

    @Test
    void parsesGenericAndHyperOsVersions() {
        assertEquals(3.0f, DeviceTool.parseVersion("OS3.0"));
        assertEquals(2.0f, DeviceTool.parseVersion("OS2.0.201.0"));
        assertEquals(15.1f, DeviceTool.parseVersion("15.1.3"));
        assertEquals(14f, DeviceTool.parseVersion("14"));
        assertEquals(-1f, DeviceTool.parseVersion("  "));
        assertEquals(-1f, DeviceTool.parseVersion("n/a"));
    }

    @Test
    void evaluatesRangeModes() {
        assertTrue(RangeMode.EQ.matches(34, 34));
        assertFalse(RangeMode.EQ.matches(34, 33));
        assertTrue(RangeMode.GT.matches(34, 33));
        assertFalse(RangeMode.GT.matches(34, 34));
        assertTrue(RangeMode.GE.matches(34, 34));
        assertTrue(RangeMode.LT.matches(33, 34));
        assertTrue(RangeMode.LE.matches(34, 34));
        assertTrue(RangeMode.GE.matches(2.0f, 2.0f));
        assertFalse(RangeMode.LT.matches(2.0f, 2.0f));
    }
}
