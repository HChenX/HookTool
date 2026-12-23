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
package com.hchen.hooktool.kt

import com.hchen.hooktool.hook.AbsHook
import com.hchen.hooktool.hook.HookRegistry
import com.hchen.hooktool.kt.internal.GroupIds
import com.hchen.hooktool.log.AndroidLog
import com.hchen.hooktool.reflect.ReflectException

import io.github.libxposed.api.XposedInterface

/**
 * 未能解析的成员。
 *
 * @property target 成员的签名描述
 * @property kind 反射层给出的失败分类
 * @property message 详细信息
 * @author 焕晨HChen
 */
data class MissingMember(
    val target: String,
    val kind: ReflectException.Kind,
    val message: String,
)

/**
 * Hook 代码块的安装结果。
 *
 * @property installed 已安装的成员签名
 * @property missing 未能解析的成员
 * @author 焕晨HChen
 */
data class InstallReport(
    val installed: List<String>,
    val missing: List<MissingMember>,
)

/**
 * Hook 代码块的句柄。
 *
 * @property id 分组标识
 * @author 焕晨HChen
 */
class HookGroup internal constructor(
    /**
     * 分组标识。
     */
    val id: String,
    /**
     * 是否由安装阶段自动分配（自动分配的标识在卸载时归还）。
     */
    internal val autoId: Boolean = false,
) {
    private val lock = Any()
    private val hooks = mutableListOf<AbsHook>()
    private val handles = mutableListOf<XposedInterface.HookHandle>()
    private val installed = mutableListOf<String>()
    private val missing = mutableListOf<MissingMember>()

    private val statePrefix = "$STATE_PREFIX$id:"

    private var onReloadingBlock: ((MutableMap<String, Any?>) -> Unit)? = null
    private var onReloadedBlock: ((Map<String, Any?>) -> Unit)? = null
    private var saved = false
    private var restored = false
    private var unhooked = false

    /**
     * 获取安装结果。
     *
     * @return 安装结果快照
     */
    fun report(): InstallReport = synchronized(lock) {
        InstallReport(installed.toList(), missing.toList())
    }

    /**
     * 获取该分组安装的全部 Hook 句柄。
     *
     * @return 句柄快照
     */
    fun handles(): List<XposedInterface.HookHandle> = synchronized(lock) { handles.toList() }

    /**
     * 卸载该分组安装的全部 Hook。
     */
    fun unhook() {
        val snapshot = synchronized(lock) {
            if (unhooked) return
            unhooked = true
            val copy = hooks.toList()
            hooks.clear()
            handles.clear()
            installed.clear()
            missing.clear()
            copy
        }
        for (hook in snapshot) {
            try {
                hook.unhook()
            } catch (_: IllegalStateException) {
                // 该成员尚未安装
            } catch (throwable: Throwable) {
                AndroidLog.logW(TAG, "Failed to unhook a member of group $id.", throwable)
            }
            HookRegistry.unregister(hook)
        }
        if (autoId) GroupIds.release(id)
    }

    internal fun add(hook: AbsHook, handle: XposedInterface.HookHandle, signature: String) {
        synchronized(lock) {
            hooks.add(hook)
            handles.add(handle)
            installed.add(signature)
        }
    }

    internal fun recordMissing(member: MissingMember) {
        synchronized(lock) { missing.add(member) }
    }

    internal fun setReloadHandlers(
        onReloading: ((MutableMap<String, Any?>) -> Unit)?,
        onReloaded: ((Map<String, Any?>) -> Unit)?,
    ) {
        synchronized(lock) {
            onReloadingBlock = onReloading
            onReloadedBlock = onReloaded
        }
    }

    /**
     * 执行一次状态保存，同一分组内只执行一次。
     *
     * @param state 当前 Hook 的状态集合
     */
    internal fun saveState(state: MutableMap<String, Any?>) {
        synchronized(lock) {
            val block = onReloadingBlock ?: return
            if (saved) return
            val local = mutableMapOf<String, Any?>()
            block(local)
            for ((key, value) in local) {
                state["$statePrefix$key"] = value
            }
            saved = true
            restored = false
        }
    }

    /**
     * 执行一次状态恢复，同一分组内只执行一次。
     *
     * @param state 框架合并后的状态集合
     */
    internal fun restoreState(state: Map<String, Any?>) {
        synchronized(lock) {
            val block = onReloadedBlock ?: return
            if (restored) return
            val local = mutableMapOf<String, Any?>()
            for ((key, value) in state) {
                if (key.startsWith(statePrefix)) {
                    local[key.removePrefix(statePrefix)] = value
                }
            }
            block(local)
            restored = true
            saved = false
        }
    }

    internal companion object {
        /**
         * 状态键的公共前缀，其后拼接分组标识，保证不同分组的状态键互不冲突。
         */
        private const val STATE_PREFIX = "dsl:"

        private const val TAG = "HookGroup"
    }
}
