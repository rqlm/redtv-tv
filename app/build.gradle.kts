plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp") version "1.9.22-1.0.17"
}

android {
    namespace = "com.redtv.tv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.redtv.tv"
        minSdk = 21
        targetSdk = 34
        versionCode = 68
        versionName = "0.4.64-offline"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
            // 未签名的 release 包安装器会报"安装包解析失败"。
            // 用本机 debug 证书：与已装机的 0.4.4 同一签名，覆盖升级即可，
            // 不必卸载——卸载会清掉设备端唯一的片库。
            signingConfig = signingConfigs.getByName("debug")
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
