# WorkManager 把 Worker 的类名当字符串存进自己的库，CollectWorkerFactory 也按这个字符串分派。
# 覆盖升级时上一版排进来的工单还躺在库里（回填续批用的就是 KEEP），类名一旦被混淆就对不上，
# 工厂返回 null 后 WorkManager 退回默认反射工厂，结果只是定时采集静默不再跑。
-keep class com.redtv.tv.core.spider.CollectWorker { <init>(...); }
-keep class com.redtv.tv.core.spider.BackfillWorker { <init>(...); }

# opencc4j 靠 ClassLoader 读 data/dictionary 下的词典、再用 houbb 自家反射工具装配实例，
# 库里没有 consumer 规则。被裁掉的后果不报错，只是 toSimple 原样返回繁体——
# 剧名归一化跟着失效，dedupKey 对不上，同一部剧的繁简两版会当两部收进来。
-keep class com.github.houbb.** { *; }

# houbb-heaven 是个 JVM 通用工具库，opencc4j 只用到它的繁简转换那一小块，
# 但库里别处引用了 Android 上根本不存在的 JVM 类（java.beans 内省、JMX、sun.misc 的 base64、
# 结巴分词的可选实现）。这些路径在 TV 端一次都不会走到，R8 只是因为解析不到就报错。
-dontwarn com.huaban.analysis.jieba.JiebaSegmenter
-dontwarn java.beans.IntrospectionException
-dontwarn java.beans.PropertyDescriptor
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
-dontwarn sun.misc.BASE64Decoder
-dontwarn sun.misc.BASE64Encoder
-dontwarn sun.reflect.generics.reflectiveObjects.WildcardTypeImpl

# ONNX Runtime 通过 JNI 反查这几个类/方法，R8 裁掉就是运行时 UnsatisfiedLinkError
-keep class ai.onnxruntime.** { *; }
-keepclassmembers class ai.onnxruntime.** { *; }
