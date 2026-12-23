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
package com.hchen.hooktool.shell;

import androidx.annotation.NonNull;

import java.io.IOException;

/**
 * Shell 进程创建工厂。
 * <p>
 * 默认实现调用 {@link Runtime#exec(String)}；单元测试可注入返回假进程的实现，
 * 无需真实启动 {@code su}/{@code sh}。
 *
 * @author 焕晨HChen
 */
@FunctionalInterface
public interface ProcessFactory {
    /**
     * 启动一个 Shell 进程。
     *
     * @param command 启动命令（如 {@code su}、{@code sh}）
     * @return 已启动的进程
     * @throws IOException 进程启动失败时抛出
     */
    @NonNull
    Process start(@NonNull String command) throws IOException;
}
