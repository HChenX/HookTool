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

import android.os.Bundle
import com.hchen.hooktool.hook.AbsHook
import com.hchen.hooktool.kt.HookGroup
import io.github.libxposed.api.XposedInterface
import com.hchen.hooktool.kt.Stage as DslStage

/**
 * DSL 使用的 Hook 实现。
 *
 * @author 焕晨HChen
 */
internal class DslHook(
    private val spec: MemberSpec,
    private val group: HookGroup,
) : AbsHook(spec.priority ?: XposedInterface.PRIORITY_DEFAULT, spec.id, null) {

    override fun before() {
        val block = spec.before ?: return
        val pool = FRAME_POOL.get()!!
        val frame = pool.acquire(this, DslStage.BEFORE, null)
        try {
            block(frame)
        } finally {
            pool.release()
        }
    }

    override fun proceed(chain: XposedInterface.Chain): Any? {
        val block = spec.proceed ?: return super.proceed(chain)
        val pool = FRAME_POOL.get()!!
        val frame = pool.acquire(this, DslStage.PROCEED, chain)
        try {
            return block(frame)
        } finally {
            pool.release()
        }
    }

    override fun after() {
        val block = spec.after ?: return
        val pool = FRAME_POOL.get()!!
        val frame = pool.acquire(this, DslStage.AFTER, null)
        try {
            block(frame)
        } finally {
            pool.release()
        }
    }

    override fun onThrow(stage: AbsHook.Stage, e: Throwable): Boolean {
        val block = spec.onThrow ?: return false
        val mapped = when (stage) {
            AbsHook.Stage.BEFORE -> DslStage.BEFORE
            AbsHook.Stage.PROCEED -> DslStage.PROCEED
            AbsHook.Stage.AFTER -> DslStage.AFTER
        }
        val pool = FRAME_POOL.get()!!
        val frame = pool.acquire(this, mapped, null)
        try {
            val consumed = block(frame, e)
            return frame.isRecovered || consumed
        } finally {
            pool.release()
        }
    }

    override fun onHotReloading(extras: Bundle?, state: MutableMap<String, Any?>) {
        group.saveState(state)
    }

    override fun onHotReloaded(thisObject: Any?, inState: MutableMap<String, Any?>) {
        group.restoreState(inState)
    }

    /**
     * 线程本地复用池：支持递归/嵌套 Hook 调用，热路径零对象分配，释放时立即清空引用防泄漏。
     */
    private class FramePool {
        private var frames = arrayOfNulls<FrameImpl>(INITIAL_CAPACITY)
        private var depth = -1

        fun acquire(hook: DslHook, stage: DslStage, chain: XposedInterface.Chain?): FrameImpl {
            val next = depth + 1
            if (next >= frames.size) {
                frames = frames.copyOf(frames.size * 2)
            }
            var frame = frames[next]
            if (frame == null) {
                frame = FrameImpl()
                frames[next] = frame
            }
            frame.bind(hook, stage, chain)
            depth = next
            return frame
        }

        fun release() {
            if (depth >= 0 && depth < frames.size) {
                frames[depth]?.clear()
                depth--
                if (depth < 0 && frames.size > SHRINK_THRESHOLD) {
                    frames = arrayOfNulls(INITIAL_CAPACITY)
                }
            }
        }
    }

    private companion object {
        private const val INITIAL_CAPACITY = 4
        private const val SHRINK_THRESHOLD = 16
        private val FRAME_POOL = ThreadLocal.withInitial { FramePool() }
    }
}