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

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 假 Shell 进程：实现 {@link Process} 的流接口，并模拟 ShellSession 写入的标记协议。
 * <p>
 * 从 stdin 读取 {@code { ... } + __HT_RET 回显脚本} 的脚本块，解析其中的
 * {@code HTM_<token>_<id>_<nonce>,<exit>} 结束标记，再把配置好的输出与标记回写到
 * stdout / stderr，从而无需真实 {@code su}/{@code sh} 即可驱动 ShellSession。
 */
class FakeProcess extends Process {
    /** 单条命令的模拟结果。 */
    static final class Reply {
        final String exitCode;
        final String[] outputs;
        final String[] errors;
        final boolean noTrailingNewline;

        Reply(String exitCode, String[] outputs, String[] errors) {
            this(exitCode, outputs, errors, false);
        }

        Reply(String exitCode, String[] outputs, String[] errors, boolean noTrailingNewline) {
            this.exitCode = exitCode;
            this.outputs = outputs;
            this.errors = errors;
            this.noTrailingNewline = noTrailingNewline;
        }

        static Reply ok(String... outputs) {
            return new Reply("0", outputs, new String[0], false);
        }

        static Reply okWithoutTrailingNewline(String output) {
            return new Reply("0", new String[]{output}, new String[0], true);
        }

        static Reply fail(String exitCode, String... errors) {
            return new Reply(exitCode, new String[0], errors, false);
        }
    }

    /** 命令处理回调；返回 {@code null} 表示故意不回复（用于超时场景）。 */
    @FunctionalInterface
    interface CommandHandler {
        Reply handle(String command);
    }

    private static final Pattern MARKER = Pattern.compile("HTM_([^_\\s]+)_(\\d+)_([^,\\s]+),");

    private final PipedOutputStream stdinWriter;
    private final PipedInputStream stdinPipe;
    private final PipedInputStream stdoutPipe;
    private final PipedOutputStream stdoutWriter;
    private final PipedInputStream stderrPipe;
    private final PipedOutputStream stderrWriter;
    private final AtomicBoolean alive = new AtomicBoolean(true);
    private final CountDownLatch exited = new CountDownLatch(1);
    private final List<String> commands = Collections.synchronizedList(new ArrayList<>());
    private final CommandHandler handler;
    private final Thread shellThread;
    private volatile int exitCode = 0;

    FakeProcess(CommandHandler handler) {
        this.handler = handler;
        try {
            stdinPipe = new PipedInputStream(64 * 1024);
            stdinWriter = new PipedOutputStream(stdinPipe);
            stdoutWriter = new PipedOutputStream();
            stdoutPipe = new PipedInputStream(stdoutWriter, 64 * 1024);
            stderrWriter = new PipedOutputStream();
            stderrPipe = new PipedInputStream(stderrWriter, 64 * 1024);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        shellThread = new Thread(this::run, "FakeShell-Process");
        shellThread.setDaemon(true);
        shellThread.start();
    }

    List<String> commands() {
        synchronized (commands) {
            return new ArrayList<>(commands);
        }
    }

    boolean awaitCommandCount(int count, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (commands.size() >= count) return true;
            Thread.sleep(5);
        }
        return commands.size() >= count;
    }

    private void run() {
        try (BufferedReader reader = new BufferedReader(
            new InputStreamReader(stdinPipe, StandardCharsets.UTF_8))) {
            List<String> block = new ArrayList<>();
            boolean inBlock = false;
            boolean awaitMarker = false;
            String line;
            while ((line = reader.readLine()) != null) {
                if (inBlock) {
                    if ("}".equals(line)) {
                        inBlock = false;
                        awaitMarker = true;
                    } else {
                        block.add(line);
                    }
                    continue;
                }
                if (awaitMarker) {
                    Matcher matcher = MARKER.matcher(line);
                    if (matcher.find()) {
                        handleCommand(block, matcher.group(1), Long.parseLong(matcher.group(2)), matcher.group(3));
                    }
                    awaitMarker = false;
                    block.clear();
                    continue;
                }
                if ("{".equals(line)) {
                    inBlock = true;
                    block.clear();
                } else if ("exit".equals(line)) {
                    finish(0);
                    return;
                }
            }
        } catch (IOException ignored) {
            // 流关闭视为进程退出。
        }
    }

    private void handleCommand(List<String> block, String token, long id, String nonce) {
        String command = String.join("\n", block);
        commands.add(command);
        Reply reply = handler == null ? Reply.ok() : handler.handle(command);
        if (reply == null) {
            return; // 故意不回复：制造超时。
        }
        if (reply.noTrailingNewline && reply.outputs.length > 0) {
            writeRaw(stdoutWriter, reply.outputs[0] + "HTM_" + token + "_" + id + "_" + nonce + "," + reply.exitCode + "\n");
        } else {
            write(stdoutWriter, reply.outputs);
            write(stdoutWriter, new String[]{"HTM_" + token + "_" + id + "_" + nonce + "," + reply.exitCode});
        }
        write(stderrWriter, reply.errors);
        write(stderrWriter, new String[]{"HTM_" + token + "_" + id + "_" + nonce + "," + reply.exitCode});
    }

    private void writeRaw(PipedOutputStream out, String text) {
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException ignored) {
        }
    }

    private void write(PipedOutputStream out, String[] lines) {
        try {
            for (String line : lines) {
                out.write(line.getBytes(StandardCharsets.UTF_8));
                out.write('\n');
            }
            out.flush();
        } catch (IOException ignored) {
        }
    }

    /** 模拟进程异常死亡：先吐出残留错误行，再终止流（不会写出结束标记）。 */
    void crash(String... leftoverErrors) {
        if (!alive.compareAndSet(true, false)) return;
        exitCode = 137;
        write(stderrWriter, leftoverErrors);
        closeQuietly(stdoutWriter);
        closeQuietly(stderrWriter);
        closeQuietly(stdinPipe);
        exited.countDown();
    }

    private void finish(int code) {
        if (alive.compareAndSet(true, false)) {
            exitCode = code;
            exited.countDown();
        }
        closeQuietly(stdoutWriter);
        closeQuietly(stderrWriter);
        closeQuietly(stdinPipe);
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (IOException ignored) {
        }
    }

    @Override
    public OutputStream getOutputStream() {
        return stdinWriter;
    }

    @Override
    public InputStream getInputStream() {
        return stdoutPipe;
    }

    @Override
    public InputStream getErrorStream() {
        return stderrPipe;
    }

    @Override
    public int waitFor() throws InterruptedException {
        exited.await();
        return exitCode;
    }

    @Override
    public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
        return exited.await(timeout, unit);
    }

    @Override
    public int exitValue() {
        if (alive.get()) {
            throw new IllegalThreadStateException("process is still alive");
        }
        return exitCode;
    }

    @Override
    public void destroy() {
        if (alive.compareAndSet(true, false)) {
            exitCode = 143;
            exited.countDown();
        }
        closeQuietly(stdoutWriter);
        closeQuietly(stderrWriter);
        closeQuietly(stdinPipe);
    }

    @Override
    public boolean isAlive() {
        return alive.get();
    }
}
