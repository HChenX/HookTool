# Kotlin DSL 使用指南

## 引入依赖

```groovy
implementation 'com.github.HChenX.HookTool:hooktool-kt:4.0.0'
compileOnly     'io.github.libxposed:api:102.0.0'
```

`hooktool-kt` 已带上 `hooktool-xposed`、`hooktool-reflect` 与 `hooktool-common`，无需重复声明。

## 入口

| 写法 | 说明 |
|---|---|
| `hook<Target> { ... }` | reified 类型入口，推荐 |
| `hook(Target::class) { ... }` | 传 `KClass` |
| `hook(Target::class.java) { ... }` | 传 `Class` |
| `hook("com.example.Target") { ... }` | 类名（默认 ClassLoader） |
| `hook("com.example.Target", loader) { ... }` | 类名 + ClassLoader |
| `hook(executable) { ... }` | 已持有的 `Method` / `Constructor` |

```kotlin
import com.hchen.hooktool.kt.hook

hook<Target> {
    method("greet", String::class) {
        before { setArg(0, "hooktool") }
        after { AndroidLog.logD("Demo", "返回值: " + result) }
    }
}
```

`hook` 返回 `HookGroup`，可读取安装结果或整体卸载：

```kotlin
val group = hook<Target> { method("greet", String::class) { } }
group.report().missing.forEach { AndroidLog.logW("Demo", "未安装: " + it.target) }
group.unhook()
```

## 声明成员

| 声明 | 说明 |
|---|---|
| `method(name, vararg params)` | 精确参数匹配的方法 |
| `constructor(vararg params)` | 构造函数 |
| `classInitializer { }` | 静态初始化块 |
| `allMethods { }` | 全部已声明方法 |
| `methods(predicate) { }` | 满足条件的方法 |

参数类型可以是 `KClass`、`Class` 或类名字符串：

```kotlin
hook(MyTarget::class.java) {
    method("load", String::class, Int::class) { }
    method("parse", "java.lang.String") { }
}
```

## 成员选项

| 选项 | 作用 |
|---|---|
| `id("name")` | Hook 标识，热重载时用于原子替换 |
| `priority(60)` | 执行优先级，数值越大越先执行，默认 50 |
| `logInstall()` | 安装成功后输出一行日志 |
| `optional()` | 该成员解析失败时静默跳过 |

一行式快捷写法（等价于对应的 `before`）：

| 写法 | 等价 |
|---|---|
| `returnResult(v)` | `before { skipWith(v) }`，原方法与 `after` 均不执行 |
| `doNothing()` | `before { skip() }` |
| `replaceArg(index, v)` | `before { setArg(index, v) }` |

这些快捷写法会覆盖该成员已有的 `before` 代码块。

## 阶段回调

```kotlin
method("sum", Int::class, Int::class) {
    before {
        setArg(0, 41)
    }
    proceed {
        (proceed() as? Int ?: 0) * 2
    }
    after {
        AndroidLog.logD("Demo", "结果: " + result)
    }
    onThrow {
        recoverWith(-1)
        true
    }
}
```

跳过原方法的方式：

| 写法 | 原方法 | `after` |
|---|---|---|
| `before { skip() }` | 不执行 | 不执行 |
| `before { skipWith(v) }` | 不执行 | 不执行 |
| `proceed { v }` | 不执行 | 执行 |

`proceed` 抛出且 `onThrow` 未消费时，`after` 仍会执行（类似 `finally`），随后继续抛出该异常。

## 参数与数据

```kotlin
method("greet", String::class) {
    before {
        val name = argAs<String>(0)
        val safe = argOrNull<String>(1)   // 越界或类型不符返回 null
        data = System.nanoTime()
    }
    after {
        val cost = System.nanoTime() - (data as Long)
        val target = thisAs<MyTarget>()
    }
}
```

`argAs<T>(i)` 在越界时抛 `IndexOutOfBoundsException`；`argOrNull<T>(i)` 在越界或类型不匹配时返回 null。`data` 属于单次调用，重入与并发调用互不影响。可用的读值辅助还有 `arg(i)`、`argCount`、`resultAs<T>()`、`thisAs<T>()`。

## 缺失处理

```kotlin
hook("com.example.Target") {
    onMissing(MissingPolicy.REPORT)
    method("maybeAbsent") { optional() }
}
```

| 策略 | 行为 |
|---|---|
| `STRICT` | 抛出异常，默认 |
| `IGNORE` | 跳过该成员 |
| `REPORT` | 跳过并记录到 `report()` |

单个成员可以用 `optional()` 单独放宽。

## 批量安装

```kotlin
hook(MyTarget::class.java) {
    methods({ method -> method.name.startsWith("on") }) {
        before { AndroidLog.logD("Demo", method.name) }
    }
}
```

## 热更新与 groupId

```kotlin
hook(MyTarget::class.java) {
    groupId("my-target-hooks")
    var count = 0
    method("greet") { before { count++ } }
    onReloading { state -> state["count"] = count }
    onReloaded { state -> count = (state["count"] as? Int) ?: 0 }
}
```

`HookGroup.id` 就是 `groupId` 的值。`groupId` 同时是热重载状态键的前缀（`dsl:<groupId>:`），不同分组互不冲突。显式 `groupId` 若在当前进程内重复会在安装时立即抛出 `IllegalStateException`；不指定时使用由目标类名与排序后的成员签名派生的稳定默认值（形如 `hook:<类名>:<hash>`，与声明顺序无关），同一进程内重复的默认 groupId 会自动追加 `#2` 并告警。`unhook()` 后分配的标识会归还。

热重载状态 key 在 `HookRegistry.saveState`（由 `ModuleEntrance` 调用）中全局合并：不同 Hook 实例写入同名 key 会抛 `IllegalStateException` 并拒绝本次热重载。DSL 状态已按 groupId 隔离；自定义状态键请保持唯一。

## 作用域隔离

所有作用域共用 `@DslMarker`，内层不能隐式调用外层的成员方法：

```kotlin
hook("com.example.Target") {
    method("a") {
        before {
            // method("b") { } 无法编译
        }
    }
}
```

需要在回调中再装一个类级别的 Hook 时，直接调用顶层 `hook` 即可。

## 已知限制

- 方法名没有编译期校验，改名只在运行期暴露。
- 不支持以 `KFunction` 引用声明目标，避免引入 `kotlin-reflect`。
- `suspend` 函数需要显式匹配 `Continuation` 参数，挂起时 `result` 为 `COROUTINE_SUSPENDED`。
