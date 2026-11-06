import org.gradle.api.GradleException
// 必须走 import：Gradle Kotlin DSL 里 `java` 被 java 扩展占住，写全限定名 java.io.* 会解析失败
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.GZIPOutputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp") version "1.9.22-1.0.17"
}

// exportSchema = true 要有落盘目录才出得来 JSON。app/schemas/ 随源码入库：
// 它是将来写 Migration 时的对账依据（改一次表结构就得有一份新旧 schema 可比）。
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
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
        val wantsRelease = allTasks.any {
            (it.name.startsWith("assemble") || it.name.startsWith("bundle")) && it.name.endsWith("Release")
        }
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
        val mod1Onnx = (project.findProperty("mod1.onnx") as String?)?.toBoolean() ?: true
        buildConfigField("boolean", "MOD1_ENABLED", mod1Onnx.toString())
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
        kotlinCompilerExtensionVersion = "1.5.8"
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // opencc4j 的 toSimple 只用 STPhrases/STCharacters（JVM 实测剔除后转换结果一致），这两个高频词典不参与转换
        resources.excludes += "nlp/word_freq_dict.txt"
        resources.excludes += "nlp/chinese_ts_char.txt"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.02.00")
    implementation(composeBom)
    // 全项目无 @Preview：ui-tooling-preview 会被打进 release 包，ui-tooling 只在 debug 生效，
    // 两个都是空挂依赖。LocalLifecycleOwner 走 androidx.compose.ui.platform，不靠 lifecycle-runtime-compose。
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.navigation:navigation-compose:2.7.7")

    implementation("io.coil-kt:coil-compose:2.4.0")

    // 首页「全部影视」目录分页：只取 runtime + compose，不加 room-paging
    // （目录的序/滤/计数由全量 id 列表权威决定，PagingSource 只按窗口回表取卡面，
    //   不需要 PagingSource.Factory / invalidate 那一套，见 docs/superpowers/specs/2026-10-22-home-catalog-paging-design.md §4）
    implementation("androidx.paging:paging-runtime-ktx:3.2.1")
    implementation("androidx.paging:paging-compose:3.2.1")

    implementation("androidx.media3:media3-exoplayer:1.2.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.2.1")
    implementation("androidx.media3:media3-ui:1.2.1")

    // Room database
    val roomVersion = "2.6.1"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // OkHttp for CMS fetching
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.2")

    // WorkManager for scheduled tasks
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // opencc4j for traditional-simplified conversion
    implementation("com.github.houbb:opencc4j:1.8.0")

    // ONNX Runtime：full 包（mobile 包 op 集不确定，省的体积不值得），1.20.0 起 minSdk 21 可用
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")

    // JVM 单元测试（不参与打包，零 APK 体积影响）
    testImplementation("junit:junit:4.13.2")
    testImplementation("io.mockk:mockk:1.13.13")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    // 词表连坐核查要直接读预置片库（RedLineWordCollateralTest），Room 在 JVM 侧没有可用驱动
    testImplementation("org.xerial:sqlite-jdbc:3.41.2.2")

    // Instrumentation 测试（仅 androidTest APK，不影响发布包）：Room 真实 SQL
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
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
