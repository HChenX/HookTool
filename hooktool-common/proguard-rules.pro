# androidx.annotation 为 compileOnly 依赖，使用方的运行期不存在这些注解类。
# 注：LogExpand.getTag() 仅依赖类名（无需 SourceFile/LineNumberTable），
# 不再强制向消费方传递全局行号属性；若消费方启用了 LogExpandPaths，请按需在自身混淆规则中保留对应包名。
-dontwarn androidx.annotation.**
