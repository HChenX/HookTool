# 工具库

## 依赖

```groovy
implementation 'com.github.HChenX.HookTool:hooktool-utils:4.0.0'
implementation 'com.github.HChenX.HookTool:hooktool-shell:4.0.0'
implementation 'com.github.HChenX.HookTool:hooktool-res:4.0.0'
```

## Shell

### ShellTool 门面

`ShellTool` 维护 Root 与普通两个独立会话，两者可同时存活。`obtain(true)` / `obtain(false)` 分别返回固定绑定到 Root / 普通会话的句柄，多线程并发调用互不干扰。

```java
ShellTool shell = ShellTool.obtain(true); // true = Root 模式；false 或 obtain() = 普通模式
ShellResult result = shell.exec("ls /data"); // 无共享状态，推荐并发场景使用

if (result instanceof ShellResult.Completed completed && completed.isSuccess()) {
    String[] outputs = completed.result().outputs();
} else if (result instanceof ShellResult.Failed failed) {
    ShellFailureReason reason = failed.reason();
}

shell.async("echo hello").thenAccept(async -> { });
ShellTool.close(); // 同时关闭 Root 与普通两个会话
```

- 除 `exec(cmd)` / `async(cmd)` 外，也支持链式写法 `shell.cmd("ls /data").exec()`（待执行命令按线程隔离）。
- `ShellTool.setRoot(true)` / `setRoot(false)` 仅切换无参 `obtain()` 的默认模式，不影响已获取的句柄与另一模式的会话。
- `ShellTool.setShellCommands(new String[]{"su", "sh"})` 自定义两种模式的启动命令（长度必须为 2）。
- `ShellTool.isRootAvailable()` / `isRootAvailable(listener)` / `isRootAvailableAsync(listener)` 检测 Root 权限（`su -c true`，超时 5 秒）；多线程查询各自模式会话存活可用 `ShellTool.isActive(boolean)` 或句柄的 `isSessionActive()`。
- `exec` 同步等待最多 10 秒，命令级兜底 15 秒，超时返回 `ShellFailureReason.TIMEOUT` 并立即终止已阻塞的会话进程（后续重新 `obtain()` 或 `init(...)` 即可恢复）；单条命令单流默认最多缓存 `10_000` 行，超出后继续排空管道但不追加缓存，防止 OOM；支持无尾换行输出（如 `printf`）。

拼接模式用于分段构造同一条命令（按线程隔离，执行一次后自动关闭）：

```java
shell.enableSplicingMode()
    .cmd("if [[ -d /data ]]; then")
    .cmd("  echo exists")
    .cmd("fi")
    .exec();
```

### ShellSession 独立会话

`ShellSession` 是独立的持久化 Shell 会话，自己持有进程与流，可同时创建多个会话：

```java
ShellSession root = new ShellSession(command -> new ProcessBuilder(command.split("\\s+")).start());
root.init("su");
ShellResult result = root.exec("id");
root.close();

ShellSession normal = new ShellSession(command -> new ProcessBuilder(command.split("\\s+")).start());
normal.init("sh");
```

`new ShellSession(ProcessFactory)` 的工厂负责启动进程（`ShellTool` 默认基于 `ProcessBuilder` 启动）。使用前先 `init("su")` 或 `init("sh")`。`exec` / `async` / `cmd` / `close` / `isActive` / `setExecListener` / `setCommandListener` 与 `ShellTool` 对应。

`ShellResult` 是 sealed 接口：`Completed(CommandResult)` 与 `Failed(ShellFailureReason)`。`CommandResult` 提供 `command()`、`exitCode()`、`outputs()`、`errors()`、`isSuccess()`。`ShellFailureReason` 有 `NOT_CONFIGURED`、`INTERCEPTED`、`TIMEOUT`、`INTERRUPTED`、`IO_ERROR`。

命令内容若包含 `exit` 会终止持久化会话，之后需要重新 `obtain()` 或 `init(...)`。

## 设备与系统属性

```java
DeviceTool.getDeviceFingerprint();
DeviceTool.isXiaomi();
DeviceTool.getHyperOSVersion();
DeviceTool.getRomVersion("ro.mi.os.version.name");

SystemPropTool.getProp("ro.build.version.sdk", 0);
SystemPropTool.setProp("debug.mock", "1");
```

`RangeMode` 用于版本区间判断：

```java
DeviceTool.isAndroidVersion(34, RangeMode.GE);
```

## 包信息

```java
PackageTool.isInstalled(context, packageName);
PackageTool.getVersionName(context, packageName);
PackageTool.isSystem(context, packageName);

AppData[] apps = PackageTool.getAppData(context,
    pm -> pm.getInstalledApplications(0));
```

`AppData` 暴露 `packageName`、`label`、`icon`、`versionName` 等字段。

## 配置

```java
// 宿主进程内读取远程配置
SharedPreferences remote = PrefsTool.prefs();

// 应用进程内使用本地配置
SharedPreferences local = PrefsTool.prefs(context);
```

不传名称时依次取 `HookConfig.getPrefsName()`、模块包名；也可显式传入名称。

## 界面与位图

```java
UiTool.dp2px(context, 16);
UiTool.getScreenWidth(context);
UiTool.isDarkMode(context);

Bitmap bitmap = BitmapTool.drawableToBitmap(drawable);
Bitmap rounded = BitmapTool.getRoundedCornerBitmap(bitmap, 12f);
byte[] bytes = BitmapTool.bitmapToBytes(bitmap);
```

## 资源替换

注入前必须在模块的 `build.gradle` 中指定资源包 ID 前缀，否则注入失败（两个参数要一起写）：

```groovy
android {
    androidResources.additionalParameters("--allow-reserved-package-id", "--package-id", "0x64")
}
```

```java
ResInject.injectModuleRes();

// 直接返回指定对象
ResInject.setObjectReplacement(packageName, "string", "demo_replaced", "替换文本");
// 按屏幕密度换算尺寸
ResInject.setDensityReplacement(packageName, "dimen", "demo_dimen", 2.0f);
// 重定向到模块内的资源
ResInject.setResReplacement(packageName, "drawable", "demo_icon", R.drawable.module_icon);

// 移除单条规则、清空规则或完全卸载资源替换 Hook
ResInject.removeReplacement(packageName, "string", "demo_replaced");
ResInject.clearReplacements();
ResInject.unhook();
```

规则按 `包名:类型/资源名` 匹配，包名传 `*` 可命中所有应用（如 `*:string/demo_replaced`）。`setResReplacement` 的目标 ID 必须是注入模块资源后能解析到的模块资源。内部按 `Resources` 实例弱引用隔离维护 `resId` 热路径查找缓存与负缓存，规则增删或清空时自动失效；`ResInject.unhook()` 会一并卸载资源注入与替换 Hook，再次启用需重新调用 `injectModuleRes()`。
