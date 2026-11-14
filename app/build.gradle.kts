import org.gradle.api.GradleException
// 必须走 import：Gradle Kotlin DSL 里 `java` 被 java 扩展占住，写全限定名 java.io.* 会解析失败
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.GZIPOutputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// release 用正式密钥签（2026-10-09 裁定）。密钥库和口令都不入库，口令由构建机自持，
// 放在仓库外的 ~/.gradle/redtv-signing.properties（storeFile/storePassword/keyAlias/keyPassword）。
// 刻意不用 java.util.Properties：它对反斜杠有转义语义，会吃掉口令里的 "\"。
fun readSigningProps(path: File): Map<String, String> =
    path.readLines(Charsets.UTF_8).mapNotNull { line ->
        val sep = line.indexOf('=')
        if (sep <= 0 || line.trim().startsWith("#")) null else line.substring(0, sep).trim() to line.substring(sep + 1)
    }.toMap()

val signingPropsFile = File(System.getProperty("user.home"), ".gradle/redtv-signing.properties")
val signingProps: Map<String, String> = if (signingPropsFile.isFile) {
    val props = readSigningProps(signingPropsFile)
    val missing = listOf("storeFile", "storePassword", "keyAlias", "keyPassword").filter { props[it].isNullOrBlank() }
    require(missing.isEmpty()) { "release 签名配置缺少字段 ${missing}（文件：$signingPropsFile）" }
    props
} else {
    emptyMap()
}
// 缺文件时 debug 构建与测试照常跑，但 release 一旦入图就当场拦下：
// 不回落到 debug 证书，也不产出未签名包（历史事故：未签名包装机报"安装包解析失败"）。
if (signingProps.isEmpty()) {
    gradle.taskGraph.whenReady {
        // 只认真正的 release 打包任务。不能用 `startsWith(assemble|bundle) && endsWith(Release)`：
        // 那会误命中 bundleLibCompileToJarRelease / bundleLibRuntimeToJarRelease 等
        // release 变体中间任务，导致 lintRelease、testReleaseUnitTest 在没有密钥的 CI 上必红。
        val wantsRelease = allTasks.any { it.name == "assembleRelease" || it.name == "bundleRelease" }
        if (wantsRelease) {
            throw GradleException(
                "release 缺少正式签名配置：$signingPropsFile 不存在。" +
                    "签名从 debug 换成正式密钥后，已装机不能覆盖升级，必须先备份片库——不允许静默回落掩盖这件事。"
            )
        }
    }
}

android {
    namespace = "com.redtv.tv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.redtv.tv"
        minSdk = 21
        targetSdk = 34
        versionCode = 83
        versionName = "0.4.79-offline"
        // 交付只带两套 ABI；雷电验证包用 -Pmod1.abix86=true 额外加 x86_64，不进交付件
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
        if ((project.findProperty("mod1.abix86") as String?)?.toBoolean() == true) {
            ndk { abiFilters += "x86_64" }
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // MOD1_ENABLED 随采集器归属 :core:spider（见该模块 build.gradle.kts），app 侧不再重复声明
    }

    if (signingProps.isNotEmpty()) {
        signingConfigs {
            create("release") {
                storeFile = file(signingProps.getValue("storeFile"))
                storePassword = signingProps.getValue("storePassword")
                keyAlias = signingProps.getValue("keyAlias")
                keyPassword = signingProps.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            // 未混淆时 dex 占 24MiB（整包 43MiB 未压缩），大半是没裁掉的库代码
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 正式密钥签（见上方 signingProps）。缺失时上方 taskGraph 守卫会直接失败，
            // 这里留 null 只是"没有 release 任务在跑"的常态（debug 构建 / 单元测试）。
            signingConfig = if (signingProps.isNotEmpty()) signingConfigs.getByName("release") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = libs.versions.composeCompiler.get()
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // JUnit5 的多个 jar 各自带一份 META-INF/LICENSE.md，androidTest 合并 Java 资源时冲突：
        // 2 files found with path 'META-INF/LICENSE.md'（实测会直接让 connectedDebugAndroidTest 起不来）。
        // 测试资源里的许可文本不参与运行，排除后取第一份即可。
        resources.excludes += "/META-INF/LICENSE.md"
        // 同一批 JUnit5 依赖还各带一份 META-INF/LICENSE-notice.md（实测 6 份）
        resources.excludes += "/META-INF/LICENSE-notice.md"
        // opencc4j 的 toSimple 只用 STPhrases/STCharacters（JVM 实测剔除后转换结果一致），这两个高频词典不参与转换
        resources.excludes += "nlp/word_freq_dict.txt"
        resources.excludes += "nlp/chinese_ts_char.txt"
    }
}

dependencies {
    // L4 阶段 A：纯 JVM 公共层（判据/归一/过滤模型/写闸）拆入 :core:common，包名不变；
    // opencc4j 经该模块 api 暴露，SynopsisGate 等直接引用方传递可见
    implementation(project(":core:common"))
    // L4 阶段 B：网络/日志基础层拆入 :core:util，包名不变；OkHttp/coroutines 经其 api 传递可见
    implementation(project(":core:util"))
    // L4 阶段 C：数据层拆入 :core:data，包名不变；Room 经其 api 传递可见（androidTest 直接用实体/DAO）
    implementation(project(":core:data"))
    // L4 阶段 D：采集器拆入 :core:spider，包名不变；WorkManager/ONNX 经其实现依赖传递到运行时
    implementation(project(":core:spider"))

    implementation(platform(libs.androidx.compose.bom))
    // 全项目无 @Preview：ui-tooling-preview 会被打进 release 包，ui-tooling 只在 debug 生效，
    // 两个都是空挂依赖。LocalLifecycleOwner 走 androidx.compose.ui.platform，不靠 lifecycle-runtime-compose。
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.io.coil.kt.coil.compose)

    // 首页「全部影视」目录分页：只取 runtime + compose，不加 room-paging
    // （目录的序/滤/计数由全量 id 列表权威决定，PagingSource 只按窗口回表取卡面，
    //   不需要 PagingSource.Factory / invalidate 那一套，见 docs/superpowers/specs/2026-10-22-home-catalog-paging-design.md §4）
    implementation(libs.androidx.paging.runtime.ktx)
    implementation(libs.androidx.paging.compose)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.ui)

    // Room 已随 :core:data 拆出（runtime/ktx 经其 api 传递可见），app 不再直接声明与处理

    // OkHttp for CMS fetching
    implementation(libs.com.squareup.okhttp3.okhttp)
    implementation(libs.org.jetbrains.kotlinx.kotlinx.serialization.json)

    // WorkManager for scheduled tasks
    implementation(libs.androidx.work.runtime.ktx)

    // opencc4j for traditional-simplified conversion
    implementation(libs.com.github.houbb.opencc4j)

    // ONNX Runtime 随 MOD-1 推理一起归属 :core:spider，app 运行期经该模块传递获得原生库

    // JVM 单元测试（不参与打包，零 APK 体积影响）
    testImplementation(libs.junit.junit)
    testImplementation(libs.io.mockk.mockk)
    testImplementation(libs.org.jetbrains.kotlinx.kotlinx.coroutines.test)
    // 词表连坐核查要直接读预置片库（RedLineWordCollateralTest），Room 在 JVM 侧没有可用驱动
    testImplementation(libs.org.xerial.sqlite.jdbc)

    // Instrumentation 测试（仅 androidTest APK，不影响发布包）：Room 真实 SQL
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.org.jetbrains.kotlinx.kotlinx.coroutines.test)

    // Compose UI 测试（M3）：首页滚动/设置交互离线驱动。
    // androidTest 不继承 implementation 的 BOM，ui-test 版本由 compose-bom 管，需在此补 platform
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.core)
    // UI 测试用真实仓库 + FakeAppNoticer 驱动，不再声明 mockk：
    // 设备端 mockk 需自附加 JVMTI agent，emulator-5554 实测报
    // IOException: Native-bridge agents unsupported: libmockkjvmtiagent.so
    // ui-test-manifest 提供测试用 Activity，仅 debug 生效，不进 release
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

/**
 * 混淆地图与 APK 成对归档。
 *
 * 为何需要：R8 输出的 mapping.txt 只活在 app/build/outputs/mapping/release/ 里，一次 clean
 * （或换机器、或交付包隔几周再查线上堆栈）它就没了——那之后任何崩溃日志只能停在 a.b.c 这一层，
 * 永远还原不回行号。TV 端没有崩溃上报服务，现场唯一证据就是用户报来的那几行栈。
 *
 * 为何不是别的做法：把地图打进 APK（assets）等于随包分发反混淆件——拿到包的人就能还原全部源码，
 * 混淆直接归零，而且它 gzip 后约 2MB，在 35MB 红线里吃掉约 6%。所以只归档在本地交付目录，
 * 与 APK 同处。该目录当前被 .gitignore 的 `release/` 整目录排除，即归档只活在本机磁盘：
 * 要让它进版本管理，需要的是「豁免 `release/mapping/` + 只提交 gzip 件」这一步，属仓库策略，归用户裁。
 *
 * 成对出压缩件：原始 mapping 22,755,500 B，gzip 后 1,819,491 B（实测 12.5×）。
 * retrace 能直接吃 .gz，所以压缩件就是可用的归档件，不是备胎；没它的话 22MB 级的地图进不了任何历史。
 *
 * 归档名必须带 versionCode 与提交指纹。只按 versionName 命名已经真实踩过坑：
 * 11-01 的交付包和 11-05 的修复验证包都叫 0.4.79-offline，后一次构建把前一次的地图顶掉了；
 * 拿顶替后的地图去 retrace 前一个包的崩溃，类名/方法名大致还对、行号是错的
 * （行号与内联布局依赖具体字节码），比没有地图更误导人。
 *
 * 归档不允许静默跳过：没找到 mapping.txt 直接报错，不然“以为归档了”比明知没归档更危险。
 */
val appVersionName = android.defaultConfig.versionName ?: "unknown"
val appVersionCode = android.defaultConfig.versionCode ?: 0

/**
 * 构建指纹。取不到（无 git / 取 git 失败 / 输出空）一律退成 "nogit"：
 * 脚本求值期抛错会把整个 release 构建带挂，宁可用一个可辨的占位名也不要构建不起来。
 */
val buildHash: String = runCatching {
    val proc = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
        .directory(rootProject.file("."))
        .redirectErrorStream(true)
        .start()
    val out = proc.inputStream.bufferedReader().use { it.readText().trim() }
    if (proc.waitFor() == 0) out else ""
}.getOrDefault("").ifEmpty { "nogit" }

/** 归档件基名：versionName + versionCode + 提交指纹，三者同在一版号重复构建时也不会互相顶 */
val mappingArchive = "mapping-$appVersionName-$appVersionCode-$buildHash.txt"

tasks.register<Copy>("archiveMapping") {
    description = "把本次 release 的 R8 mapping.txt 成对归档到 release/mapping/"
    from(layout.buildDirectory.dir("outputs/mapping/release"))
    include("mapping.txt")
    into(rootProject.file("release/mapping"))
    rename("mapping.txt", mappingArchive)
    // 一次 clean 后重跑同一版号也必须重新归档，否则 up-to-date 会把旧地图留着骗人
    outputs.upToDateWhen { false }
    doFirst {
        val src = layout.buildDirectory
            .file("outputs/mapping/release/mapping.txt").get().asFile
        if (!src.isFile) {
            throw GradleException("找不到 $src：release 未产出 mapping.txt，先查 isMinifyEnabled")
        }
    }
    doLast {
        val plain = rootProject.file("release/mapping/$mappingArchive")
        val gz = rootProject.file("release/mapping/$mappingArchive.gz")
        FileInputStream(plain).use { input ->
            FileOutputStream(gz).use { out ->
                GZIPOutputStream(out).use { input.copyTo(it) }
            }
        }
        logger.lifecycle(
            "archiveMapping: ${plain.name} ${plain.length()} B → ${gz.name} ${gz.length()} B"
        )
    }
}

// AGP 8.2 在脚本求值时还没 materialize assembleRelease，直接 tasks.named 会「task not found」；
// matching + configureEach 是延迟接线，只在这个任务真的存在/被创建时生效。
tasks.matching { it.name == "assembleRelease" }.configureEach {
    finalizedBy("archiveMapping")
}
