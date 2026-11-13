import org.gradle.api.plugins.JavaPluginExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

// 离线缓存里没有 org.jetbrains.kotlin.jvm 的 plugin marker，plugins 块的 kotlin("jvm")
// 别名解析不到；改由根 build.gradle.kts 的 buildscript classpath（已缓存的
// kotlin-gradle-plugin 1.9.22 本体）提供插件 jar，这里按 id 应用，不引任何新版本。
apply(plugin = "org.jetbrains.kotlin.jvm")

configure<KotlinJvmProjectExtension> {
    sourceSets {
        named("main") {
            // 只编这几个纯 Kotlin 文件：其余 app 源文件带 Android 依赖，编进 JVM 必炸。
            // include 列表对 srcDir 全局生效，所以训练器自己的包也要列上。
            // 将来新增任何非 com/redtv/tv/trainer 包的 main 源，都必须同步加进下面白名单：
            // 否则 main 会静默跳过该文件、未过滤的 test 源集却报未解析引用，把排查指向错文件。
            kotlin.srcDir("../../app/src/main/java")
            // L4 阶段 A：core.common 拆到 :core:common 后包目录结构原样保留，
            // include 模式相对各 srcDir 求值，下面的 com/redtv/tv/core/common/… 条目不用改
            kotlin.srcDir("../../core/common/src/main/kotlin")
            // L4 阶段 D：BertTokenizer/Mod1Model 随采集器拆到 :core:spider，包目录结构原样保留，
            // 下面的 com/redtv/tv/core/spider/… 白名单条目不用改
            kotlin.srcDir("../../core/spider/src/main/java")
            kotlin.include(
                "com/redtv/tv/core/common/VideoNormalizer.kt",
                "com/redtv/tv/core/common/FilterFeatures.kt",
                "com/redtv/tv/core/common/FilterModel.kt",
                "com/redtv/tv/core/common/Mod1Text.kt",
                "com/redtv/tv/core/spider/BertTokenizer.kt",
                "com/redtv/tv/core/spider/Mod1Model.kt",
                "com/redtv/tv/core/common/FilterRouter.kt",
                "com/redtv/tv/core/common/Mod1Scorer.kt",
                "com/redtv/tv/trainer/**"
            )
        }
    }
}

dependencies {
    // apply(plugin = …) 路线不生成 kotlin/jvm 的类型访问器，依赖只能用这种字符串形式声明；
    // 若改回 implementation(...) 简写会在配置期报未解析引用，别动。
    "implementation"("com.github.houbb:opencc4j:1.8.0")
    "implementation"("org.xerial:sqlite-jdbc:3.41.2.2")
    // 桌面版 ONNX Runtime：复核窗口在电脑上跑的是与盒子同一份 model_int8.onnx
    "implementation"("com.microsoft.onnxruntime:onnxruntime:1.20.0")
    "testImplementation"("junit:junit:4.13.2")
}

// kotlin jvm 插件默认往 kotlinCompilerPluginClasspath* 挂 kotlin-scripting-compiler-embeddable
// （.kts 脚本支持残影）；离线仓库没有它的解析元数据，且本模块全是普通 .kt，不需要脚本编译。
// 解析前摘掉这条依赖，不引新版本、不下载任何文件。
configurations.matching { it.name.startsWith("kotlinCompilerPluginClasspath") }.configureEach {
    withDependencies {
        removeAll { d ->
            d.group == "org.jetbrains.kotlin" && d.name.startsWith("kotlin-scripting")
        }
    }
}

// 插件经 apply(plugin=…) 挂载时 KTS 不生成类型访问器；且实测在 tasks.register 的
// Action 里做 the<…>() 查找会解析到错误的作用域（只见 ExtraPropertiesExtension），
// 所以在脚本顶层显式按类型取扩展，闭包只引用算好的 FileCollection。
val mainRuntimeClasspath: FileCollection =
    project.extensions.getByType(JavaPluginExtension::class.java)
        .sourceSets.getByName("main").runtimeClasspath

tasks.withType<Test>().configureEach {
    // 教材路径全部按仓库根算：与 train 任务同一口径
    workingDir = rootDir
}

tasks.register("train", JavaExec::class.java) {
    group = "redtv"
    description = "重训 MOD-1 本地过滤模型（显式动作，绝不静默跑）"
    mainClass.set("com.redtv.tv.trainer.TrainMainKt")
    classpath = mainRuntimeClasspath
    // 所有数据路径都按仓库根算：app/src/... 与 docs/...
    workingDir = rootDir
    // 显式把子 JVM 的默认字符集钉成 UTF-8，不再依赖 daemon 隐式继承：T5 由本进程写出随包
    // filter_model.txt、app 侧按 UTF-8 读，锁死写出的文件字节为 UTF-8。
    // （Gradle 的 defaultCharacterEncoding("UTF-8")/… = "UTF-8" 对 JavaExec 不落地，实测子进程
    // 命令行不会出现对应参数；中文 Windows 控制台的 GBK 只是 Gradle 启动层再编码的显示假象，
    // 字符内容仍是正确 UTF-8，非本任务可控、亦非数据损坏。）
    jvmArgs("-Dfile.encoding=UTF-8")
}

tasks.register("scoreLibrary", JavaExec::class.java) {
    group = "redtv"
    description = "把随包模型整库打一遍分，出「不保留」清单交人工复审（只读库，不改片库/阈值/模型）"
    mainClass.set("com.redtv.tv.trainer.ScoreLibraryKt")
    classpath = mainRuntimeClasspath
    workingDir = rootDir
    jvmArgs("-Dfile.encoding=UTF-8")
    doFirst {
        val db = project.findProperty("db")
            ?: throw GradleException("用法：-Pdb=<设备导出的 redtv-*.db> -Pout=<输出目录> [-Pthreshold=0.25]")
        val out = project.findProperty("out")
            ?: throw GradleException("缺 -Pout <输出目录>")
        args = mutableListOf("--db", db.toString(), "--out", out.toString()).apply {
            project.findProperty("threshold")?.let { addAll(listOf("--threshold", it.toString())) }
        }
    }
}

tasks.register("review", JavaExec::class.java) {
    group = "redtv"
    description = "MOD-1 人工裁决窗口：强制重拉设备库，本机 8777 上逐条裁决并当场双路清退"
    mainClass.set("com.redtv.tv.trainer.ReviewMainKt")
    classpath = mainRuntimeClasspath
    workingDir = rootDir
    jvmArgs("-Dfile.encoding=UTF-8")
}
