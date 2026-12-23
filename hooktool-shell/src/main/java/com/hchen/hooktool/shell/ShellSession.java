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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.hchen.hooktool.log.AndroidLog;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 单个持久化 Shell 进程会话。
 * <p>
 * 会话独立持有进程、输入输出流与在途命令状态，可通过 {@link ProcessFactory} 注入进程创建逻辑，
 * 因而可在纯 JVM 环境中实例化并测试。{@link ShellTool} 在其上提供静态门面，
 * 并按 Root / 普通两种模式各持有一个会话，两者可同时存活、互不干扰。
 *
 * @author 焕晨HChen
 */
public final class ShellSession {
    private static final String TAG = "ShellSession";
    private static final byte[] LINE_BREAK = "\n".getBytes(StandardCharsets.UTF_8);
    /**
     * 同步 {@link #exec()} 阻塞等待结果的最大时长（毫秒）。
     */
    private static final long DEFAULT_EXEC_TIMEOUT_MS = 10_000;
    /**
     * 命令级兜底超时（毫秒）：超过该时长仍未收敛的命令将以失败完成，防止命令句柄泄漏。
     */
    private static final long DEFAULT_COMMAND_TIMEOUT_MS = 15_000;
    /**
     * 单条命令单个输出流（stdout / stderr）允许缓存的最大行数，防止超大输出引发宿主 OOM。
     */
    private static final int DEFAULT_MAX_OUTPUT_LINES = 10_000;

    /**
     * 全局自增命令 ID，跨会话重建持续递增，永不复用。
     */
    private static final AtomicLong NEXT_COMMAND_ID = new AtomicLong();

    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "HookTool-Shell-Scheduler");
        thread.setDaemon(true);
        return thread;
    });

    private final ProcessFactory processFactory;
    private final long execTimeoutMs;
    private final long commandTimeoutMs;
    private final int maxOutputLines;

    private final Object writeLock = new Object();
    private final AtomicBoolean brokenReported = new AtomicBoolean();
    /**
     * 线程隔离的链式命令构建槽：兼容 {@code cmd(...).exec()} 链式风格的同时，
     * 避免多线程并发调用时互相覆盖待执行命令或拼接状态。
     */
    private final ThreadLocal<PendingBuilder> pendingBuilder = new ThreadLocal<>();

    private volatile IExecListener execListener;
    private volatile ICommandListener commandListener;

    private volatile Process process = null;
    private volatile DataOutputStream os = null;
    private volatile StreamThread streamThread = null;
    private volatile String token = "";
    private volatile boolean closing = false;
    private volatile int generation = 0;

    public ShellSession(@NonNull ProcessFactory processFactory) {
        this(processFactory, DEFAULT_EXEC_TIMEOUT_MS, DEFAULT_COMMAND_TIMEOUT_MS, DEFAULT_MAX_OUTPUT_LINES);
    }

    /**
     * 包级超时注入入口，供纯 JVM 单元测试缩短等待时间。
     */
    ShellSession(@NonNull ProcessFactory processFactory, long execTimeoutMs, long commandTimeoutMs) {
        this(processFactory, execTimeoutMs, commandTimeoutMs, DEFAULT_MAX_OUTPUT_LINES);
    }

    /**
     * 包级超时与输出行数上限注入入口，供纯 JVM 单元测试验证有界缓冲。
     */
    ShellSession(@NonNull ProcessFactory processFactory, long execTimeoutMs,
                 long commandTimeoutMs, int maxOutputLines) {
        this.processFactory = Objects.requireNonNull(processFactory, "processFactory");
        this.execTimeoutMs = execTimeoutMs;
        this.commandTimeoutMs = commandTimeoutMs;
        this.maxOutputLines = Math.max(1, maxOutputLines);
    }

    /**
     * 设置会话级执行监听器（原 ShellTool 的全局监听器）。
     */
    public void setExecListener(@Nullable IExecListener execListener) {
        this.execListener = execListener;
    }

    /**
     * 设置会话级命令拦截监听器（原 ShellTool 的全局监听器）。
     */
    public void setCommandListener(@Nullable ICommandListener commandListener) {
        this.commandListener = commandListener;
    }

    /**
     * 初始化（或重建）Shell 进程流。
     *
     * @param shellCommand 启动 Shell 进程的命令（如 {@code su} 或 {@code sh}）
     * @throws IllegalStateException 启动 Shell 进程失败时抛出
     */
    public void init(@NonNull String shellCommand) {
        Objects.requireNonNull(shellCommand, "shellCommand");
        if (isActive()) return;

        // 旧会话可能因某条流结束而失效但进程仍存活，必须先释放，否则重复初始化会泄漏子进程与读取线程。
        StreamThread stale = detachStaleSession();
        if (stale != null) {
            // 读取线程的等待放在监视器之外。
            stale.close();
        }

        synchronized (this) {
            if (isActive()) return;
            if (shellCommand.isEmpty()) {
                throw new IllegalArgumentException("Shell command must not be empty.");
            }

            closing = false;
            brokenReported.set(false);
            pendingBuilder.remove();

            Process newProcess = null;
            try {
                newProcess = processFactory.start(shellCommand);
                DataOutputStream newOs = new DataOutputStream(newProcess.getOutputStream());
                token = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
                generation++;
                process = newProcess;
                os = newOs;
                streamThread = new StreamThread(newProcess.getInputStream(), newProcess.getErrorStream());
                streamThread.start();
            } catch (IOException e) {
                // 已创建的进程在此销毁，避免子进程与管道泄漏。
                if (newProcess != null) {
                    newProcess.destroy();
                }
                process = null;
                os = null;
                streamThread = null;
                throw new IllegalStateException("Error initializing shell stream.", e);
            }
        }
    }

    /**
     * 摘除已失效的旧会话并释放其进程与输出流。
     *
     * @return 旧会话的读取线程，无旧会话时返回 {@code null}
     */
    @Nullable
    private synchronized StreamThread detachStaleSession() {
        // 并发 init() 时其他线程可能已先完成初始化，不得销毁刚启动的活跃会话。
        if (isActive() || (process == null && os == null && streamThread == null)) {
            return null;
        }
        StreamThread stale = streamThread;
        Process oldProcess = process;
        DataOutputStream oldOs = os;
        process = null;
        os = null;
        streamThread = null;
        if (oldProcess != null) {
            oldProcess.destroy();
            if (oldProcess.isAlive()) {
                oldProcess.destroyForcibly();
            }
        }
        if (oldOs != null) {
            try {
                oldOs.close();
            } catch (IOException e) {
                AndroidLog.logW(TAG, "Error closing stale shell output stream.", e);
            }
        }
        return stale;
    }

    @NonNull
    public ShellSession enableSplicingMode() {
        getOrCreateBuilder().splicingMode = true;
        return this;
    }

    /**
     * 添加一条待执行的 Shell 命令（当前线程隔离）。
     *
     * @return 当前会话，支持链式调用
     * @throws IllegalStateException Shell 流已失效时抛出
     */
    @NonNull
    public ShellSession cmd(@NonNull String cmd) {
        Objects.requireNonNull(cmd, "cmd");
        if (!isActive()) {
            throw new IllegalStateException("Shell stream is dead.");
        }
        PendingBuilder builder = getOrCreateBuilder();
        if (builder.splicingMode) {
            builder.splicingCommands.add(cmd);
        } else {
            builder.command = cmd;
        }
        return this;
    }

    /**
     * 同步执行已添加的命令，阻塞当前线程直到命令执行完毕并返回结果。
     */
    @NonNull
    public ShellResult exec() {
        return execCommand(consumePendingCommand());
    }

    /**
     * 同步执行指定命令（无共享构建状态，推荐在多线程环境下直接使用）。
     *
     * @param cmd 待执行的 Shell 命令
     * @return 命令执行结果
     */
    @NonNull
    public ShellResult exec(@NonNull String cmd) {
        return execCommand(Objects.requireNonNull(cmd, "cmd"));
    }

    /**
     * 异步执行已添加的命令，立即返回结果句柄，不阻塞当前线程。
     */
    @NonNull
    public CompletableFuture<ShellResult> async() {
        return submitCommand(consumePendingCommand(), null);
    }

    /**
     * 异步执行已添加的命令，并仅向本次监听器回调结果。
     */
    @NonNull
    public CompletableFuture<ShellResult> async(@Nullable IExecListener execListener) {
        return submitCommand(consumePendingCommand(), execListener);
    }

    /**
     * 异步执行指定命令（无共享构建状态，推荐在多线程环境下直接使用）。
     *
     * @param cmd 待执行的 Shell 命令
     * @return 命令结果句柄
     */
    @NonNull
    public CompletableFuture<ShellResult> async(@NonNull String cmd) {
        return submitCommand(Objects.requireNonNull(cmd, "cmd"), null);
    }

    /**
     * 异步执行指定命令，并向本次监听器回调结果。
     *
     * @param cmd          待执行的 Shell 命令
     * @param execListener 本次命令专属监听器，可为 {@code null}
     * @return 命令结果句柄
     */
    @NonNull
    public CompletableFuture<ShellResult> async(@NonNull String cmd, @Nullable IExecListener execListener) {
        return submitCommand(Objects.requireNonNull(cmd, "cmd"), execListener);
    }

    @NonNull
    private ShellResult execCommand(@Nullable String cmd) {
        CompletableFuture<ShellResult> future = submitCommand(cmd, null);
        try {
            // 预飞行失败（未添加命令/被拦截）的 future 已处于完成态，get 立即返回。
            return future.get(execTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            AndroidLog.logW(TAG, "Shell exec timed out for command: " + cmd + ".", e);
            // 持久 Shell 已被超时命令阻塞，立即终止当前会话，避免后续命令排队雪崩超时或输出串扰。
            closeInternal(true);
            return new ShellResult.Failed(ShellFailureReason.TIMEOUT);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            AndroidLog.logW(TAG, "Shell exec interrupted while waiting for result.", e);
            return new ShellResult.Failed(ShellFailureReason.INTERRUPTED);
        } catch (ExecutionException e) {
            AndroidLog.logE(TAG, "Shell exec failed for command: " + cmd + ".", e);
            return new ShellResult.Failed(ShellFailureReason.IO_ERROR);
        }
    }

    /**
     * 统一提交命令入口：将指定命令写入 Shell 流并返回结果句柄。
     *
     * @param cmd            待执行命令，可为 {@code null}（表示未配置）
     * @param perCmdListener 本次命令专属监听器，可为 {@code null}
     * @return 命令结果句柄；无待执行命令、被拦截或 Shell 流已失效时返回已完成的失败结果
     */
    @NonNull
    private CompletableFuture<ShellResult> submitCommand(@Nullable String cmd,
                                                         @Nullable IExecListener perCmdListener) {
        if (!isActive()) {
            return CompletableFuture.completedFuture(new ShellResult.Failed(ShellFailureReason.IO_ERROR));
        }

        if (cmd == null) {
            return CompletableFuture.completedFuture(new ShellResult.Failed(ShellFailureReason.NOT_CONFIGURED));
        }

        // 监听器回调不持锁执行：回调内再调用 ShellSession 时不会与关闭流程互锁。
        ICommandListener listener = commandListener;
        if (listener != null) {
            boolean allowed;
            try {
                allowed = listener.onCommand(cmd);
            } catch (Throwable e) {
                // 监听器回调异常隔离：不中断执行，保守拦截该命令。
                AndroidLog.logW(TAG, "Error during global command listener callback.", e);
                allowed = false;
            }
            if (!allowed) {
                return CompletableFuture.completedFuture(new ShellResult.Failed(ShellFailureReason.INTERCEPTED));
            }
        }

        final long id;
        final String nonce;
        final StreamThread st;
        final String tokenSnapshot;
        final StreamThread.PendingCommand pc;
        synchronized (this) {
            if (!isActive()) {
                return CompletableFuture.completedFuture(new ShellResult.Failed(ShellFailureReason.IO_ERROR));
            }
            id = NEXT_COMMAND_ID.incrementAndGet();
            // 每命令独立随机 nonce：结束标记前缀不可预测，防止命令输出内容伪造标记截断/污染结果。
            nonce = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
            st = streamThread;
            tokenSnapshot = token;
            pc = new StreamThread.PendingCommand(id, generation, cmd, perCmdListener, nonce);
            st.pending.put(id, pc);
        }

        String marker = String.format(Locale.ROOT,
            "__HT_RET=$?; echo HTM_%s_%d_%s,$__HT_RET; echo HTM_%s_%d_%s,$__HT_RET 1>&2; unset __HT_RET",
            tokenSnapshot, id, nonce, tokenSnapshot, id, nonce
        );

        // 写管道可能阻塞（对端不读时），放在会话监视器之外，避免阻塞 close()。
        synchronized (writeLock) {
            if (!writeCommand(cmd, marker)) {
                st.pending.remove(id);
                pc.future.complete(new ShellResult.Failed(ShellFailureReason.IO_ERROR));
                return pc.future;
            }
        }

        scheduleTimeout(pc);
        return pc.future;
    }

    @NonNull
    private PendingBuilder getOrCreateBuilder() {
        PendingBuilder builder = pendingBuilder.get();
        if (builder == null) {
            builder = new PendingBuilder();
            pendingBuilder.set(builder);
        }
        return builder;
    }

    @Nullable
    private String consumePendingCommand() {
        PendingBuilder builder = pendingBuilder.get();
        if (builder == null) return null;
        pendingBuilder.remove();
        if (!builder.splicingMode) {
            return builder.command;
        }
        if (builder.splicingCommands.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < builder.splicingCommands.size(); i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(builder.splicingCommands.get(i));
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static final class PendingBuilder {
        boolean splicingMode;
        String command;
        final List<String> splicingCommands = new ArrayList<>();
    }

    /**
     * 为命令调度兜底超时任务：超时仍未收敛时以失败结果完成，防止命令句柄泄漏。
     *
     * @param pc 待调度的命令数据
     */
    private void scheduleTimeout(@NonNull StreamThread.PendingCommand pc) {
        pc.timeoutTask = SCHEDULER.schedule(() -> {
            if (!pc.completed.compareAndSet(false, true)) {
                return; // 已由正常完成路径胜出，放弃超时。
            }
            pc.future.complete(new ShellResult.Failed(ShellFailureReason.TIMEOUT));
            StreamThread st = streamThread;
            if (st != null) {
                st.pending.remove(pc.id);
            }
            // 超时命令已占死单进程 Shell，立即强拆会话以便调用方重新 init()/obtain() 恢复。
            closeInternal(true);
        }, commandTimeoutMs, TimeUnit.MILLISECONDS);
    }

    /**
     * 把一条命令以原始脚本块的形式写入 Shell 输入流。
     *
     * @param cmd    命令文本（可含换行）
     * @param marker 结束标记回显脚本
     * @return 写入成功返回 {@code true}
     */
    private boolean writeCommand(@NonNull String cmd, @NonNull String marker) {
        DataOutputStream output = os;
        if (output == null) {
            return false;
        }
        try {
            String normalized = cmd.replace("\r\n", "\n").replace('\r', '\n');
            output.write('{');
            output.write(LINE_BREAK);
            for (String line : normalized.split("\n", -1)) {
                output.write(line.getBytes(StandardCharsets.UTF_8));
                output.write(LINE_BREAK);
            }
            output.write('}');
            output.write(LINE_BREAK);
            output.write(marker.getBytes(StandardCharsets.UTF_8));
            output.write(LINE_BREAK);
            output.flush();
            return true;
        } catch (IOException e) {
            AndroidLog.logE(TAG, "Error writing command to shell stream: " + cmd + ".", e);
            return false;
        }
    }

    /**
     * 关闭当前 Shell 进程流并释放所有相关资源。
     */
    public void close() {
        closeInternal(false);
    }

    /**
     * 关闭会话核心实现。
     *
     * @param forceImmediate {@code true} 时跳过发送 {@code exit} 与优雅等待，直接终止已挂起进程（用于超时回收路径）
     */
    private void closeInternal(boolean forceImmediate) {
        final Process oldProcess;
        final DataOutputStream oldOs;
        final StreamThread st;
        final boolean alive;
        synchronized (this) {
            if (process == null && streamThread == null) {
                return;
            }
            // isActive() 在 closing 为 true 时恒返回 false，必须在置位前判断存活。
            alive = process != null && process.isAlive()
                && streamThread != null && streamThread.isActive();
            oldProcess = process;
            oldOs = os;
            st = streamThread;
            closing = true;
            process = null;
            os = null;
            pendingBuilder.remove();
            streamThread = null;
        }

        // 以下操作会在管道上阻塞或等待子进程，必须在监视器之外完成，否则会话里任何调用都会被一起挂住。
        if (!forceImmediate && alive && oldOs != null) {
            try {
                synchronized (writeLock) {
                    oldOs.write("exit".getBytes(StandardCharsets.UTF_8));
                    oldOs.write(LINE_BREAK);
                    oldOs.flush();
                }
            } catch (IOException e) {
                AndroidLog.logW(TAG, "Error sending exit command to shell stream.", e);
            }
        }

        if (oldProcess != null) {
            if (!forceImmediate) {
                try {
                    oldProcess.waitFor(3, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            oldProcess.destroy();
            if (!forceImmediate) {
                try {
                    oldProcess.waitFor(1, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (oldProcess.isAlive()) {
                oldProcess.destroyForcibly();
            }
        }

        if (oldOs != null) {
            try {
                oldOs.close();
            } catch (IOException e) {
                AndroidLog.logE(TAG, "Error closing shell output stream.", e);
            }
        }

        if (st != null) {
            for (StreamThread.PendingCommand pc : st.pending.values()) {
                failPending(pc);
            }
            // 同样在监视器之外 join 读取线程，避免与读取线程内的 onBrokenPipe 互等。
            st.close();
        }
    }

    /**
     * 以 {@link ShellFailureReason#IO_ERROR} 完成一个在途命令并取消其超时任务。
     */
    private static void failPending(@NonNull StreamThread.PendingCommand pc) {
        if (!pc.future.isDone()) {
            pc.future.complete(new ShellResult.Failed(ShellFailureReason.IO_ERROR));
        }
        if (pc.timeoutTask != null) {
            pc.timeoutTask.cancel(false);
        }
    }

    public synchronized boolean isActive() {
        if (streamThread == null || process == null || closing) {
            return false;
        }
        return process.isAlive() && streamThread.isActive();
    }

    /**
     * 处理 Shell 进程异常死亡：保证仅上报一次，完成在途命令并回调 {@code brokenPipe}，随后关闭进程流。不会自动重建进程。
     *
     * @param leftoverErrors 进程死亡时残留的错误输出行
     */
    private void onBrokenPipe(@NonNull String[] leftoverErrors) {
        if (!brokenReported.compareAndSet(false, true)) {
            return;
        }
        StreamThread st = streamThread;
        List<String> inFlight = new ArrayList<>();
        if (st != null) {
            for (StreamThread.PendingCommand pc : st.pending.values()) {
                inFlight.add(pc.command);
                failPending(pc);
            }
        }
        // 先关闭会话再回调：回调里重新 obtain() 建好的会话不会被随后的关闭逻辑销毁。
        close();
        IExecListener listener = execListener;
        if (st != null && listener != null) {
            try {
                listener.brokenPipe(
                    "Incorrect shell code causing pipeline rupture. In-flight commands: " + inFlight,
                    leftoverErrors
                );
            } catch (Throwable e) {
                AndroidLog.logE(TAG, "Error during brokenPipe callback.", e);
            }
        }
    }

    /**
     * 处理“进程仍存活但某条流已终止”的会话失效（如命令执行 {@code exec >/dev/null} 重定向）：在途命令改为以 {@link ShellFailureReason#IO_ERROR} 失败完成，残留输出供 {@code brokenPipe} 回调诊断。
     *
     * @param leftover 流终止时残留的未归属输出行
     */
    private void onStreamClosed(@NonNull String[] leftover) {
        StreamThread st = streamThread;
        if (st != null) {
            for (StreamThread.PendingCommand pc : st.pending.values()) {
                failPending(pc);
            }
        }
        if (brokenReported.compareAndSet(false, true)) {
            IExecListener listener = execListener;
            if (listener != null) {
                try {
                    listener.brokenPipe(
                        "Shell stream ended while process alive (e.g. exec redirect).",
                        leftover
                    );
                } catch (Throwable e) {
                    AndroidLog.logE(TAG, "Error during brokenPipe callback.", e);
                }
            }
        }
    }

    /**
     * Shell 标准输出和错误输出的读取线程管理类。
     *
     * @author 焕晨HChen
     */
    private final class StreamThread {
        private final InputStream input;
        private final InputStream error;
        private final Thread stdoutThread;
        private final Thread stderrThread;
        private final ConcurrentHashMap<Long, PendingCommand> pending = new ConcurrentHashMap<>();

        private StreamThread(@NonNull InputStream inputStream, @NonNull InputStream errorStream) {
            input = inputStream;
            error = errorStream;
            stdoutThread = new Thread(this::readStdout, "HookTool-Shell-Stdout");
            stderrThread = new Thread(this::readStderr, "HookTool-Shell-Stderr");
            stdoutThread.setDaemon(true);
            stderrThread.setDaemon(true);
        }

        private void start() {
            stdoutThread.start();
            stderrThread.start();
        }

        private boolean isActive() {
            return stdoutThread.isAlive() && stderrThread.isAlive();
        }

        private void readStdout() {
            List<String> buffer = new ArrayList<>();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (handleLine(line, false, buffer)) {
                        buffer = new ArrayList<>();
                    } else if (buffer.size() < maxOutputLines) {
                        buffer.add(line);
                    }
                }
            } catch (IOException e) {
                if (!closing) {
                    AndroidLog.logE(TAG, "Error reading shell standard output stream.", e);
                }
            }
            onStreamEof(toArray(buffer));
        }

        private void readStderr() {
            List<String> buffer = new ArrayList<>();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(error, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (handleLine(line, true, buffer)) {
                        buffer = new ArrayList<>();
                    } else if (buffer.size() < maxOutputLines) {
                        buffer.add(line);
                    }
                }
            } catch (IOException e) {
                if (!closing) {
                    AndroidLog.logE(TAG, "Error reading shell standard error stream.", e);
                }
            }
            onStreamEof(toArray(buffer));
        }

        /**
         * 处理一行输出：解析结束标记行并移交缓冲，普通行返回 {@code false} 由调用方入缓冲。
         * <p>
         * 兼容命令未输出尾部换行符导致标记紧贴在上一行末尾的场景（如 {@code printf "ok"}）：
         * 会将标记前的前缀内容保留到当前输出缓冲后再完成该条命令。
         *
         * @param line    当前读取的行
         * @param isError 是否来自错误输出流
         * @param buffer  当前流缓冲
         * @return 若是已处理的标记行返回 {@code true}（不应再入缓冲）
         */
        private boolean handleLine(@NonNull String line, boolean isError, @NonNull List<String> buffer) {
            String prefix = "HTM_" + token + "_";
            int markerStart = line.indexOf(prefix);
            if (markerStart < 0) {
                return false;
            }
            Marker marker = parseMarker(line, markerStart, prefix);
            if (marker == null) {
                return false;
            }
            PendingCommand pc = pending.get(marker.id);
            if (pc == null || pc.generation != generation || !pc.nonce.equals(marker.nonce)) {
                // 非本会话的有效标记（伪造/陈旧/nonce 不匹配）：整行标记丢弃；行内误撞前缀时保留原行。
                return markerStart == 0;
            }
            if (markerStart > 0 && buffer.size() < maxOutputLines) {
                buffer.add(line.substring(0, markerStart));
            }
            if (isError) {
                pc.errLines = toArray(buffer);
            } else {
                pc.outLines = toArray(buffer);
            }
            pc.exitCode = marker.exitCode;
            maybeComplete(pc);
            return true;
        }

        @Nullable
        private Marker parseMarker(@NonNull String line, int markerStart, @NonNull String prefix) {
            String body = line.substring(markerStart + prefix.length());
            int underscore = body.indexOf('_');
            int comma = body.indexOf(',');
            if (underscore < 0 || comma < 0 || underscore >= comma) {
                return null;
            }
            try {
                long id = Long.parseLong(body.substring(0, underscore));
                String nonce = body.substring(underscore + 1, comma);
                String exitCode = body.substring(comma + 1).trim();
                return new Marker(id, nonce, exitCode);
            } catch (NumberFormatException e) {
                AndroidLog.logD(TAG, "Ignoring unparseable shell marker line: " + line + ".", e);
                return null;
            }
        }

        /**
         * 双流标记均到达时组装结果并完成命令（含回调分发）。
         *
         * @param pc 待完成的命令数据
         */
        private void maybeComplete(@NonNull PendingCommand pc) {
            if (pc.future.isDone() || pc.outLines == null || pc.errLines == null) {
                return;
            }
            completeCommand(pc, new CommandResult(pc.command, pc.exitCode, pc.outLines, pc.errLines));
        }

        /**
         * 完成命令：先取消超时任务，再分发监听器回调，最后完成 {@link CompletableFuture} 并清理登记。
         *
         * @param pc     命令数据
         * @param result 组装好的命令结果
         */
        private void completeCommand(@NonNull PendingCommand pc, @NonNull CommandResult result) {
            if (!pc.completed.compareAndSet(false, true)) {
                return;
            }
            if (pc.timeoutTask != null) {
                pc.timeoutTask.cancel(false);
            }
            dispatchCallbacks(pc, result);
            pc.future.complete(new ShellResult.Completed(result));
            pending.remove(pc.id);
        }

        /**
         * 按退出码分发 output/error 回调：先全局监听器，后命令专属监听器；回调在读取线程上执行，回调内请勿同步调用 {@link #exec()}。
         *
         * @param pc     命令数据
         * @param result 命令结果
         */
        private void dispatchCallbacks(@NonNull PendingCommand pc, @NonNull CommandResult result) {
            boolean success = "0".equals(result.exitCode());
            IExecListener global = execListener;
            if (global != null) {
                try {
                    if (success) {
                        global.output(result.command(), result.exitCode(), result.outputs());
                    } else {
                        global.error(result.command(), result.exitCode(), result.errors());
                    }
                } catch (Throwable e) {
                    AndroidLog.logW(TAG, "Error during global exec listener callback for command: " + result.command(), e);
                }
            }
            if (pc.perCmdListener != null) {
                try {
                    if (success) {
                        pc.perCmdListener.output(result.command(), result.exitCode(), result.outputs());
                    } else {
                        pc.perCmdListener.error(result.command(), result.exitCode(), result.errors());
                    }
                } catch (Throwable e) {
                    AndroidLog.logW(TAG, "Error during per-command exec listener callback for command: " + result.command(), e);
                }
            }
        }

        /**
         * 某条流结束时触发：进程异常死亡则上报 brokenPipe 并关闭；进程存活但流已终止（如命令重定向关闭流）则按会话失效处理。
         *
         * @param leftover 流结束时残留的未归属输出行
         */
        private void onStreamEof(@NonNull String[] leftover) {
            // 会话已被摘除或替换时，迟到的流结束不能再影响新会话。
            if (closing || streamThread != this) {
                return;
            }
            Process current = process;
            if (current != null && !current.isAlive()) {
                onBrokenPipe(leftover);
                return;
            }
            onStreamClosed(leftover);
        }

        private void close() {
            Thread current = Thread.currentThread();
            interruptAndJoin(stdoutThread, current);
            interruptAndJoin(stderrThread, current);
            pending.clear();
        }

        private void interruptAndJoin(@NonNull Thread thread, @NonNull Thread current) {
            if (thread == current) {
                return;
            }
            thread.interrupt();
            try {
                thread.join(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @NonNull
        private String[] toArray(@NonNull List<String> list) {
            return list.toArray(new String[0]);
        }

        /**
         * 命令结束标记的解析结果。
         *
         * @author 焕晨HChen
         */
        private static final class Marker {
            private final long id;
            @NonNull
            private final String nonce;
            private final String exitCode;

            private Marker(long id, @NonNull String nonce, @NonNull String exitCode) {
                this.id = id;
                this.nonce = nonce;
                this.exitCode = exitCode;
            }
        }

        /**
         * 单条命令的待处理数据：持有独立的 {@link CompletableFuture}、随机 nonce 与收集缓冲。
         *
         * @author 焕晨HChen
         */
        private static final class PendingCommand {
            private final long id;
            private final int generation;
            @NonNull
            private final String command;
            @NonNull
            private final CompletableFuture<ShellResult> future;
            @Nullable
            private final IExecListener perCmdListener;
            /**
             * 本命令结束标记前缀中携带的随机 nonce，用于校验标记真伪。
             */
            @NonNull
            private final String nonce;
            /**
             * 命令是否已被完整执行一次（回调 + 完成 + 清理），用于双读取线程与超时任务并发防护。
             */
            private final AtomicBoolean completed = new AtomicBoolean();
            /**
             * 标准输出/错误输出的收集结果，为 {@code null} 表示该流标记尚未到达。
             */
            private volatile String[] outLines;
            private volatile String[] errLines;
            private volatile String exitCode = "-1";
            private volatile ScheduledFuture<?> timeoutTask;

            private PendingCommand(long id, int generation, @NonNull String command,
                           @Nullable IExecListener perCmdListener, @NonNull String nonce) {
                this.id = id;
                this.generation = generation;
                this.command = command;
                this.future = new CompletableFuture<>();
                this.perCmdListener = perCmdListener;
                this.nonce = nonce;
            }
        }
    }
}
