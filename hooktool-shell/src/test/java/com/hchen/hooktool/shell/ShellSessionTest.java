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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * {@link ShellSession} 的纯 JVM 行为测试：使用 {@link FakeProcess} 模拟 Shell 协议。
 */
class ShellSessionTest {

    private static ShellSession newSession(FakeProcess process) {
        return new ShellSession(command -> process);
    }

    @Test
    void normalCommandReturnsCompletedResult() throws Exception {
        FakeProcess process = new FakeProcess(cmd -> FakeProcess.Reply.ok("hello world"));
        ShellSession session = newSession(process);
        try {
            session.init("sh");
            assertTrue(session.isActive());

            ShellResult result = session.cmd("echo hello").exec();
            assertInstanceOf(ShellResult.Completed.class, result);
            ShellResult.Completed completed = (ShellResult.Completed) result;
            assertTrue(completed.isSuccess());
            CommandResult commandResult = completed.result();
            assertEquals("echo hello", commandResult.command());
            assertEquals("0", commandResult.exitCode());
            assertArrayEquals(new String[]{"hello world"}, commandResult.outputs());
            assertArrayEquals(new String[0], commandResult.errors());
            assertEquals(List.of("echo hello"), process.commands());
        } finally {
            session.close();
        }
    }

    @Test
    void multilineOutputAndCommandArePreserved() throws Exception {
        FakeProcess process = new FakeProcess(cmd -> new FakeProcess.Reply(
            "0", new String[]{"line1", "line2", "line3"}, new String[0]));
        ShellSession session = newSession(process);
        try {
            session.init("sh");
            ShellResult result = session.cmd("echo line1\necho line2").exec();
            assertInstanceOf(ShellResult.Completed.class, result);
            assertArrayEquals(
                new String[]{"line1", "line2", "line3"},
                ((ShellResult.Completed) result).result().outputs());
            assertEquals(List.of("echo line1\necho line2"), process.commands());
        } finally {
            session.close();
        }
    }

    @Test
    void splicingModeJoinsCommandsAndResetsAfterExec() throws Exception {
        FakeProcess process = new FakeProcess(cmd -> {
            if ("echo a\necho b".equals(cmd)) return FakeProcess.Reply.ok("joined");
            if ("echo solo".equals(cmd)) return FakeProcess.Reply.ok("solo");
            return FakeProcess.Reply.fail("127", "unknown: " + cmd);
        });
        ShellSession session = newSession(process);
        try {
            session.init("sh");
            session.enableSplicingMode();
            session.cmd("echo a");
            session.cmd("echo b");

            ShellResult joined = session.exec();
            assertInstanceOf(ShellResult.Completed.class, joined);
            assertArrayEquals(new String[]{"joined"},
                ((ShellResult.Completed) joined).result().outputs());
            assertEquals("echo a\necho b", process.commands().get(0));

            // 拼接模式只生效一次，执行后已自动复位。
            ShellResult solo = session.cmd("echo solo").exec();
            assertInstanceOf(ShellResult.Completed.class, solo);
            assertEquals("echo solo", process.commands().get(1));
        } finally {
            session.close();
        }
    }

    @Test
    void commandListenerInterceptsCommandBeforeExecution() throws Exception {
        FakeProcess process = new FakeProcess(cmd -> FakeProcess.Reply.ok("should not run"));
        ShellSession session = newSession(process);
        try {
            session.init("sh");
            AtomicReference<String> intercepted = new AtomicReference<>();
            session.setCommandListener(cmd -> {
                intercepted.set(cmd);
                return false;
            });

            ShellResult result = session.cmd("rm -rf /").exec();
            ShellResult.Failed failed = assertInstanceOf(ShellResult.Failed.class, result);
            assertEquals(ShellFailureReason.INTERCEPTED, failed.reason());
            assertEquals("rm -rf /", intercepted.get());
            assertTrue(process.commands().isEmpty());

            // 监听器抛异常时保守拦截，不让命令被意外执行。
            session.setCommandListener(cmd -> {
                throw new IllegalStateException("listener boom");
            });
            ShellResult.Failed thrown = assertInstanceOf(ShellResult.Failed.class,
                session.cmd("ls").exec());
            assertEquals(ShellFailureReason.INTERCEPTED, thrown.reason());
            assertTrue(process.commands().isEmpty());
        } finally {
            session.close();
        }
    }

    @Test
    void execTimesOutWhenCommandNeverCompletes() throws Exception {
        FakeProcess process = new FakeProcess(cmd -> null); // 永不回复
        ShellSession session = new ShellSession(command -> process, 100, 10_000);
        try {
            session.init("sh");
            ShellResult result = session.cmd("sleep 100").exec();
            ShellResult.Failed failed = assertInstanceOf(ShellResult.Failed.class, result);
            assertEquals(ShellFailureReason.TIMEOUT, failed.reason());
            assertTrue(process.awaitCommandCount(1, 1000));
        } finally {
            session.close();
        }
    }

    @Test
    void commandLevelTimeoutCompletesAsyncFuture() throws Exception {
        FakeProcess process = new FakeProcess(cmd -> null);
        ShellSession session = new ShellSession(command -> process, 10_000, 100);
        try {
            session.init("sh");
            CompletableFuture<ShellResult> future = session.cmd("hang").async();
            ShellResult result = future.get(2, TimeUnit.SECONDS);
            ShellResult.Failed failed = assertInstanceOf(ShellResult.Failed.class, result);
            assertEquals(ShellFailureReason.TIMEOUT, failed.reason());
        } finally {
            session.close();
        }
    }

    @Test
    void processAbnormalExitTriggersBrokenPipe() throws Exception {
        FakeProcess process = new FakeProcess(cmd -> null);
        ShellSession session = newSession(process);
        try {
            CountDownLatch broken = new CountDownLatch(1);
            AtomicReference<String> reason = new AtomicReference<>();
            session.setExecListener(new IExecListener() {
                @Override
                public void brokenPipe(String why, String[] errors) {
                    reason.set(why);
                    broken.countDown();
                }
            });
            session.init("sh");
            CompletableFuture<ShellResult> future = session.cmd("sleep 100").async();
            assertTrue(process.awaitCommandCount(1, 2000));

            process.crash("fatal error");

            ShellResult result = future.get(2, TimeUnit.SECONDS);
            ShellResult.Failed failed = assertInstanceOf(ShellResult.Failed.class, result);
            assertEquals(ShellFailureReason.IO_ERROR, failed.reason());
            assertTrue(broken.await(2, TimeUnit.SECONDS), "brokenPipe must be called");
            assertTrue(reason.get().contains("pipeline rupture"));
            assertFalse(session.isActive());
        } finally {
            session.close();
        }
    }

    @Test
    void closedSessionRejectsReuseWithError() throws Exception {
        FakeProcess process = new FakeProcess(cmd -> FakeProcess.Reply.ok("x"));
        ShellSession session = newSession(process);
        session.init("sh");
        assertTrue(session.isActive());
        session.close();
        assertFalse(session.isActive());

        assertThrows(IllegalStateException.class, () -> session.cmd("echo hi"));
        ShellResult execResult = session.exec();
        assertEquals(ShellFailureReason.IO_ERROR,
            assertInstanceOf(ShellResult.Failed.class, execResult).reason());
        ShellResult asyncResult = session.async().get(1, TimeUnit.SECONDS);
        assertEquals(ShellFailureReason.IO_ERROR,
            assertInstanceOf(ShellResult.Failed.class, asyncResult).reason());
    }

    @Test
    void execWithoutCommandFailsNotConfigured() throws Exception {
        FakeProcess process = new FakeProcess(cmd -> FakeProcess.Reply.ok());
        ShellSession session = newSession(process);
        try {
            session.init("sh");
            ShellResult result = session.exec();
            assertEquals(ShellFailureReason.NOT_CONFIGURED,
                assertInstanceOf(ShellResult.Failed.class, result).reason());
        } finally {
            session.close();
        }
    }

    @Test
    void asyncCompletesFutureAndNotifiesListeners() throws Exception {
        FakeProcess process = new FakeProcess(cmd -> FakeProcess.Reply.ok("async-out"));
        ShellSession session = newSession(process);
        try {
            session.init("sh");
            AtomicReference<String[]> globalOutputs = new AtomicReference<>();
            AtomicReference<String[]> commandOutputs = new AtomicReference<>();
            session.setExecListener(new IExecListener() {
                @Override
                public void output(String command, String exitCode, String[] outputs) {
                    globalOutputs.set(outputs);
                }
            });

            ShellResult result = session.cmd("echo async")
                .async(new IExecListener() {
                    @Override
                    public void output(String command, String exitCode, String[] outputs) {
                        commandOutputs.set(outputs);
                    }
                })
                .get(2, TimeUnit.SECONDS);

            assertInstanceOf(ShellResult.Completed.class, result);
            assertArrayEquals(new String[]{"async-out"}, globalOutputs.get());
            assertArrayEquals(new String[]{"async-out"}, commandOutputs.get());
        } finally {
            session.close();
        }
    }

    @Test
    void rootAndNormalSessionsCoexistIndependently() throws Exception {
        List<String> starts = new ArrayList<>();
        FakeProcess rootProcess = new FakeProcess(cmd -> FakeProcess.Reply.ok("root"));
        FakeProcess normalProcess = new FakeProcess(cmd -> FakeProcess.Reply.ok("normal"));
        ShellSession rootSession = new ShellSession(command -> {
            starts.add("root:" + command);
            return rootProcess;
        });
        ShellSession normalSession = new ShellSession(command -> {
            starts.add("normal:" + command);
            return normalProcess;
        });
        try {
            rootSession.init("su");
            normalSession.init("sh");
            assertTrue(rootSession.isActive());
            assertTrue(normalSession.isActive());

            ShellResult rootResult = rootSession.cmd("id").exec();
            ShellResult normalResult = normalSession.cmd("id").exec();
            assertArrayEquals(new String[]{"root"},
                ((ShellResult.Completed) rootResult).result().outputs());
            assertArrayEquals(new String[]{"normal"},
                ((ShellResult.Completed) normalResult).result().outputs());
            assertEquals(List.of("root:su", "normal:sh"), starts);
        } finally {
            rootSession.close();
            normalSession.close();
        }
    }

    @Test
    void completesWhenOutputHasNoTrailingNewline() {
        FakeProcess process = new FakeProcess(cmd -> FakeProcess.Reply.okWithoutTrailingNewline("no-newline"));
        ShellSession session = new ShellSession(command -> process, 2_000, 3_000);
        try {
            session.init("sh");
            ShellResult result = session.exec("printf no-newline");
            ShellResult.Completed completed = assertInstanceOf(ShellResult.Completed.class, result);
            assertArrayEquals(new String[]{"no-newline"}, completed.result().outputs());
        } finally {
            session.close();
        }
    }

    @Test
    void capsOutputLinesToPreventOom() {
        String[] manyLines = new String[20];
        for (int i = 0; i < manyLines.length; i++) {
            manyLines[i] = "line-" + i;
        }
        FakeProcess process = new FakeProcess(cmd -> FakeProcess.Reply.ok(manyLines));
        ShellSession session = new ShellSession(command -> process, 2_000, 3_000, 5);
        try {
            session.init("sh");
            ShellResult result = session.exec("seq 1 20");
            ShellResult.Completed completed = assertInstanceOf(ShellResult.Completed.class, result);
            assertArrayEquals(new String[]{"line-0", "line-1", "line-2", "line-3", "line-4"},
                completed.result().outputs());
        } finally {
            session.close();
        }
    }

    @Test
    void concurrentThreadsDoNotClobberBuilderCommands() throws Exception {
        FakeProcess process = new FakeProcess(cmd -> FakeProcess.Reply.ok("echo:" + cmd));
        ShellSession session = new ShellSession(command -> process, 3_000, 5_000);
        try {
            session.init("sh");
            int threads = 8;
            CountDownLatch start = new CountDownLatch(1);
            List<CompletableFuture<String>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final String cmd = "cmd-" + i;
                CompletableFuture<String> future = new CompletableFuture<>();
                futures.add(future);
                new Thread(() -> {
                    try {
                        start.await();
                        ShellResult res = session.cmd(cmd).exec();
                        ShellResult.Completed c = (ShellResult.Completed) res;
                        future.complete(c.result().outputs()[0]);
                    } catch (Throwable t) {
                        future.completeExceptionally(t);
                    }
                }).start();
            }
            start.countDown();
            for (int i = 0; i < threads; i++) {
                assertEquals("echo:cmd-" + i, futures.get(i).get(5, TimeUnit.SECONDS));
            }
        } finally {
            session.close();
        }
    }

    @Test
    void timeoutTerminatesWedgedSessionSoReinitRecoversCleanly() throws Exception {
        FakeProcess wedged = new FakeProcess(cmd -> null);
        FakeProcess healthy = new FakeProcess(cmd -> FakeProcess.Reply.ok("recovered:" + cmd));
        int[] starts = {0};
        ShellSession session = new ShellSession(command -> starts[0]++ == 0 ? wedged : healthy, 100, 10_000);
        try {
            session.init("sh");
            ShellResult timedOut = session.exec("sleep 100");
            assertEquals(ShellFailureReason.TIMEOUT,
                assertInstanceOf(ShellResult.Failed.class, timedOut).reason());
            assertFalse(session.isActive(), "Timed out session must be torn down");
            assertFalse(wedged.isAlive(), "Wedged process must be destroyed on timeout");

            // 重新 init 后应启动全新的健康进程，不再受卡死进程影响。
            session.init("sh");
            assertTrue(session.isActive());
            ShellResult recovered = session.exec("echo ok");
            ShellResult.Completed completed = assertInstanceOf(ShellResult.Completed.class, recovered);
            assertArrayEquals(new String[]{"recovered:echo ok"}, completed.result().outputs());
        } finally {
            session.close();
        }
    }

    @Test
    void crlfCommandIsNormalizedBeforeWriting() {
        FakeProcess process = new FakeProcess(cmd -> FakeProcess.Reply.ok("ok"));
        ShellSession session = newSession(process);
        try {
            session.init("sh");
            ShellResult result = session.exec("echo a\r\necho b");
            assertInstanceOf(ShellResult.Completed.class, result);
            assertEquals(List.of("echo a\necho b"), process.commands());
        } finally {
            session.close();
        }
    }
}
