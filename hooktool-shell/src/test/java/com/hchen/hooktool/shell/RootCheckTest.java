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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Root 检测的纯 JVM 测试：{@link ShellTool#checkRootSync(ProcessFactory, long, IExecListener)}
 * 的进程工厂与超时时长均可注入。
 */
class RootCheckTest {

    private static final class RecordingListener implements IExecListener {
        boolean called;
        boolean hasRoot;
        String exitCode;

        @Override
        public void onRootResult(boolean hasRoot, String exitCode) {
            called = true;
            this.hasRoot = hasRoot;
            this.exitCode = exitCode;
        }
    }

    private abstract static class StubProcess extends Process {
        volatile boolean destroyed;

        @Override
        public OutputStream getOutputStream() {
            return OutputStream.nullOutputStream();
        }

        @Override
        public InputStream getInputStream() {
            return InputStream.nullInputStream();
        }

        @Override
        public InputStream getErrorStream() {
            return InputStream.nullInputStream();
        }

        @Override
        public void destroy() {
            destroyed = true;
        }

        @Override
        public boolean isAlive() {
            return true;
        }
    }

    private static final class FixedExitProcess extends StubProcess {
        private final int exitCode;

        FixedExitProcess(int exitCode) {
            this.exitCode = exitCode;
        }

        @Override
        public int waitFor() {
            return exitCode;
        }

        @Override
        public boolean waitFor(long timeout, TimeUnit unit) {
            return true;
        }

        @Override
        public int exitValue() {
            return exitCode;
        }

        @Override
        public boolean isAlive() {
            return false;
        }
    }

    private static final class StuckProcess extends StubProcess {
        @Override
        public int waitFor() {
            throw new AssertionError("blocking waitFor must not be used");
        }

        @Override
        public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
            TimeUnit.MILLISECONDS.sleep(unit.toMillis(timeout));
            return false;
        }

        @Override
        public int exitValue() {
            throw new IllegalThreadStateException("still running");
        }
    }

    @Test
    void rootCheckSucceedsOnZeroExit() {
        AtomicReference<String> started = new AtomicReference<>();
        FixedExitProcess process = new FixedExitProcess(0);
        RecordingListener listener = new RecordingListener();

        boolean result = ShellTool.checkRootSync(command -> {
            started.set(command);
            return process;
        }, 100, listener);

        assertTrue(result);
        assertEquals("su -c true", started.get());
        assertTrue(listener.called);
        assertTrue(listener.hasRoot);
        assertEquals("0", listener.exitCode);
        assertTrue(process.destroyed);
    }

    @Test
    void rootCheckFailsOnNonZeroExit() {
        FixedExitProcess process = new FixedExitProcess(1);
        RecordingListener listener = new RecordingListener();

        boolean result = ShellTool.checkRootSync(command -> process, 100, listener);

        assertFalse(result);
        assertTrue(listener.called);
        assertFalse(listener.hasRoot);
        assertEquals("1", listener.exitCode);
    }

    @Test
    void rootCheckTimesOutAndReportsNoRoot() {
        StuckProcess process = new StuckProcess();
        RecordingListener listener = new RecordingListener();

        long begin = System.nanoTime();
        boolean result = ShellTool.checkRootSync(command -> process, 50, listener);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);

        assertFalse(result);
        assertTrue(listener.called);
        assertFalse(listener.hasRoot);
        assertEquals("-1", listener.exitCode);
        assertTrue(process.destroyed);
        assertTrue(elapsedMs >= 40, "must wait for the injected timeout, elapsed=" + elapsedMs);
    }
}
