# ============ R8 keep 规则（v1.2.21 起启用 minify）============

# ---- 序列化 ----
# kotlinx.serialization 自带 consumer 规则（META-INF/com.android.tools/r8/kotlinx-serialization-r8.pro），
# 不再整包 keep 运行时，交给 R8 裁剪未用分支并混淆，显著减小 dex。
-keepattributes *Annotation*
# kotlinx.serialization 生成的 serializer 伴侣对象通过反射查找
-keepclassmembers class com.clearcam.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.clearcam.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ---- QHVC / GodSee SDK（JNI + Class.forName 反射，native .so 按名字回调）----
# 整包保留：native 层 RegisterNatives / GetMethodID 按名字查找，混淆即断
-keep class com.qihoo.** { *; }
-keep class net.qihoo.** { *; }

# ---- WebView 注入 / 前端桥 ----
-keepclassmembers class com.clearcam.app.** {
    @android.webkit.JavascriptInterface <methods>;
}

# ---- Compose / 协程由官方 consumer 规则处理，无需手动 keep ----

# ---- 全局压缩优化 ----
# 允许改写访问修饰符，并把混淆后的类统一收拢到短包名下，压缩 dex 字符串表
-allowaccessmodification
-repackageclasses 'p'
