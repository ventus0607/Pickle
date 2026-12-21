plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.saebit.viewer"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.saebit.viewer"
        minSdk = 24
        targetSdk = 36
        versionCode = 20
        versionName = "2.3.0"
        // v2.1.0: ML Kit OCR 네이티브 라이브러리(ABI당 11MB)를 실제 휴대폰용 ARM 두 개만 넣는다
        // (x86/x86_64 에뮬레이터용은 빼서 APK·AAB 크기를 줄인다)
        ndk {
            abiFilters.clear()
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    // 서명키 고정 (설치 오류 방지)
    // 예전 빌드는 실행 환경의 HOME이 달라지면서 debug.keystore가 새로 생겨 서명이 바뀌었고,
    // 그 결과 폰에 이미 설치된 앱 위로 덮어쓰기 설치가 거부되었다(INSTALL_FAILED_UPDATE_INCOMPATIBLE).
    // 앞으로는 저장소에 커밋하지 않는 keystore/saebit-viewer.jks(폰에 설치된 v1.0~v1.3과 같은 키)로만 서명한다.
    // 키스토어 파일이 없는 곳(GitHub Actions 등)에서는 기본 debug 서명으로 빌드된다.
    signingConfigs {
        val fixedKeystore = rootProject.file("keystore/saebit-viewer.jks")
        if (fixedKeystore.exists()) {
            create("fixed") {
                storeFile = fixedKeystore
                storePassword = System.getenv("SAEBIT_KEYSTORE_PASSWORD") ?: "android"
                keyAlias = System.getenv("SAEBIT_KEY_ALIAS") ?: "androiddebugkey"
                keyPassword = System.getenv("SAEBIT_KEY_PASSWORD") ?: "android"
            }
        }
        // Play Store 업로드 전용 릴리스 키 (CN=Saebit Consulting).
        // 기존 고정 키는 Android 디버그 인증서(CN=Android Debug)라 Play Console이 업로드를 거부한다.
        // -PplayUpload 로 빌드할 때만 사용하며, 직접 배포하는 APK는 계속 fixed 키(덮어쓰기 호환)로 서명한다.
        val playUploadKeystore = rootProject.file("keystore/saebit-viewer-play-upload.jks")
        if (playUploadKeystore.exists()) {
            create("playUpload") {
                storeFile = playUploadKeystore
                storePassword = System.getenv("SAEBIT_PLAY_UPLOAD_KEYSTORE") ?: ""
                keyAlias = System.getenv("SAEBIT_PLAY_KEY_ALIAS") ?: "saebit-upload"
                keyPassword = System.getenv("SAEBIT_PLAY_UPLOAD_KEYSTORE") ?: ""
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.findByName("fixed") ?: signingConfigs.getByName("debug")
        }
        release {
            signingConfig = if (project.hasProperty("playUpload")) {
                signingConfigs.getByName("playUpload")
            } else {
                signingConfigs.findByName("fixed")
            }
            // v2.3.0: DEX 난독화(R8) 0% 경고(2027-02 기한) 해소 — 코드 축소·리소스 축소를 켠다.
            // 리플렉션·JNI 클래스(HWP/HWPX 파서, PDFBox, ML Kit OCR, Play Billing 등)는
            // app/proguard-rules.pro 의 keep 규칙으로 보호한다.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    // PDFBox-Android (PDF text layout/search tests) reads its glyph list / cmap resources from
    // Android assets at runtime. Host JVM unit tests have no AssetManager, so PDFBox falls
    // back to the classpath: expose the merged PDFBox assets to the unit-test runtime.
    sourceSets {
        getByName("test") {
            resources.srcDirs(
                "src/test/resources",
                layout.buildDirectory.dir("intermediates/assets/debug/mergeDebugAssets").get().asFile
            )
        }
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/*.SF",
                "META-INF/*.DSA",
                "META-INF/*.RSA",
                // hwplib이 함께 가져오는 BouncyCastle의 PQC 시험용 벡터(4MB) — 앱에서 쓰지 않음
                "org/bouncycastle/**"
            )
        }
    }
}

// Host JVM unit tests need the merged PDFBox-Android assets (glyph list / cmap) on their
// classpath; make sure asset merging happens before the unit-test resources are processed.
tasks.matching { it.name == "processDebugUnitTestJavaRes" || it.name == "testDebugUnitTest" }.configureEach {
    dependsOn("mergeDebugAssets")
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    // v1.8: 앱 안 사진 선택 격자
    implementation("androidx.recyclerview:recyclerview:1.1.0")
    // PDF link annotation parsing (PDFBox-Android, Apache 2.0)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // HWP 5.0 (.hwp, OLE2 binary) reader - hwplib bundles a relocated Apache POI (Apache 2.0)
    implementation("kr.dogfoot:hwplib:1.1.11")
    // v2.1.0: 사진·스캔 글자 추출(OCR) — 한국어 모델이 앱에 포함된(bundled) ML Kit Text Recognition
    // (오프라인에서도 동작, 모델을 따로 내려받지 않음. ML Kit Terms of Service)
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")
    // v2.3.0: 새빛 뷰어 Pro — Google Play Billing Library v8 (일회성 평생 이용권 · 월간 구독)
    // Play Console이 7.x 번들을 오류로 막고 8.0.0 이상을 요구한다(2026-12 검증: "최신 수익 창출 기능을 사용하려면 8.0.0 버전 이상").
    // billing-ktx 8.0.0 AAR은 Kotlin 2.1 메타데이터로 컴파일돼 Kotlin 1.9.24 툴체인에서 읽지 못하므로,
    // Kotlin 확장이 필요 없는 이 앱은 같은 Play Billing v8의 Java 아티팩트(billing:8.0.0)를 직접 쓴다.
    implementation("com.android.billingclient:billing:8.0.0")

    testImplementation("junit:junit:4.13.2")
}
