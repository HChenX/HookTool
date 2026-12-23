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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * {@link ShellTool} 门面委托测试：验证按模式持有独立会话与监听器委托。
 */
class ShellToolFacadeTest {

    @AfterEach
    void cleanup() {
        ShellTool.close();
        ShellTool.setProcessFactoryForTest(null);
        ShellTool.setShellCommands(new String[]{"su", "sh"});
        ShellTool.setExecListener(null);
        ShellTool.setCommandListener(null);
        ShellTool.setRoot(false);
    }

    @Test
    void rootAndNormalSessionsAreHeldSimultaneously() {
        List<String> starts = new ArrayList<>();
        FakeProcess rootProcess = new FakeProcess(cmd -> FakeProcess.Reply.ok("from-root"));
        FakeProcess normalProcess = new FakeProcess(cmd -> FakeProcess.Reply.ok("from-normal"));
        ShellTool.setProcessFactoryForTest(command -> {
            starts.add(command);
            return "su".equals(command) ? rootProcess : normalProcess;
        });

        ShellTool root = ShellTool.obtain(true);
        assertTrue(ShellTool.isActive());
        assertArrayEquals(new String[]{"from-root"}, outputs(root.cmd("id").exec()));

        ShellTool normal = ShellTool.obtain(false);
        assertTrue(ShellTool.isActive());
        assertArrayEquals(new String[]{"from-normal"}, outputs(normal.cmd("id").exec()));

        // 切回 Root 模式：复用的是仍然存活的 Root 会话，不会重复启动进程。
        ShellTool backToRoot = ShellTool.obtain(true);
        assertTrue(ShellTool.isActive());
        assertArrayEquals(new String[]{"from-root"}, outputs(backToRoot.cmd("id").exec()));
        assertEquals(List.of("su", "sh"), starts);
    }

    @Test
    void globalCommandListenerDelegatesToBothSessions() {
        FakeProcess rootProcess = new FakeProcess(cmd -> FakeProcess.Reply.ok("root"));
        FakeProcess normalProcess = new FakeProcess(cmd -> FakeProcess.Reply.ok("normal"));
        ShellTool.setProcessFactoryForTest(command ->
            "su".equals(command) ? rootProcess : normalProcess);
        ShellTool.setCommandListener(command -> false);

        ShellTool.obtain(true);
        ShellResult rootResult = ShellTool.obtain(true).cmd("id").exec();
        assertEquals(ShellFailureReason.INTERCEPTED,
            assertInstanceOf(ShellResult.Failed.class, rootResult).reason());

        ShellTool.obtain(false);
        ShellResult normalResult = ShellTool.obtain(false).cmd("id").exec();
        assertEquals(ShellFailureReason.INTERCEPTED,
            assertInstanceOf(ShellResult.Failed.class, normalResult).reason());
        assertEquals(0, rootProcess.commands().size());
        assertEquals(0, normalProcess.commands().size());
    }

    @Test
    void concurrentObtainInitializesRequestedSessions() throws Exception {
        List<String> started = Collections.synchronizedList(new ArrayList<>());
        FakeProcess rootProcess = new FakeProcess(cmd -> FakeProcess.Reply.ok("from-root"));
        FakeProcess normalProcess = new FakeProcess(cmd -> FakeProcess.Reply.ok("from-normal"));
        ShellTool.setProcessFactoryForTest(command -> {
            started.add(command);
            return "su".equals(command) ? rootProcess : normalProcess;
        });

        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            final boolean isRoot = i % 2 == 0;
            new Thread(() -> {
                try {
                    start.await();
                    ShellTool.obtain(isRoot);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }
        start.countDown();
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertTrue(started.contains("su"));
        assertTrue(started.contains("sh"));
        assertEquals(2, started.size());
    }

    @Test
    void rootAndNormalHandlesDoNotInterfereAcrossThreads() {
        FakeProcess rootProcess = new FakeProcess(cmd -> FakeProcess.Reply.ok("root:" + cmd));
        FakeProcess normalProcess = new FakeProcess(cmd -> FakeProcess.Reply.ok("normal:" + cmd));
        ShellTool.setProcessFactoryForTest(command ->
            "su".equals(command) ? rootProcess : normalProcess);

        ShellTool rootHandle = ShellTool.obtain(true);
        ShellTool normalHandle = ShellTool.obtain(false);

        // 获取 normalHandle 后，先前拿到的 rootHandle 依然绑定 Root 会话。
        assertArrayEquals(new String[]{"root:whoami"}, outputs(rootHandle.exec("whoami")));
        assertArrayEquals(new String[]{"normal:whoami"}, outputs(normalHandle.exec("whoami")));
    }

    private static String[] outputs(ShellResult result) {
        ShellResult.Completed completed = assertInstanceOf(ShellResult.Completed.class, result);
        return completed.result().outputs();
    }
}
