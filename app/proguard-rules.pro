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

# 线上堆栈的可还原性：AGP 默认用的是 proguard-android-optimize.txt，实测（8.2.2 第 24-30 行）
# 它的 -keepattributes 清单里【没有】SourceFile 与 LineNumberTable。
# 不显式补上，R8 就只能给到合并后的假行号：v0.4.79 的 mapping 里 147,766 个条目的原始行号是 0、
# 只有 73 个有真行号，retrace 能还原类名方法名与内联链，但指不到源码那一行。
# TV 端没有崩溃上报服务，现场唯一证据就是用户报来的那几行栈，行号必须有。
# 代价是 dex 里的行号表，实测增量见 release/mapping/ 旁的构建记录；相对 35MB 红线可忽略。
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# release 的日志卫生：v/d/i 三个级别里躺着 13 处片名打印（LibraryDedupMigration 的《××》并入《××》、
# CollectorService 与 TargetBackfillService 的入库/拒收、DetailViewModel 的详情读取），
# 随包出厂意味着任何人抓一次 logcat 就得到一份片单。
# 只剥 v/d/i：w/e 是异常路径的留痕，本轮 ANR 取证也靠它。
#
# 注意：本规则按被调方法签名生效，无法给单个调用点开豁免。设备轮「版本×机型×轮次×落地数」
# 的验收锚点（HomeFocus / HomePerf / PlayStart / 阶段耗时 / 片库体检）原本全在 d 与 i 里，
# 会被一起摘掉——所以它们已改走 com.redtv.tv.core.util.PerfLog（Log.println，不在下面清单里）。
# 新加验收读数必须走 PerfLog，直接用 Log.d / Log.i 的会在 release 里静默消失。
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
