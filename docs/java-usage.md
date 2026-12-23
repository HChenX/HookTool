# Java 使用指南

## 依赖

```groovy
implementation 'com.github.HChenX.HookTool:hooktool-xposed:4.0.0'
implementation 'com.github.HChenX.HookTool:hooktool-reflect:4.0.0'
compileOnly     'io.github.libxposed:api:102.0.0'
```

`hooktool-xposed` 已带入 `hooktool-common`，可直接使用 `HookConfig` 与 `AndroidLog`。

## 模块入口 ModuleEntrance

继承 `ModuleEntrance`：`loadConfig()` 做全局配置，`handlePackageReady()` 安装 Hook。

```java
public final class MyEntrance extends ModuleEntrance {
    @Override
    public void loadConfig() {
        HookConfig.setLogTag("MyModule");
        HookConfig.setLogLevel(HookConfig.LOG_D);
        HookConfig.setPrefsName("my_module_prefs");
    }

    @Override
    public void handlePackageReady(@NonNull PackageReadyParam param) {
        MyHooks.install();
    }
}
```

`ModuleEntrance` 负责转发框架回调并维护默认 ClassLoader。框架可能对同一包重复触发回调，安装逻辑需要自行保证幂等。`skipPackages()` 按包名独立过滤，多包共享同一进程时可通过 `getPackageClassLoader(packageName)` 按包名获取对应 ClassLoader（热重载后亦会自动恢复），避免后续包覆盖主包默认 ClassLoader。仅在子类覆写 `handleApplicationCreated` 时才会挂接 `Application.attach` 钩子。

可覆写的回调：`handleModuleLoaded`、`handlePackageLoaded`、`handlePackageReady`、`handleApplicationCreated`、`handleSystemServerStarting`、`handleHotReloading`、`handleHotReloadingFailed`、`handleHotReloaded`。

## 业务分包 AbsModule

`AbsModule` 按类组织业务：

```java
public class MyHooks extends AbsModule {
    @Override
    protected void onPackageReady(@NonNull XposedModuleInterface.PackageReadyParam param) {
        install();
    }

    @Override
    protected void onHotReloaded(@NonNull XposedModuleInterface.HotReloadedParam param) {
        install();
    }
}
```

`AbsModule` 不接收框架回调：需在入口里创建实例并显式转发，否则 `onPackageReady` 永远不会执行。

```java
private final MyHooks myHooks = new MyHooks();

@Override
public void handlePackageReady(@NonNull PackageReadyParam param) {
    myHooks.handlePackageReady(param);
}

@Override
public Map<String, Object> handleHotReloading(@Nullable Bundle extras) {
    return myHooks.handleHotReloading(extras);
}

@Override
public void handleHotReloaded(@NonNull HotReloadedParam param, @NonNull ClassLoader classLoader) {
    myHooks.handleHotReloaded(param);
}
```

## HookConfig

`HookConfig` 通过静态 setter 设置全局配置：`setLogTag` / `setLogLevel`（`LOG_OFF` / `LOG_E` / `LOG_W` / `LOG_I` / `LOG_D`）/ `setPrefsName` / `setLogExpandPaths` / `setLogExpandIgnoreClassNames` / `setHookSuccessLogEnabled`。

集合配置保存的是不可变快照：setter 会复制传入的集合，getter 直接返回那个不可变集合（`Set`）。不要修改返回值，要改就再次调用 setter。

```java
HookConfig.setLogExpandPaths(Set.of("com.example.hook"));
Set<String> paths = HookConfig.getLogExpandPaths(); // 不可变快照
```

## 安装 Hook

`Hook` 是按名称安装 Hook 的门面：`hookMethod`、`hookConstructor` 等的可变参数最后一项固定为 `AbsHook` 实例。

```java
import static com.hchen.hooktool.hook.Hook.hookMethod;

// 按 Class 安装
hookMethod(Target.class, "greet", String.class, new AbsHook() {
    @Override
    public void before() { setArg(0, "hooktool"); }

    @Override
    public void after() { AndroidLog.logD("Demo", "返回值: " + getResult()); }
});

// 按类名安装：使用默认 ClassLoader
hookMethod("com.example.Target", "check", Context.class, int.class, hook);

// 按类名安装：显式 ClassLoader
hookMethod("com.example.Target", loader, "check", Context.class, int.class, hook);

hookConstructor(Target.class, String.class, new AbsHook() { });
hookClassInitializer(Target.class, new AbsHook() { });
hookAllMethod(Target.class, "describe", new AbsHook() { });
```

不带 `ClassLoader` 的类名重载以默认 ClassLoader 解析类名（`ReflectEnv`，`ModuleEntrance` 会自动设置）；带 `ClassLoader` 的类名重载直接使用你传入的 ClassLoader。

**重载二义性**：`hookMethod(String className, String methodName, Object...)` 与 `hookMethod(String className, ClassLoader classLoader, String methodName, Object...)` 并存。第二参直接传 `null` 时两个重载都适用，会编译报错；要传空 ClassLoader 请先声明 `ClassLoader loader = null;` 再传，或写 `(ClassLoader) null`，只想用默认 ClassLoader 时不写这一参。

`...IfExists` 系列（`hookMethodIfExists`、`hookConstructorIfExists`、`hookAllMethodIfExists`、`hookAllConstructorIfExists`、`hookClassInitializerIfExists`）在目标不存在时返回 `null`（数组版返回空数组），其余写法相同。已持有 `Method` 或 `Constructor` 时用 `Hook.hook(executable, hook)` 直接安装。

常用工厂：

```java
Hook.returnResult(100);   // 跳过原方法并返回指定值（不执行 after）
Hook.doNothing();         // 跳过原方法并返回 null
Hook.setArg(0, "value");  // 替换指定参数
```

## Hook 生命周期

| 阶段 | 说明 |
|---|---|
| `before()` | 原方法执行前：改参数、设置返回值 |
| `proceed(chain)` | 原方法调用点；默认调用原方法，可自定义调用参数或直接返回 |
| `after()` | 原方法返回后：读/改返回值 |
| `onThrow(stage, e)` | 任一阶段抛异常时回调；返回 `true` 表示异常已消费 |

容易踩坑的语义：

| 写法 | 原方法 | `after` |
|---|---|---|
| `before()` 中 `setResult(v)` | 不执行 | 不执行 |
| 覆写 `proceed(chain)` 直接返回 v | 不执行 | 执行 |
| `proceed(chain)` 抛异常、`onThrow` 未消费 | — | 执行（类似 `finally`），随后重新抛出该异常 |

`onThrow` 返回 `true` 时不抛异常，继续进入 `after()`。`before()` 抛异常且未被消费时不会进入 `after()`。

`getArgs()` 返回的是副本，改它不影响原方法；要改参数用 `setArg(index, value)` 或 `setArgs(...)`。`getResult()` 返回当前结果，`setResult(v)` 才能改。跨阶段数据用 `getFrameData()` / `setFrameData(...)`（按单次调用隔离）。

## 链式调用 ChainTool

```java
ChainTool.buildChain(Target.class)
    .findMethod("getSecret")
    .returnResult("hooked");

ChainTool.buildChain(Target.class)
    .findConstructor(String.class)
    .hook(myHook);
```

`findMethod` / `findAllMethod` / `findConstructor` / `findAllConstructor` / `withExecutable` 选择目标，`hook` / `returnResult` / `doNothing` / `setArg` / `onThrow(Function<Throwable, Boolean>)` / `ignoreThrow` 配置动作。一条链只使用一次（`hook()` 后链数据被清空）。`onThrow` 返回 `true` 视为已处理；`ignoreThrow()` 静默忽略查找失败。

## 调用器与去优化 HookInterop

```java
XposedInterface.Invoker<?, Method> invoker = HookInterop.getMethodInvoker(Target.class, "greet", String.class);
Object value = invoker.invoke(target, "world");

HookInterop.deoptimize(method);
HookInterop.deoptimizeMethod(Target.class, "greet", String.class);
```

`HookInterop` 还提供 `getConstructorInvoker`、`deoptimizeAllMethod`、`deoptimizeConstructor`、`deoptimizeAllConstructor` 等。

## 默认类加载器

`ModuleEntrance` 会在 `onPackageLoaded` / `onPackageReady` / `onSystemServerStarting` 及热重载完成后调用 `ReflectEnv.setDefaultClassLoader(...)`，所以模块内可直接用 `Reflect.findClass("...")`、`Hook.hookMethod("类名", ...)` 等省略 ClassLoader 的写法。

在框架外使用 `hooktool-reflect` 时请先 `ReflectEnv.setDefaultClassLoader(loader)`；未设置时依次回落到线程上下文 ClassLoader、系统 ClassLoader。

## 反射 Reflect

```java
Class<?> clazz = Reflect.findClass("com.example.Target");
Method method = Reflect.findMethodExact(clazz, "greet", String.class);
Object value = Reflect.callMethod(target, "greet", "world");
Reflect.setObjectField(target, "secret", "changed");
```

类名重载接收 `String className, ClassLoader classLoader`（`classLoader` 可为 `null`，表示默认 ClassLoader）：

```java
Method method = Reflect.findMethodExact("com.example.Target", loader, "greet", String.class);
Field field = Reflect.findField("com.example.Target", loader, "secret");
Object instance = Reflect.newInstance("com.example.Target", loader, 1, 2);
Object created = Reflect.callStaticMethod("com.example.Target", loader, "create", "arg");
```

已持有 `Method`、`Constructor` 或 `Field` 时直接传入：

```java
Reflect.callMethod(method, target, "world");
Reflect.callStaticMethod(staticMethod, 1, 2);
Object instance = Reflect.newInstance(constructor, 1, 2);
Object secret = Reflect.getObjectField(field, target);
Reflect.setObjectField(field, target, "changed");
```

类名重载并非全覆盖：`findMethodBestMatch`、`findMethodByArgs`、`findConstructorByArgs` 等要先 `Reflect.findClass(...)` 得到 `Class` 再调用。查找失败抛出 `ReflectException`（`kind()` 区分原因）；不抛异常的写法用 `Reflect.lookupMethod(...)` / `lookupClass(...)` 等 `lookup*`，返回 `Lookup<T>`（`get()`、`getOrNull()`、`error()`）。附加字段（`setAdditionalInstanceField` / `getAdditionalInstanceField`）基于对象身份（`==`）弱引用存储，不受宿主对象可变 `equals`/`hashCode` 影响。

## 热重载

`ModuleEntrance` 会在热重载前收集各 `AbsHook` 通过 `onHotReloading(Bundle, Map)` 写入的状态，并在新代码中通过 `onHotReloaded(Object, Map)` 回发。不同 Hook 实例写入同名 key 会导致 `HookRegistry.saveState` 抛出 `IllegalStateException`（`ModuleEntrance` 将拒绝本次热重载）：请为 key 加前缀；Kotlin DSL 用 `groupId` 自动隔离。
