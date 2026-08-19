import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.chaquopy)
}

val buildNative = (project.findProperty("maxmath.buildNative") as String?) != "false"
val configuredBuildPython = providers.environmentVariable("MAXMATH_BUILD_PYTHON")

android {
    namespace = "com.paruh.maxmath.engine"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    if (buildNative) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
            }
        }
    }

    buildTypes {
        debug {
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
        }
        release {
            isMinifyEnabled = false
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        // The containing app intentionally supports only its complete arm64 runtime.
        disable += "ChromeOsAbiSupport"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// 绘图底层：嵌入式 CPython（Chaquopy）+ Matplotlib（Agg 后端），
// 替代 Maxima draw/gnuplot 链路。版本固定为 Chaquopy wheel 仓库中
// cp310/arm64 对应的预编译版本；buildPython 自动匹配本机 python3.10。
chaquopy {
    defaultConfig {
        version = "3.10"
        configuredBuildPython.orNull
            ?.takeIf { it.isNotBlank() }
            ?.let { buildPython(it) }
        pip {
            install("matplotlib==3.6.0")
            install("numpy==1.23.3")
            install("contourpy==1.0.5")
            install("kiwisolver==1.4.5")
            install("pillow==9.2.0")
        }
    }
}

dependencies {
    implementation(project(":parser"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
