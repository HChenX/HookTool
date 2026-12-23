# 模块与依赖

HookTool 按能力划分为多个组件库：可以整组引入，也可以只引入需要的部分。

## 组件

| 组件 | 语言 | 依赖 | 用途 |
|---|---|---|---|
| `hooktool-reflect` | Java | — | 反射查找与调用，纯 JVM |
| `hooktool-common` | Java | — | 配置、日志、宿主环境接口 |
| `hooktool-xposed` | Java | common、reflect | Hook 引擎与模块入口 |
| `hooktool-res` | Java | xposed、reflect、common | 资源注入与运行时替换 |
| `hooktool-shell` | Java | common | Shell 会话与命令 |
| `hooktool-utils` | Java | reflect、common | 设备、包、配置、界面工具 |
| `hooktool-kt` | Kotlin | xposed、reflect | Kotlin Hook DSL |
| `hooktool-bom` | — | — | 版本对齐 |

## 依赖方向

箭头指向被依赖方。

```
hooktool-kt ──> hooktool-xposed ──> hooktool-common
      │                └────────> hooktool-reflect
      └─> hooktool-reflect

hooktool-res   ──> hooktool-xposed、hooktool-reflect、hooktool-common
hooktool-shell ──> hooktool-common
hooktool-utils ──> hooktool-reflect、hooktool-common
```

- `hooktool-kt` 以 `api` 暴露 `hooktool-xposed` 与 `hooktool-reflect`。
- `hooktool-xposed` 以 `api` 暴露 `hooktool-common`，并在内部以 `implementation` 使用 `hooktool-reflect`。
- `hooktool-kt` 不带 `hooktool-res`、`hooktool-shell`、`hooktool-utils`，需要时另行引入。
- 只有 `hooktool-kt` 依赖 `kotlin-stdlib`；其余模块的 POM 与 Gradle module metadata 由 `verifyNoKotlinMetadata` 门禁保证不含 Kotlin 依赖。
- `hooktool-reflect` 的运行期依赖不得包含 Android 或 libxposed（`verifyNoFrameworkDeps`）。
- `io.github.libxposed:api` 由使用方以 `compileOnly` 声明，运行期由框架提供。

## 按场景选择

| 场景 | 依赖 |
|---|---|
| 编写完整 Xposed 模块（Java） | `hooktool-xposed` + `hooktool-reflect` |
| 编写 Kotlin 模块 | `hooktool-kt` |
| 只做反射调用 | `hooktool-reflect` |
| 只执行 Shell 命令 | `hooktool-shell` |
| 只读取设备或包信息 | `hooktool-utils` |
| 只做资源替换 | `hooktool-res` |

## 坐标

```groovy
implementation 'com.github.HChenX.HookTool:hooktool-xposed:4.0.0'
implementation 'com.github.HChenX.HookTool:hooktool-kt:4.0.0'
compileOnly     'io.github.libxposed:api:102.0.0'

// 或统一版本
implementation platform('com.github.HChenX.HookTool:hooktool-bom:4.0.0')
```

每个组件同时发布 `-sources.jar`，在 IDE 中可直接查看源码。
