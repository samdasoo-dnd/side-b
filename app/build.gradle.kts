plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// ── 고정 서명 키 ────────────────────────────────────────────────
// GitHub Actions 에서 Secret(ANDROID_KEYSTORE_BASE64)을 디코딩해 ANDROID_KEYSTORE_PATH 로 넘깁니다.
// 같은 키로 계속 서명해야 다음 버전을 지우지 않고 덮어쓰기 설치할 수 있습니다.
val releaseKeystorePath: String? = System.getenv("ANDROID_KEYSTORE_PATH")
val hasReleaseKeystore: Boolean =
    !releaseKeystorePath.isNullOrBlank() && project.file(releaseKeystorePath).exists()

android {
    namespace = "com.donsik.sideb"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.donsik.sideb"
        minSdk = 24
        targetSdk = 34
        versionCode = 5
        versionName = "1.0.4"
        resourceConfigurations += listOf("ko", "en")
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("sidebRelease") {
                storeFile = project.file(releaseKeystorePath!!)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: "sideb"
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
                    ?: System.getenv("ANDROID_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("sidebRelease")
            }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("sidebRelease")
            } else {
                runCatching { signingConfigs.getByName("debug") }.getOrNull()
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipeExtractor 가 java.time 등을 쓰므로 minSdk 24 에서도 돌도록 desugaring
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                // 오프라인 개발 환경에서는 미리 받아 둔 android-all jar 를 쓰고,
                // 없으면(CI 등) Robolectric 이 직접 내려받습니다.
                val roboDeps = file("/workspace/work/robolectric-deps")
                if (roboDeps.exists()) {
                    it.systemProperty("robolectric.offline", "true")
                    it.systemProperty("robolectric.dependency.dir", roboDeps.absolutePath)
                }
                val localTmp = file("/workspace/tmp/rtmp")
                if (localTmp.exists()) it.systemProperty("java.io.tmpdir", localTmp.absolutePath)
            }
        }
    }

    packaging {
        resources.excludes += setOf(
            "META-INF/*.kotlin_module",
            "META-INF/DEPENDENCIES",
            "DebugProbesKt.bin"
        )
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")

    val composeBom = platform("androidx.compose:compose-bom:2024.09.02")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // 미디어 재생 + 안드로이드 오토(미디어 브라우저 트리)
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
    implementation("androidx.media3:media3-datasource:1.4.1")
    implementation("androidx.media3:media3-database:1.4.1")
    implementation("androidx.media3:media3-common:1.4.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // 유튜브 오디오 추출 1순위 — 서명(signatureCipher)·n-param 해독과 클라이언트 폴백을 내장
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // 로컬 영구 저장(좋아요·플레이리스트·최근 재생)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // 앨범 아트(유튜브 썸네일) 로딩
    implementation("io.coil-kt:coil-compose:2.6.0")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.8.1")

    // 화면 렌더링 검증(JVM 에서 Compose 를 실제로 그려 PNG 로 저장)
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.robolectric:robolectric:4.12.2")
    testImplementation("org.robolectric:nativeruntime:4.12.2")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
