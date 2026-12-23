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
package com.hchen.app.hook

import com.hchen.app.demo.Target
import com.hchen.hooktool.kt.HookGroup
import com.hchen.hooktool.kt.MissingPolicy
import com.hchen.hooktool.kt.argOrNull
import com.hchen.hooktool.kt.hook
import com.hchen.hooktool.kt.resultAs
import com.hchen.hooktool.log.AndroidLog
import com.hchen.hooktool.reflect.Reflect

/**
 * Kotlin DSL 用法示例。
 * <p>
 * 覆盖 reified / KClass / Executable 三种入口，以及 groupId、一行式快捷 API 与阶段回调。
 *
 * @author 焕晨HChen
 */
class DslHooks : DemoHook {
    private val groups = mutableListOf<HookGroup>()
    private var callCount = 0

    override fun install() {
        // reified 入口：hook<Target> 直接以类型参数给出目标类；未设 groupId 时使用稳定默认 id。
        groups += hook<Target> {
            method("greet", String::class) {
                priority(60)
                logInstall()
                before {
                    callCount++
                    AndroidLog.logD(TAG, "greet 参数: ${argOrNull<String>(0)}")
                    setArg(0, "dsl")
                }
                after {
                    AndroidLog.logD(TAG, "greet 返回值: ${resultAs<String>()}")
                }
            }

            constructor(String::class) {
                after { AndroidLog.logD(TAG, "构造完成") }
            }

            classInitializer {
                after { AndroidLog.logD(TAG, "静态初始化块执行完成") }
            }

            method("noise") { doNothing() }
            method("describe", String::class) { replaceArg(0, "dsl:") }

            onReloading { state -> state["count"] = callCount }
            onReloaded { state -> callCount = (state["count"] as? Int) ?: 0 }
        }

        // KClass 入口：groupId 可选，不写时由安装阶段生成稳定默认 id。
        groups += hook(Target::class) {
            groupId("dsl-secret")
            onMissing(MissingPolicy.REPORT)

            method("getSecret") { returnResult("dsl-secret") }
            method("absent") { optional() }

            allMethods {
                before { AndroidLog.logD(TAG, "allMethods: ${method.name}") }
            }
        }

        // Executable 入口：已持有方法对象时可直接声明。
        val add = Reflect.findMethodExact(Target::class.java, "add", Int::class.java, Int::class.java)
        groups += hook(add) {
            proceed {
                (proceed() as? Int ?: 0) * 2
            }
            onThrow {
                recoverWith(-1)
                true
            }
        }

        // methods 谓词：为匹配的方法统一配置。
        groups += hook(Target::class) {
            methods({ it.name.startsWith("describe") }) {
                before { AndroidLog.logD(TAG, "批量拦截: ${method.name}") }
            }
        }

        for (group in groups) {
            for (missing in group.report().missing) {
                AndroidLog.logW(TAG, "未安装: ${missing.target}")
            }
        }
    }

    override fun uninstall() {
        for (group in groups) {
            group.unhook()
        }
        groups.clear()
    }

    private companion object {
        private const val TAG = "DslHooks"
    }
}
