# release 开启 R8（isMinifyEnabled / isShrinkResources 在 app/build.gradle.kts 的 release 块里）。
# 没开 minify 时这个文件不起作用；开了之后这就是"哪些东西不许裁"的清单。

-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

# androidx.security:security-crypto 用的 Tink 引用了 google errorprone 的**编译期注解**，
# 运行时不存在这些类。规则来自 AGP 生成的 app/build/outputs/mapping/release/missing_rules.txt。
-dontwarn com.google.errorprone.annotations.**

# kotlinx.serialization：@Serializable 的 serializer 靠伴生对象与反射名查找，被裁掉就会运行时炸。
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keep class <1>$$serializer { *; }

# Tink（EncryptedSharedPreferences 背后）只用到 AeadConfig / DeterministicAeadConfig
# 静态注册的 AesGcm + AesSiv：R8 的可达性分析会沿调用链保留这些类，不需要整包 keep。
# protobuf 反射所需的 GeneratedMessageLite 子类 <fields> 由 tink-android AAR 自带的
# META-INF/proguard/protobuf.pro 保留（合并后的规则见 mapping/release/configuration.txt）。
# 整包 -keep 会把 jwt / signature / hybrid / mac / prf / streamingaead 等用不到的算法族、
# 430 个生成的 proto 消息和 360 个 shaded protobuf 类全部钉在 dex 里，纯浪费体积。
# 若运行时报 KeyManager 注册 / protobuf 反射失败，按异常里的类名补精确 keep，不要退回整包。
-dontwarn com.google.crypto.tink.**
