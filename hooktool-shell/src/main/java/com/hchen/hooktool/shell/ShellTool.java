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

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Shell 命令执行工具类。
 * <p>
 * 提供同步与异步两种执行方式，支持 Root 与普通两种模式。静态门面本身不持有进程状态，
 * 具体的会话核心由 {@link ShellSession} 实现：Root 与普通模式各有一个独立会话，按需创建并可同时存活。
 * <pre>{@code
 * ShellTool shell = ShellTool.obtain(true);
 * ShellResult result = shell.cmd("ls /data").exec();
 * if (result instanceof ShellResult.Completed completed && completed.isSuccess()) {
 *     String[] outputs = completed.result().outputs();
 * }
 * }</pre>
 *
 * @author 焕晨HChen
 */
public final class ShellTool {
    private static final String TAG = "ShellTool";
    /**
     * Root 检测 {@code su -c true} 的等待超时（毫秒）：超时视为无 Root 权限，避免单线程检测被挂起的 su 占死。
     */
    private static final long ROOT_CHECK_TIMEOUT_MS = 5_000;

    private static volatile boolean sIsRoot = false;
    private static volatile String[] sShellCommands = new String[]{"su", "sh"};
    private static final ProcessFactory DEFAULT_PROCESS_FACTORY =
        command -> new ProcessBuilder(command.trim().split("\\s+")).start();
    private static volatile ProcessFactory sProcessFactory = DEFAULT_PROCESS_FACTORY;

    /** 普通模式会话。 */
    private static final ShellSession NORMAL_SESSION =
        new ShellSession(command -> sProcessFactory.start(command));
    /** Root 模式会话。 */
    private static final ShellSession ROOT_SESSION =
        new ShellSession(command -> sProcessFactory.start(command));
    /** 普通模式门面实例（固定绑定普通会话，避免跨线程切换模式互相干扰）。 */
    private static final ShellTool NORMAL_TOOL = new ShellTool(NORMAL_SESSION);
    /** Root 模式门面实例（固定绑定 Root 会话，避免跨线程切换模式互相干扰）。 */
    private static final ShellTool ROOT_TOOL = new ShellTool(ROOT_SESSION);
    /** 最近一次 {@link #obtain()} 选中的会话，供静态 {@link #isActive()} 查询。 */
    private static volatile ShellSession sActiveSession = NORMAL_SESSION;

    private static final ExecutorService ROOT_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "HookTool-RootCheck");
        thread.setDaemon(true);
        return thread;
    });

    private final ShellSession mSession;

    private ShellTool(@NonNull ShellSession session) {
        mSession = session;
    }

    /**
     * 获取 {@link ShellTool} 单例并初始化 Shell 进程流。
     * <p>
     * 使用当前通过 {@link #setRoot(boolean)} 设定的模式启动 Shell 进程。
     *
     * @return {@link ShellTool} 单例实例
     * @throws IllegalStateException 启动 Shell 进程失败时抛出（例如无 root 权限执行 su）
     */
    @NonNull
    public static ShellTool obtain() {
        return obtainFor(sIsRoot);
    }

    /**
     * 获取 {@link ShellTool} 单例，同时指定 Root 模式并初始化 Shell 进程流。
     *
     * @param isRoot {@code true} 使用 {@code su}（Root 模式），{@code false} 使用 {@code sh}（普通模式）
     * @return {@link ShellTool} 单例实例
     */
    @NonNull
    public static ShellTool obtain(boolean isRoot) {
        setRoot(isRoot);
        return obtainFor(isRoot);
    }

    @NonNull
    private static ShellTool obtainFor(boolean isRoot) {
        ShellSession session = sessionFor(isRoot);
        if (!session.isActive()) {
            String[] commands = sShellCommands;
            validateShellCommands(commands);
            session.init(isRoot ? commands[0] : commands[1]);
        }
        sActiveSession = session;
        return toolFor(isRoot);
    }

    /**
     * 设置 Shell 的 Root 模式。
     * <p>
     * 仅切换后续 {@link #obtain()} 使用的会话；两种模式的会话彼此独立，可同时存活。
     *
     * @param isRoot {@code true} 启用 Root 模式，{@code false} 使用普通模式
     * @return 对应模式的 {@link ShellTool} 实例，支持链式调用
     */
    @NonNull
    public static ShellTool setRoot(boolean isRoot) {
        ShellTool.sIsRoot = isRoot;
        return toolFor(isRoot);
    }

    /**
     * 自定义 Shell 启动命令。
     * <p>
     * 数组长度必须为 2：第一个元素为 Root 模式命令，第二个为普通模式命令。
     *
     * @param commands Shell 命令数组，长度必须为 2
     * @return 当前默认模式的 {@link ShellTool} 实例，支持链式调用
     */
    @NonNull
    public static ShellTool setShellCommands(@NonNull String[] commands) {
        sShellCommands = commands.clone();
        return toolFor(sIsRoot);
    }

    /**
     * 设置全局执行监听器，用于接收所有命令（同步与异步）的输出和错误回调。
     * <p>
     * 设置新监听器会覆盖此前注册的全局监听器；回调在读取线程上执行，回调内请勿同步调用 {@link #exec()}。
     *
     * @param execListener 执行监听器实例；传 {@code null} 可取消监听
     * @return 当前默认模式的 {@link ShellTool} 实例，支持链式调用
     */
    @NonNull
    public static ShellTool setExecListener(@Nullable IExecListener execListener) {
        NORMAL_SESSION.setExecListener(execListener);
        ROOT_SESSION.setExecListener(execListener);
        return toolFor(sIsRoot);
    }

    /**
     * 设置全局命令监听器，在命令执行前进行拦截。
     * <p>
     * 监听器的 {@code onCommand} 方法返回 {@code false} 时将阻止该命令的执行。
     *
     * @param listener 命令监听器实例；传 {@code null} 可取消监听
     * @return 当前默认模式的 {@link ShellTool} 实例，支持链式调用
     */
    @NonNull
    public static ShellTool setCommandListener(@Nullable ICommandListener listener) {
        NORMAL_SESSION.setCommandListener(listener);
        ROOT_SESSION.setCommandListener(listener);
        return toolFor(sIsRoot);
    }

    /**
     * 判断当前 Shell 进程流是否处于活跃状态。
     *
     * @return Shell 进程存活且读取线程正常运行时返回 {@code true}
     */
    public static boolean isActive() {
        return sActiveSession.isActive();
    }

    /**
     * 判断指定模式（Root 或普通）的 Shell 会话是否处于活跃状态，不受跨线程模式切换影响。
     *
     * @param isRoot {@code true} 查询 Root 会话，{@code false} 查询普通会话
     * @return 对应会话活跃时返回 {@code true}
     */
    public static boolean isActive(boolean isRoot) {
        return sessionFor(isRoot).isActive();
    }

    /**
     * 判断当前实例所绑定模式的 Shell 会话是否处于活跃状态。
     *
     * @return 绑定会话活跃时返回 {@code true}
     */
    public boolean isSessionActive() {
        return mSession.isActive();
    }

    /**
     * 关闭当前 Shell 进程流并释放所有相关资源。
     * <p>
     * 会同时关闭 Root 与普通两个会话；关闭后不会自动重建，需要重建请重新调用 {@link #obtain()}。
     */
    public static void close() {
        ROOT_SESSION.close();
        NORMAL_SESSION.close();
    }

    /**
     * 启用命令拼接模式（当前线程隔离）。
     * <p>
     * 启用后，通过 {@link #cmd(String)} 添加的多条命令将以换行符连接后拼接为一条命令一次性执行；拼接模式在执行一次后自动关闭。
     *
     * @return 当前 {@link ShellTool} 实例，支持链式调用
     */
    @NonNull
    public ShellTool enableSplicingMode() {
        mSession.enableSplicingMode();
        return this;
    }

    /**
     * 添加一条待执行的 Shell 命令（当前线程隔离）。
     * <p>
     * 命令内容若包含 {@code exit} 会终止持久化 Shell 会话，之后需重新 {@link #obtain()}。
     *
     * @param cmd 命令字符串
     * @return 当前 {@link ShellTool} 实例，支持链式调用
     * @throws IllegalStateException Shell 流已失效时抛出
     */
    @NonNull
    public ShellTool cmd(@NonNull String cmd) {
        mSession.cmd(cmd);
        return this;
    }

    /**
     * 同步执行已添加的命令，阻塞当前线程直到命令执行完毕并返回结果。
     * <p>
     * 阻塞等待存在超时（默认 10 秒），超时返回 {@link ShellFailureReason#TIMEOUT} 失败结果，不会永久阻塞。
     *
     * @return 命令执行流程结果：流程收敛为 {@link ShellResult.Completed}，流程失败为 {@link ShellResult.Failed}
     */
    @NonNull
    public ShellResult exec() {
        return mSession.exec();
    }

    /**
     * 同步执行指定命令（无共享构建状态，推荐在并发场景直接使用）。
     *
     * @param cmd 命令字符串
     * @return 命令执行流程结果
     */
    @NonNull
    public ShellResult exec(@NonNull String cmd) {
        return mSession.exec(cmd);
    }

    /**
     * 异步执行已添加的命令，立即返回结果句柄，不阻塞当前线程。
     * <p>
     * 命令完成会触发全局执行监听器（{@link #setExecListener}）的对应回调。
     *
     * @return 命令结果的 {@link CompletableFuture} 句柄
     */
    @NonNull
    public CompletableFuture<ShellResult> async() {
        return mSession.async();
    }

    /**
     * 异步执行已添加的命令，并仅向本次监听器回调结果。
     *
     * @param execListener 本次命令的监听器
     * @return 命令结果的 {@link CompletableFuture} 句柄
     */
    @NonNull
    public CompletableFuture<ShellResult> async(@NonNull IExecListener execListener) {
        return mSession.async(execListener);
    }

    /**
     * 异步执行指定命令（无共享构建状态，推荐在并发场景直接使用）。
     *
     * @param cmd 命令字符串
     * @return 命令结果的 {@link CompletableFuture} 句柄
     */
    @NonNull
    public CompletableFuture<ShellResult> async(@NonNull String cmd) {
        return mSession.async(cmd);
    }

    /**
     * 异步执行指定命令，并向本次监听器回调结果。
     *
     * @param cmd          命令字符串
     * @param execListener 本次命令的监听器
     * @return 命令结果的 {@link CompletableFuture} 句柄
     */
    @NonNull
    public CompletableFuture<ShellResult> async(@NonNull String cmd, @Nullable IExecListener execListener) {
        return mSession.async(cmd, execListener);
    }

    // --------------------------------------- Root Check -------------------------------------------

    /**
     * 同步检查当前设备是否具备 Root 权限。
     *
     * @return 具备 Root 权限返回 {@code true}
     */
    public static boolean isRootAvailable() {
        return checkRootSync(null);
    }

    /**
     * 同步检查 Root 权限，并通过监听器回调结果。
     *
     * @param execListener 接收 Root 检测结果的监听器
     * @return 具备 Root 权限返回 {@code true}
     */
    public static boolean isRootAvailable(@NonNull IExecListener execListener) {
        return checkRootSync(execListener);
    }

    /**
     * 异步检查当前设备是否具备 Root 权限。
     * <p>
     * 在独立后台线程中执行检测，结果通过返回的 {@link CompletableFuture} 与监听器的 {@code onRootResult} 回调返回。
     *
     * @param execListener 接收 Root 检测结果的监听器，可为 {@code null}
     * @return 携带检测结果的 {@link CompletableFuture}
     */
    @NonNull
    public static CompletableFuture<Boolean> isRootAvailableAsync(@Nullable IExecListener execListener) {
        return CompletableFuture.supplyAsync(() -> checkRootSync(execListener), ROOT_EXECUTOR);
    }

    /**
     * 通过执行 {@code su -c true} 并检查退出码，同步判断 Root 权限是否可用。
     *
     * @param execListener 接收 Root 检测结果的监听器，可为 {@code null}
     * @return 具备 Root 权限返回 {@code true}
     */
    private static boolean checkRootSync(@Nullable IExecListener execListener) {
        return checkRootSync(sProcessFactory, ROOT_CHECK_TIMEOUT_MS, execListener);
    }

    /**
     * 可注入的 Root 检测实现：进程创建方式与超时时长均可由调用方指定，便于纯 JVM 单测。
     *
     * @param processFactory 进程创建工厂
     * @param timeoutMs      等待 {@code su -c true} 的超时时长（毫秒）
     * @param execListener   接收 Root 检测结果的监听器，可为 {@code null}
     * @return 具备 Root 权限返回 {@code true}
     */
    static boolean checkRootSync(@NonNull ProcessFactory processFactory, long timeoutMs,
                                 @Nullable IExecListener execListener) {
        Process process = null;
        try {
            process = processFactory.start("su -c true");
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                if (execListener != null) {
                    execListener.onRootResult(false, "-1");
                }
                return false;
            }
            int exitCode = process.exitValue();
            if (execListener != null) {
                execListener.onRootResult(exitCode == 0, String.valueOf(exitCode));
            }
            return exitCode == 0;
        } catch (IOException e) {
            AndroidLog.logE(TAG, "Error executing 'su -c true' for root check.", e);
            if (execListener != null) {
                execListener.onRootResult(false, "-1");
            }
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            AndroidLog.logE(TAG, "Root check ('su -c true') interrupted.", e);
            if (execListener != null) {
                execListener.onRootResult(false, "-1");
            }
            return false;
        } finally {
            if (process != null) {
                // 先终止进程再关闭流，避免挂起的子进程阻塞关闭动作；忽略 SIGTERM 时强杀防僵尸/孤儿进程。
                process.destroy();
                if (process.isAlive()) {
                    process.destroyForcibly();
                }
                closeQuietly(process.getInputStream());
                closeQuietly(process.getErrorStream());
            }
        }
    }

    private static void closeQuietly(@Nullable InputStream stream) {
        if (stream == null) return;
        try {
            stream.close();
        } catch (IOException ignored) {
            // 进程已销毁，忽略收尾关闭异常。
        }
    }

    // ----------------------------------------------------------------------------------------------

    @NonNull
    private static ShellSession sessionFor(boolean isRoot) {
        return isRoot ? ROOT_SESSION : NORMAL_SESSION;
    }

    @NonNull
    private static ShellTool toolFor(boolean isRoot) {
        return isRoot ? ROOT_TOOL : NORMAL_TOOL;
    }

    private static void validateShellCommands(@Nullable String[] commands) {
        if (commands == null || commands.length < 2
            || commands[0] == null || commands[0].isEmpty()
            || commands[1] == null || commands[1].isEmpty()) {
            throw new IllegalArgumentException(
                "setShellCommands must provide a non-empty command array of length 2.");
        }
    }

    /**
     * 仅供同包单元测试替换底层进程创建方式；传 {@code null} 恢复默认实现。
     */
    static void setProcessFactoryForTest(@Nullable ProcessFactory processFactory) {
        sProcessFactory = processFactory != null ? processFactory : DEFAULT_PROCESS_FACTORY;
    }
}
