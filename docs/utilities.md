# 工具库

## 依赖

```groovy
implementation 'com.github.HChenX.HookTool:hooktool-utils:4.0.0'
implementation 'com.github.HChenX.HookTool:hooktool-shell:4.0.0'
implementation 'com.github.HChenX.HookTool:hooktool-res:4.0.0'
```

## Shell

### ShellTool 静态门面

`ShellTool` 是 Shell 的静态门面：实例 API 委托给最近一次 `obtain()` 选中的会话。Root 与普通两种模式的会话彼此独立，可同时存活。

```java
ShellTool shell = ShellTool.obtain(true); // true = Root 模式；false 或 obtain() = 普通模式
ShellResult result = shell.cmd("ls /data").exec();

if (result instanceof ShellResult.Completed completed && completed.isSuccess()) {
    String[] outputs = completed.result().outputs();
} else if (result instanceof ShellResult.Failed failed) {
    ShellFailureReason reason = failed.reason();
}

shell.cmd("echo hello").async().thenAccept(async -> { });
ShellTool.close(); // 同时关闭 Root 与普通两个会话
```

- `ShellTool.setRoot(true)` / `setRoot(false)` 只切换后续 `obtain()` 使用的会话，不关闭另一个会话；再次 `obtain()` 后 `ShellTool` 实例 API 指向新选中的会话。
- `ShellTool.setShellCommands(new String[]{"su", "sh"})` 自定义两种模式的启动命令（长度必须为 2）。
- `ShellTool.isRootAvailable()` / `isRootAvailable(listener)` / `isRootAvailableAsync(listener)` 检测 Root 权限（`su -c true`，超时 5 秒）。
- `exec()` 同步等待最多 10 秒，命令级兜底 15 秒；超时为 `ShellFailureReason.TIMEOUT`。

拼接模式用于分段构造同一条命令（执行一次后自动关闭）：

```java
shell.enableSplicingMode()
    .cmd("if [[ -d /data ]]; then")
    .cmd("  echo exists")
    .cmd("fi")
    .exec();
```

### ShellSession 独立会话

`ShellSession` 是独立的持久化 Shell 会话，自己持有进程与流，可同时创建多个会话（例如一个 Root、一个普通）：

```java
ShellSession root = new ShellSession(command -> Runtime.getRuntime().exec(command));
root.init("su");
ShellResult result = root.cmd("id").exec();
root.close();

ShellSession normal = new ShellSession(command -> Runtime.getRuntime().exec(command));
normal.init("sh");
```

`new ShellSession(ProcessFactory)` 的工厂负责启动进程（默认实现即 `Runtime.getRuntime().exec`）。使用前先 `init("su")` 或 `init("sh")`。`cmd` / `exec` / `async` / `close` / `isActive` / `setExecListener` / `setCommandListener` 与 `ShellTool` 的会话 API 相同。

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
```

规则按 `包名:类型/资源名` 匹配，包名传 `*` 可命中所有应用（如 `*:string/demo_replaced`）。`setResReplacement` 的目标 ID 必须是注入模块资源后能解析到的模块资源。
