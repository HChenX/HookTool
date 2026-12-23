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
package com.hchen.hooktool.kt.internal

import com.hchen.hooktool.log.AndroidLog

import java.security.MessageDigest

/**
 * 默认分组标识的生成与分配。
 * <p>
 * 默认标识只由目标类名与声明成员签名决定，与声明顺序和安装调用顺序无关。
 * 同一进程内已占用的默认标识会自动追加序号并输出警告。
 *
 * @author 焕晨HChen
 */
internal object GroupIds {
    private const val TAG = "HookDsl"
    private const val HASH_BYTES = 8

    private val lock = Any()
    private val allocated = HashSet<String>()

    /**
     * 计算声明对应的稳定默认 groupId。
     *
     * @param spec 记录下来的声明
     * @return 由目标类名与排序后的成员签名派生出的标识
     */
    fun defaultId(spec: ClassSpec): String {
        val owner = spec.targetName
            ?: spec.targetClass?.name
            ?: spec.executable?.declaringClass?.name
            ?: "?"
        val signatures = spec.members.map { it.label }.sorted().joinToString(";")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$owner\n$signatures".toByteArray(Charsets.UTF_8))
        val hex = buildString {
            for (i in 0 until HASH_BYTES) {
                append(digest[i].toInt().and(0xff).toString(16).padStart(2, '0'))
            }
        }
        return "hook:$owner:$hex"
    }

    /**
     * 分配默认 groupId，冲突时追加序号。
     *
     * @param base 稳定的基础标识
     * @return 当前可用的标识
     */
    fun allocate(base: String): String {
        val result = synchronized(lock) {
            var candidate = base
            var index = 1
            while (!allocated.add(candidate)) {
                index++
                candidate = "$base#$index"
            }
            candidate
        }
        if (result != base) {
            AndroidLog.logW(TAG, "Duplicate default groupId '$base'; assigned '$result' instead.")
        }
        return result
    }

    /**
     * 预留显式指定的 groupId，重复时立即抛错，避免拖到热重载状态合并时才暴露。
     *
     * @param id 显式分组标识
     * @throws IllegalStateException 当前进程内已存在相同标识
     */
    fun reserveExplicit(id: String) {
        synchronized(lock) {
            if (!allocated.add(id)) {
                throw IllegalStateException("Duplicate groupId: '$id'.")
            }
        }
    }

    /**
     * 归还已分配的 groupId。
     *
     * @param id 分配到的标识
     */
    fun release(id: String) {
        synchronized(lock) { allocated.remove(id) }
    }

    /**
     * 清空已分配的标识（测试隔离用）。
     */
    fun reset() {
        synchronized(lock) { allocated.clear() }
    }
}
