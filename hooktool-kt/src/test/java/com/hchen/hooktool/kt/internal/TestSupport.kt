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

import com.hchen.hooktool.entry.TestModuleDataBridge

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterfaceWrapper

import java.lang.reflect.Executable
import java.lang.reflect.Proxy

/** 记录卸载次数的假 Hook 句柄。 */
internal class FakeHookHandle(private val executable: Executable?) : XposedInterface.HookHandle {
    var unhookCount: Int = 0

    override fun getExecutable(): Executable =
        executable ?: error("FakeHookHandle has no executable (class initializer).")

    override fun unhook() {
        unhookCount++
    }

    override fun getId(): String? = null

    override fun replaceHook(hooker: XposedInterface.Hooker): XposedInterface.HookHandle = this
}

/** 记录 builder 配置的假 HookBuilder。 */
internal class FakeHookBuilder(val executable: Executable?) : XposedInterface.HookBuilder {
    var priority: Int = XposedInterface.PRIORITY_DEFAULT
    var interceptError: Throwable? = null
    var exceptionMode: XposedInterface.ExceptionMode? = null
    var id: String? = null
    var hooker: XposedInterface.Hooker? = null
    var handle: FakeHookHandle? = null

    override fun setPriority(priority: Int): XposedInterface.HookBuilder {
        this.priority = priority
        return this
    }

    override fun setExceptionMode(mode: XposedInterface.ExceptionMode): XposedInterface.HookBuilder {
        exceptionMode = mode
        return this
    }

    override fun intercept(hooker: XposedInterface.Hooker): XposedInterface.HookHandle {
        interceptError?.let { throw it }
        this.hooker = hooker
        return FakeHookHandle(executable).also { handle = it }
    }

    override fun setId(id: String?): XposedInterface.HookBuilder {
        this.id = id
        return this
    }
}

/** 通过动态代理伪造 XposedInterface，并注入 ModuleData。 */
internal class FakeXposedEnv {
    val builders = mutableListOf<FakeHookBuilder>()
    var interceptError: Throwable? = null

    val handles: List<FakeHookHandle>
        get() = builders.mapNotNull { it.handle }

    val wrapper: XposedInterfaceWrapper

    init {
        val base = Proxy.newProxyInstance(
            XposedInterface::class.java.classLoader,
            arrayOf(XposedInterface::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "hook" -> FakeHookBuilder(args[0] as Executable).also { it.interceptError = interceptError; builders += it }
                "hookClassInitializer" -> FakeHookBuilder(null).also { it.interceptError = interceptError; builders += it }
                "getFrameworkName" -> "fake"
                "getFrameworkVersion" -> "1.0"
                "getFrameworkVersionCode" -> 1L
                "getFrameworkProperties" -> 0L
                "getApiVersion" -> XposedInterface.LIB_API
                "deoptimize" -> false
                "log" -> null
                "listRemoteFiles" -> emptyArray<String>()
                "equals" -> proxy === args?.get(0)
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "FakeXposedInterface"
                else -> throw UnsupportedOperationException("Fake Xposed does not implement ${method.name}")
            }
        } as XposedInterface
        wrapper = XposedInterfaceWrapper()
        wrapper.attachFramework(base, Runnable { })
    }

    fun activate(): FakeXposedEnv {
        TestModuleDataBridge.setWrapper(wrapper)
        return this
    }
}

/** 供 Hooker.intercept 调用的假调用链。 */
internal class FakeChain(
    private val executable: Executable,
    initialArgs: Array<Any?>,
) {
    var proceeded = false
    var proceededArgs: Array<Any?>? = null
    private var args = initialArgs

    val chain: XposedInterface.Chain = Proxy.newProxyInstance(
        XposedInterface::class.java.classLoader,
        arrayOf(XposedInterface.Chain::class.java),
    ) { proxy, method, mArgs ->
        when (method.name) {
            "getExecutable" -> executable
            "getThisObject" -> null
            "getArgs" -> args.toList()
            "getArg" -> args[mArgs!![0] as Int]
            "proceed" -> {
                proceeded = true
                if (mArgs != null && mArgs.isNotEmpty()) {
                    @Suppress("UNCHECKED_CAST")
                    args = (mArgs[0] as Array<Any?>).clone()
                }
                proceededArgs = args
                "original"
            }
            "proceedWith" -> {
                proceeded = true
                proceededArgs = args
                "original"
            }
            "equals" -> proxy === mArgs?.get(0)
            "hashCode" -> System.identityHashCode(proxy)
            "toString" -> "FakeChain"
            else -> throw UnsupportedOperationException("FakeChain does not implement ${method.name}")
        }
    } as XposedInterface.Chain
}
