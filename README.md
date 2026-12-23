<div align="center">
<h1>HookTool</h1>

![stars](https://img.shields.io/github/stars/HChenX/HookTool?style=flat)
![Github repo size](https://img.shields.io/github/repo-size/HChenX/HookTool)
[![GitHub release (latest by date)](https://img.shields.io/github/v/release/HChenX/HookTool)](https://github.com/HChenX/HookTool/releases)
[![GitHub Release Date](https://img.shields.io/github/release-date/HChenX/HookTool)](https://github.com/HChenX/HookTool/releases)
![last commit](https://img.shields.io/github/last-commit/HChenX/HookTool?style=flat)
![language](https://img.shields.io/badge/language-java%20%2F%20kotlin-purple)

</div>

## 定位

面向 Android Xposed 模块开发的 Hook 工具库：反射、Hook 引擎、资源注入、Shell 与设备工具，按需引入。

## 组件表

| 组件 | 语言 | 依赖 | 用途 |
|---|---|---|---|
| `hooktool-reflect` | Java | 无 | 反射查找与调用（纯 JVM） |
| `hooktool-common` | Java | 无 | 配置、日志、宿主环境接口 |
| `hooktool-xposed` | Java | common、reflect | Hook 引擎与模块入口 |
| `hooktool-res` | Java | xposed、reflect、common | 资源注入与运行时替换 |
| `hooktool-shell` | Java | common | Shell 会话与命令 |
| `hooktool-utils` | Java | reflect、common | 设备、界面、包信息、配置工具 |
| `hooktool-kt` | Kotlin | xposed、reflect | Kotlin Hook DSL |
| `hooktool-bom` | — | — | 版本对齐 |

只有 `hooktool-kt` 携带 `kotlin-stdlib`；其余 6 个库的发布元数据由构建门禁保证不含 Kotlin 依赖。`hooktool-reflect` 不依赖 Android 或 libxposed。

## 引入依赖

```groovy
// settings.gradle
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = 'https://jitpack.io' }
        maven { url = 'https://api.xposed.info/' }
    }
}

// build.gradle
dependencies {
    implementation platform('com.github.HChenX.HookTool:hooktool-bom:4.0.0') // 统一版本

    implementation 'com.github.HChenX.HookTool:hooktool-xposed:4.0.0'   // Hook 引擎 + 模块入口（自动带入 common）
    implementation 'com.github.HChenX.HookTool:hooktool-reflect:4.0.0'  // 直接使用 Reflect 时必加
    // implementation 'com.github.HChenX.HookTool:hooktool-kt:4.0.0'    // Kotlin 用户改用 DSL（已带 xposed、reflect）

    compileOnly 'io.github.libxposed:api:102.0.0'                      // 运行期由框架提供
}
```

使用 BOM 后，各组件可以省略版本号。其他按需组件（`hooktool-res`、`hooktool-shell`、`hooktool-utils`）的坐标见 [模块与依赖](docs/modules.md)。

## Java 一行式与完整示例

### 一行式

```java
import static com.hchen.hooktool.hook.Hook.hookMethod;

hookMethod(Target.class, "check", Context.class, int.class, Hook.returnResult(true));
hookMethod("com.example.Target", "check", Context.class, int.class, Hook.returnResult(true)); // 类名写法，使用默认 ClassLoader
```

### 完整示例

```java
import android.content.Context;

import androidx.annotation.NonNull;

import com.hchen.hooktool.config.HookConfig;
import com.hchen.hooktool.entry.ModuleEntrance;
import com.hchen.hooktool.hook.AbsHook;
import com.hchen.hooktool.hook.Hook;
import com.hchen.hooktool.log.AndroidLog;

public final class MyModule extends ModuleEntrance {
    @Override
    public void loadConfig() {
        HookConfig.setLogTag("MyModule");
        HookConfig.setLogLevel(HookConfig.LOG_D);
    }

    @Override
    public void handlePackageReady(@NonNull PackageReadyParam param) {
        Hook.hookMethod("com.example.Target", "check", Context.class, int.class,
            new AbsHook() {
                @Override
                public void before() {
                    setArg(1, 100);
                }

                @Override
                public void after() {
                    AndroidLog.logD("MyModule", "check -> " + getResult());
                }
            });

        Hook.hookMethod("com.example.Target", "isReady", Hook.returnResult(true));
    }
}
```

## Kotlin DSL 一行式与完整示例

### 一行式

```kotlin
import com.hchen.hooktool.kt.hook

hook<Target> { method("check", Context::class, Int::class) { returnResult(true) } }
```

### 完整示例

```kotlin
import android.content.Context

import com.hchen.hooktool.kt.MissingPolicy
import com.hchen.hooktool.kt.hook
import com.hchen.hooktool.kt.resultAs
import com.hchen.hooktool.kt.thisAs
import com.hchen.hooktool.log.AndroidLog

fun install() {
    val group = hook<Target> {
        onMissing(MissingPolicy.REPORT)

        method("check", Context::class, Int::class) {
            before { setArg(1, 100) }
            after { result = resultAs<Boolean>()?.not() }
        }

        method("secret") { returnResult("hooked") }

        constructor(Context::class) {
            after { thisAs<Target>()?.init() }
        }
    }

    group.report().missing.forEach { AndroidLog.logW("MyModule", "缺失: " + it.target) }
}
```

## 构建校验

要求 JDK 21（compileSdk 37、minSdk 30）。

```bash
./gradlew build                                  # 全量构建 + 单元测试 + 门禁
./gradlew :hooktool-reflect:test                 # 反射内核单测
./gradlew :hooktool-xposed:testDebugUnitTest     # Hook 状态机单测
./gradlew :hooktool-kt:testDebugUnitTest         # DSL 单测
./gradlew :app-java:assembleDebug                # 纯 Java 消费方
```

`check` 附带三条门禁：`verifyNoKotlinSources`（非 `-kt` 模块不得出现 `.kt` 文件）、`verifyNoFrameworkDeps`（`hooktool-reflect` 的运行期依赖不得包含 Android 或 libxposed）、`verifyNoKotlinMetadata`（非 `-kt` 模块的 POM 与 Gradle module metadata 不得包含 Kotlin 依赖）。

## 文档导航

- [模块与依赖](docs/modules.md)
- [Java 使用指南](docs/java-usage.md)
- [Kotlin DSL 使用指南](docs/kotlin-dsl.md)
- [工具库](docs/utilities.md)
- [3.x → 4.x 迁移指引](docs/migration-3x-to-4x.md)
