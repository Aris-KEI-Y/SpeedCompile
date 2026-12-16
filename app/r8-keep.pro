# R8 收缩配置（收缩 + 优化 + 混淆全开）
# 混淆后的崩溃栈需要用 build\r8_*\mapping.txt 配合 retrace 还原
-dontwarn **

-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*

# 应用自身（入口 + 全部业务代码，体量很小，整体保留最稳）
-keep class com.watch.speedcompile.** { *; }

# Shizuku（Manifest Provider + AIDL + 反射调用）
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep interface moe.shizuku.** { *; }

# Kotlin 运行时元数据（协程/反射/空安全依赖它）
-keep class kotlin.Metadata { *; }
-keep class kotlin.jvm.internal.** { *; }
-dontwarn kotlin.**

# 协程：Main dispatcher 由 META-INF/services 里的类名反射加载，类名不能混淆
-keep class kotlinx.coroutines.android.AndroidDispatcherFactory { *; }
-keep class kotlinx.coroutines.android.AndroidExceptionPreHandler { *; }
-keep class kotlinx.coroutines.internal.MainDispatcherFactory { *; }
-keepnames class kotlinx.coroutines.android.**
-dontwarn kotlinx.coroutines.**

# Compose 运行时：保留 @Composable 方法与其合成 lambda 的签名
-keepclassmembers class ** {
    @androidx.compose.runtime.Composable <methods>;
}
-keep class androidx.compose.runtime.** { *; }

# core-ktx：ViewKt 里全是 inline 扩展，静态分析看起来"没人用"，
# 但 Compose 的 AndroidComposeView 在 View 分离时仍会真实调用它（Dialog 关闭就走到这里）
-keep class androidx.core.view.** { *; }
-keep class androidx.core.content.** { *; }
-keep class androidx.core.widget.** { *; }
-dontwarn androidx.core.**
