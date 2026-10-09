# WorkManager 把 Worker 的类名当字符串存进自己的库，CollectWorkerFactory 也按这个字符串分派。
# 覆盖升级时上一版排进来的工单还躺在库里（回填续批用的就是 KEEP），类名一旦被混淆就对不上，
# 工厂返回 null 后 WorkManager 退回默认反射工厂，结果只是定时采集静默不再跑。
-keep class com.redtv.tv.core.spider.CollectWorker { <init>(...); }
-keep class com.redtv.tv.core.spider.BackfillWorker { <init>(...); }

# opencc4j 靠 ClassLoader 读 data/dictionary 下的词典、再用 houbb 自家反射工具装配实例，
# 这里保留最小必要的反射入口，避免把整个第三方库全部锁死。
-keep class com.github.houbb.opencc4j.** { *; }
-keep class com.github.houbb.heaven.** { *; }

# houbb-heaven 在 Android 上没有直接使用的 JMX/bean 相关代码，保留时要尽量收敛，避免误伤。
-dontwarn com.huaban.analysis.jieba.JiebaSegmenter
-dontwarn java.beans.IntrospectionException
-dontwarn java.beans.PropertyDescriptor
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
-dontwarn sun.misc.BASE64Decoder
-dontwarn sun.misc.BASE64Encoder
-dontwarn sun.reflect.generics.reflectiveObjects.WildcardTypeImpl
