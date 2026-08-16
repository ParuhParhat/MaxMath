import java.io.FileInputStream
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        load(FileInputStream(keystorePropertiesFile))
    }
}

android {
    namespace = "com.paruh.maxmath"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.paruh.maxmath"
        minSdk = 26
        targetSdk = 36
        versionCode = 21
        versionName = "2.0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        signingConfigs {
            create("release") {
                if (keystorePropertiesFile.exists()) {
                    storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                    storePassword = keystoreProperties.getProperty("storePassword")
                    keyAlias = keystoreProperties.getProperty("keyAlias")
                    keyPassword = keystoreProperties.getProperty("keyPassword")
                }
            }
        }
        debug {
            ndk {
                // Maxima/ECL 与锁定的 Termux Octave 运行时均只打包 arm64。
                abiFilters += listOf("arm64-v8a")
            }
        }
        release {
            isMinifyEnabled = false
            signingConfig = if (keystorePropertiesFile.exists()) {
                signingConfigs.getByName("release")
            } else {
                null
            }
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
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
    buildFeatures {
        compose = true
    }
    androidResources {
        // Octave uses hidden .oct-config files as runtime metadata. AGP's default
        // asset ignore list contains ".*", which silently removes them from the APK.
        // Keep the other standard VCS/editor filters, but package required dotfiles.
        ignoreAssetsPattern =
            "!.svn:!.git:!.ds_store:!*.scc:!.directory:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~"
    }
    bundle {
        // The app switches between bundled Chinese and English resources itself.
        // Language splits would remove the non-device locale from an installed AAB.
        language {
            enableSplit = false
        }
    }
    lint {
        // Octave/Maxima ship an arm64-only native runtime by product decision.
        disable += "ChromeOsAbiSupport"
        // AAPT only exposes this adaptive icon from its v26-qualified directory.
        disable += "ObsoleteSdkInt"
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // 引擎可执行文件（maxima、libecl.so）放在 jniLibs 里，必须解压到
        // nativeLibraryDir 才能被 execve（Android 10+ 禁止从 filesDir 执行）。
        jniLibs {
            useLegacyPackaging = true
            // OctaveInstaller verifies the packaged native payload against the
            // runtime manifest. Stripping prebuilt Termux ELF files would change
            // their size/hash after the manifest was generated and reject every
            // install as corrupt.
            keepDebugSymbols += "**/*.so"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":parser"))
    implementation(project(":engine"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.jlatexmath.android)
    implementation(libs.jlatexmath.android.font.greek)
    implementation(libs.org.json)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)

    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockito.core)
}

tasks.withType<Test>().configureEach {
    if (name.endsWith("ReleaseUnitTest")) {
        // Compose UI 测试依赖 debugImplementation 的 ui-test-manifest（其中声明了
        // exported 测试 Activity），release 变体不应打包该测试组件；
        // UI 行为与变体无关，debug 变体已覆盖。
        //
        // 约定：所有用 createComposeRule 的测试都以 StateTest 结尾。原先只排除
        // *ScreenStateTest，组件级的 *SectionStateTest 会漏网并在 release 变体炸掉。
        exclude("**/*StateTest.class")
    }
}
