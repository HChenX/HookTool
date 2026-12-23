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

import com.hchen.hooktool.kt.ClassScope
import com.hchen.hooktool.kt.HookGroup
import com.hchen.hooktool.kt.MissingPolicy
import com.hchen.hooktool.kt.AfterScope
import com.hchen.hooktool.kt.BeforeScope
import com.hchen.hooktool.kt.argAs
import com.hchen.hooktool.kt.argOrNull
import com.hchen.hooktool.kt.hook
import com.hchen.hooktool.kt.resultAs
import com.hchen.hooktool.kt.thisAs
import com.hchen.hooktool.hook.HookRegistry
import com.hchen.hooktool.reflect.ReflectException

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * DSL 声明阶段的测试。
 *
 * @author 焕晨HChen
 */
class DslSpecTest {

    @BeforeEach
    fun resetSharedState() {
        GroupIds.reset()
        HookRegistry.clear()
    }

    private fun spec(block: ClassScope.() -> Unit): ClassSpec {
        val spec = ClassSpec("com.example.Target", null, null)
        ClassScope(spec).block()
        return spec
    }

    @Test
    fun recordsMethodWithExactParams() {
        val spec = spec {
            method("run", Int::class, String::class) { }
        }
        assertEquals(1, spec.members.size)
        val member = spec.members[0]
        assertEquals(MemberKind.METHOD, member.kind)
        assertEquals("run", member.name)
        assertEquals(2, member.paramTokens.size)
        assertTrue(member.label.contains("#run"))
    }

    @Test
    fun recordsConstructorAndClinit() {
        val spec = spec {
            constructor(String::class) { }
            classInitializer { }
        }
        assertEquals(MemberKind.CONSTRUCTOR, spec.members[0].kind)
        assertTrue(spec.members[0].label.contains("<init>"))
        assertEquals(MemberKind.CLINIT, spec.members[1].kind)
    }

    @Test
    fun recordsBatchDeclarations() {
        val spec = spec {
            allMethods { }
            methods({ method: Method -> method.name.startsWith("on") }) { }
        }
        assertEquals(MemberKind.ALL_METHODS, spec.members[0].kind)
        assertEquals(MemberKind.PREDICATE_METHODS, spec.members[1].kind)
        assertNotNull(spec.members[1].predicate)
        assertTrue(spec.members[1].predicate!!.invoke(stubMethod("onCreate")))
        assertFalse(spec.members[1].predicate!!.invoke(stubMethod("dispatch")))
    }

    @Test
    fun defaultMissingPolicyIsStrict() {
        val spec = spec { method("a") { } }
        assertEquals(MissingPolicy.STRICT, spec.missingPolicy)
    }

    @Test
    fun missingPolicyCanBeOverriddenAnywhere() {
        val spec = spec {
            method("a") { }
            onMissing(MissingPolicy.REPORT)
        }
        assertEquals(MissingPolicy.REPORT, spec.missingPolicy)
    }

    @Test
    fun recordsStageBlocksAndOptions() {
        val spec = spec {
            method("a") {
                before { }
                proceed { null }
                after { }
                onThrow { false }
                id("hooked")
                priority(10)
                logInstall()
                optional()
            }
        }
        val member = spec.members[0]
        assertNotNull(member.before)
        assertNotNull(member.proceed)
        assertNotNull(member.after)
        assertNotNull(member.onThrow)
        assertEquals("hooked", member.id)
        assertEquals(10, member.priority)
        assertTrue(member.logInstall)
        assertTrue(member.optional)
    }

    @Test
    fun recordsReloadHandlers() {
        val spec = spec {
            method("a") { }
            onReloading { it["x"] = 1 }
            onReloaded { }
        }
        assertNotNull(spec.onReloading)
        assertNotNull(spec.onReloaded)
    }

    @Test
    fun groupRunsSaveHandlerOnceAndPrefixesKeys() {
        val group = HookGroup("test")
        var saves = 0
        group.setReloadHandlers({ state ->
            saves++
            state["count"] = 7
        }, null)

        val state = mutableMapOf<String, Any?>()
        group.saveState(state)
        group.saveState(state)

        assertEquals(1, saves)
        assertEquals(7, state["dsl:test:count"])
    }

    @Test
    fun groupRunsRestoreHandlerOnceAndStripsPrefix() {
        val group = HookGroup("test")
        var restores = 0
        var observed: Any? = null
        group.setReloadHandlers(null, { state ->
            restores++
            observed = state["count"]
        })

        group.restoreState(mapOf("dsl:test:count" to 7))
        group.restoreState(mapOf("dsl:test:count" to 7))

        assertEquals(1, restores)
        assertEquals(7, observed)
    }

    @Test
    fun groupIgnoresStateOfOtherGroups() {
        val group = HookGroup("test")
        var observed: Any? = null
        group.setReloadHandlers(null, { state ->
            observed = state["count"]
        })

        group.restoreState(mapOf("dsl:other:count" to 7))
        assertEquals(null, observed)
    }

    @Test
    fun optionalMemberIsSkippedSilently() {
        val spec = ClassSpec(null, Stub::class.java, null)
        ClassScope(spec).method("absent") { optional() }

        val group = Installer.install(spec)

        assertTrue(group.report().installed.isEmpty())
        assertTrue(group.report().missing.isEmpty())
    }

    @Test
    fun reportingPolicyRecordsMissingMember() {
        val spec = ClassSpec(null, Stub::class.java, null)
        ClassScope(spec).apply {
            onMissing(MissingPolicy.REPORT)
            method("absent") { }
        }

        val group = Installer.install(spec)

        assertEquals(1, group.report().missing.size)
    }

    @Test
    fun strictPolicyRejectsMissingMember() {
        val spec = ClassSpec(null, Stub::class.java, null)
        ClassScope(spec).method("absent") { }

        val error = assertThrows(ReflectException::class.java) { Installer.install(spec) }

        assertEquals(ReflectException.Kind.METHOD_NOT_FOUND, error.kind())
    }

    @Test
    fun reportStartsEmpty() {
        val group = HookGroup("test")
        assertTrue(group.report().installed.isEmpty())
        assertTrue(group.report().missing.isEmpty())
    }

    // ------------------------------ new entries ------------------------------

    @Test
    fun reifiedHookEntryInstallsMembers() {
        val env = FakeXposedEnv().activate()
        try {
            val group = hook<Stub> { method("onCreate") { } }
            assertEquals(1, group.report().installed.size)
            assertTrue(group.report().installed[0].contains("onCreate"))
            assertEquals(1, env.handles.size)
            group.unhook()
        } finally {
            GroupIds.reset()
            HookRegistry.clear()
        }
    }

    @Test
    fun kClassHookEntryInstallsMembers() {
        val env = FakeXposedEnv().activate()
        try {
            val group = hook(Stub::class) { method("onCreate") { } }
            assertEquals(1, group.report().installed.size)
            assertEquals(1, env.handles.size)
            group.unhook()
        } finally {
            GroupIds.reset()
            HookRegistry.clear()
        }
    }

    @Test
    fun executableHookEntryInstallsMethod() {
        val env = FakeXposedEnv().activate()
        try {
            val method = Stub::class.java.getDeclaredMethod("onCreate")
            val group = hook(method) { }
            assertEquals(1, group.report().installed.size)
            assertEquals(1, env.handles.size)
            assertEquals(method, env.handles[0].getExecutable())
            group.unhook()
        } finally {
            GroupIds.reset()
            HookRegistry.clear()
        }
    }

    @Test
    fun executableHookEntryInstallsConstructor() {
        val env = FakeXposedEnv().activate()
        try {
            val constructor = Stub::class.java.getDeclaredConstructor()
            val group = hook(constructor) { }
            assertEquals(1, group.report().installed.size)
            assertEquals(1, env.handles.size)
            group.unhook()
        } finally {
            GroupIds.reset()
            HookRegistry.clear()
        }
    }

    // ------------------------- one-line member shortcuts -------------------------

    @Test
    fun returnResultShortcutBehavesLikeBeforeSkipWith() {
        val spec = spec { method("a") { returnResult(42) } }
        val member = spec.members[0]
        assertNotNull(member.before)
        assertNull(member.after)
        val frame = RecordingFrame()
        member.before!!.invoke(frame)
        assertTrue(frame.skipped)
        assertEquals(42, frame.skipValue)
    }

    @Test
    fun doNothingShortcutBehavesLikeBeforeSkip() {
        val spec = spec { method("a") { doNothing() } }
        val frame = RecordingFrame()
        spec.members[0].before!!.invoke(frame)
        assertTrue(frame.skipped)
        assertNull(frame.skipValue)
    }

    @Test
    fun replaceArgShortcutSetsArgumentInBefore() {
        val spec = spec { method("a") { replaceArg(0, "changed") } }
        val frame = RecordingFrame(args = arrayOf("old"))
        spec.members[0].before!!.invoke(frame)
        assertEquals("changed", frame.arg(0))
    }

    @Test
    fun returnResultShortcutSkipsProceedAndAfter() {
        val env = FakeXposedEnv().activate()
        try {
            var afterRan = false
            val group = hook(Stub::class.java) {
                method("onCreate") {
                    returnResult("blocked")
                    after { afterRan = true }
                }
            }
            val chain = FakeChain(Stub::class.java.getDeclaredMethod("onCreate"), arrayOf())
            val result = env.builders.single().hooker!!.intercept(chain.chain)
            assertEquals("blocked", result)
            assertFalse(chain.proceeded)
            assertFalse(afterRan)
            group.unhook()
        } finally {
            GroupIds.reset()
            HookRegistry.clear()
        }
    }

    @Test
    fun replaceArgShortcutRewritesArgumentForProceed() {
        val env = FakeXposedEnv().activate()
        try {
            val group = hook(Stub::class.java) {
                method("greet", String::class) { replaceArg(0, "changed") }
            }
            val chain = FakeChain(Stub::class.java.getDeclaredMethod("greet", String::class.java), arrayOf("old"))
            env.builders.single().hooker!!.intercept(chain.chain)
            assertEquals("changed", chain.proceededArgs!![0])
            group.unhook()
        } finally {
            GroupIds.reset()
            HookRegistry.clear()
        }
    }

    // ------------------------------ stable groupId ------------------------------

    @Test
    fun defaultGroupIdIsStableAcrossDeclarationOrder() {
        val first = spec {
            method("run", Int::class) { }
            method("stop") { }
            classInitializer { }
        }
        val reversed = spec {
            classInitializer { }
            method("stop") { }
            method("run", Int::class) { }
        }
        assertEquals(GroupIds.defaultId(first), GroupIds.defaultId(reversed))
        assertTrue(GroupIds.defaultId(first).startsWith("hook:"))
        assertNotEquals(GroupIds.defaultId(first), GroupIds.defaultId(spec { method("run", Int::class) { } }))
    }

    @Test
    fun explicitGroupIdIsUsed() {
        val env = FakeXposedEnv().activate()
        try {
            val group = hook(Stub::class.java) {
                groupId("explicit-group")
                method("onCreate") { }
            }
            assertEquals("explicit-group", group.id)
            group.unhook()
        } finally {
            GroupIds.reset()
            HookRegistry.clear()
        }
    }

    @Test
    fun duplicateDefaultGroupIdIsIndexed() {
        val env = FakeXposedEnv().activate()
        try {
            val first = hook(Stub::class.java) { method("dispatch") { } }
            val second = hook(Stub::class.java) { method("dispatch") { } }
            assertEquals(first.id + "#2", second.id)
            assertNotEquals(first.id, second.id)
            first.unhook()
            second.unhook()
        } finally {
            GroupIds.reset()
            HookRegistry.clear()
        }
    }

    @Test
    fun duplicateExplicitGroupIdFailsFastAndCanBeReusedAfterUnhook() {
        val env = FakeXposedEnv().activate()
        try {
            val first = hook(Stub::class.java) {
                groupId("dup-explicit")
                method("onCreate") { }
            }
            assertThrows(IllegalStateException::class.java) {
                hook(Stub::class.java) {
                    groupId("dup-explicit")
                    method("dispatch") { }
                }
            }
            first.unhook()
            val second = hook(Stub::class.java) {
                groupId("dup-explicit")
                method("dispatch") { }
            }
            assertEquals("dup-explicit", second.id)
            second.unhook()
        } finally {
            GroupIds.reset()
            HookRegistry.clear()
        }
    }

    // ---------------------------- failure rollback ----------------------------

    @Test
    fun installFailureRollsBackInstalledHooks() {
        val env = FakeXposedEnv().activate()
        val spec = ClassSpec(null, Stub::class.java, null)
        ClassScope(spec).apply {
            method("onCreate") { }
            method("absent") { }
        }

        val error = assertThrows(ReflectException::class.java) { Installer.install(spec) }

        assertEquals(ReflectException.Kind.METHOD_NOT_FOUND, error.kind())
        assertEquals(1, env.handles.size)
        assertEquals(1, env.handles[0].unhookCount)
        assertEquals(0, HookRegistry.getActiveCount())
    }

    @Test
    fun hookFailureUnregistersConstructedDslHook() {
        val env = FakeXposedEnv().activate()
        env.interceptError = IllegalStateException("injected hook failure")
        try {
            val spec = ClassSpec(null, Stub::class.java, null)
            ClassScope(spec).apply { method("onCreate") { } }
            assertThrows(IllegalStateException::class.java) { Installer.install(spec) }
            assertEquals(0, HookRegistry.getActiveCount())
        } finally {
            GroupIds.reset()
            HookRegistry.clear()
        }
    }

    // ------------------------------- extensions -------------------------------

    @Test
    fun argOrNullReturnsNullForOutOfRangeOrWrongType() {
        val frame = RecordingFrame(args = arrayOf("value", 3))
        assertEquals("value", frame.argOrNull<String>(0))
        assertNull(frame.argOrNull<String>(1))
        assertNull(frame.argOrNull<String>(-1))
        assertNull(frame.argOrNull<String>(2))
        assertThrows(IndexOutOfBoundsException::class.java) { frame.argAs<String>(-1) }
    }

    @Test
    fun typedAccessorsShareSafeCastSemantics() {
        val frame = RecordingFrame(args = arrayOf("value"), target = "target", result = "result")
        assertEquals("value", frame.argAs<String>(0))
        assertNull(frame.argAs<Int>(0))
        assertEquals("result", frame.resultAs<String>())
        assertNull(frame.resultAs<Int>())
        assertEquals("target", frame.thisAs<String>())
        assertNull(frame.thisAs<Int>())
    }

    // --------------------------- concurrency safety ---------------------------

    @Test
    fun concurrentSaveStateRunsHandlerOnce() {
        val group = HookGroup("concurrent-save")
        val runs = AtomicInteger()
        group.setReloadHandlers({ state ->
            runs.incrementAndGet()
            state["count"] = 1
        }, null)
        val threads = 8
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        repeat(threads) {
            Thread {
                start.await()
                group.saveState(mutableMapOf())
                done.countDown()
            }.start()
        }
        start.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(1, runs.get())
    }

    @Test
    fun concurrentUnhookCallsHandleOnce() {
        val env = FakeXposedEnv().activate()
        try {
            val group = hook(Stub::class.java) { method("onCreate") { } }
            val handle = env.handles.single()
            val threads = 8
            val start = CountDownLatch(1)
            val done = CountDownLatch(threads)
            repeat(threads) {
                Thread {
                    start.await()
                    group.unhook()
                    done.countDown()
                }.start()
            }
            start.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertEquals(1, handle.unhookCount)
            group.unhook()
            assertEquals(1, handle.unhookCount)
        } finally {
            GroupIds.reset()
            HookRegistry.clear()
        }
    }

    private fun stubMethod(name: String): Method =
        Stub::class.java.getDeclaredMethod(name)

    @Suppress("unused")
    private class Stub {
        fun onCreate() = Unit

        fun dispatch() = Unit

        fun greet(name: String) = name
    }

    private class RecordingFrame(
        private val args: Array<Any?> = arrayOf("arg"),
        target: Any? = null,
        override var result: Any? = null,
    ) : BeforeScope, AfterScope {
        override val method: Executable = Stub::class.java.getDeclaredMethod("onCreate")
        override val thisObject: Any? = target
        override val argCount: Int get() = args.size
        override fun arg(index: Int): Any? = args[index]
        override fun setArg(index: Int, value: Any?) {
            args[index] = value
        }
        override var data: Any? = null
        var skipped: Boolean = false
        var skipValue: Any? = null
        var thrown: Throwable? = null
        override fun skip() {
            skipped = true
        }
        override fun skipWith(value: Any?) {
            skipped = true
            skipValue = value
        }
        override fun throwIt(throwable: Throwable) {
            thrown = throwable
        }
        override val throwable: Throwable? get() = null
    }
}
