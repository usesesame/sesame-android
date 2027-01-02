import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

composeCompiler {
    includeComposeMappingFile.set(false)
}

val releaseSigningProperties = listOf(
    "sesameReleaseStoreFile",
    "sesameReleaseStorePassword",
    "sesameReleaseKeyAlias",
    "sesameReleaseKeyPassword",
)
val releaseSigningConfigured = releaseSigningProperties.all {
    providers.gradleProperty(it).isPresent
}
val sesameApiBaseUrl = providers.gradleProperty("sesameApiBaseUrl")
    .orElse("https://api.usesesame.app")
val pcLinkTest = providers.gradleProperty("sesamePcLinkTest").orNull == "true"
val sesameCapabilityPublicKey = providers.gradleProperty("sesameCapabilityPublicKey")
    .orElse("4Jkz31HhLZSXBOtHxk4fWtJzlOr6p_67jtb2ZU3SV6I")

android {
    namespace = "app.usesesame.android"
    compileSdk = 37
    buildToolsVersion = "36.1.0"
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "app.usesesame.passwords"
        minSdk = 30
        targetSdk = 36
        versionCode = 4
        versionName = "0.3.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "sesameApiBaseUrl", "\"${sesameApiBaseUrl.get()}\"")
        buildConfigField("String", "sesameCapabilityPublicKey", "\"${sesameCapabilityPublicKey.get()}\"")
        buildConfigField("boolean", "pcLinkOffered", "false")

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = file(providers.gradleProperty("sesameReleaseStoreFile").get())
                storePassword = providers.gradleProperty("sesameReleaseStorePassword").get()
                keyAlias = providers.gradleProperty("sesameReleaseKeyAlias").get()
                keyPassword = providers.gradleProperty("sesameReleaseKeyPassword").get()
            }
        }
    }

    buildTypes {
        debug {
            when {
                pcLinkTest -> {
                    applicationIdSuffix = ".pclinkvalidation"
                    buildConfigField("boolean", "pcLinkOffered", "true")
                }
                providers.gradleProperty("sesameIsolatedTest").orNull == "true" ->
                    applicationIdSuffix = ".journey"
            }
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        lintConfig = file("lint.xml")
    }

    sourceSets {
        getByName("main") {
            jniLibs.directories.add("build/generated/rustJniLibs")
            kotlin.directories.add("build/generated/uniffi/kotlin")
        }
    }
}

val buildRust = tasks.register<Exec>("buildRust") {
    val repoRoot = rootProject.layout.projectDirectory
    workingDir = repoRoot.asFile
    commandLine(repoRoot.file("scripts/build-rust.sh").asFile.absolutePath)
    inputs.files(
        repoRoot.dir("rust").asFileTree.matching { exclude("target/**") },
        repoRoot.file("rust-toolchain.toml"),
        repoRoot.dir("scripts").asFileTree,
    )
    outputs.dir(layout.buildDirectory.dir("generated/rustJniLibs"))
    outputs.dir(layout.buildDirectory.dir("generated/uniffi/kotlin"))
}

tasks.named("preBuild") {
    dependsOn(buildRust)
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.autofill)
    implementation("${libs.jna.get()}@aar")

    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.tooling.preview)

    testImplementation(libs.junit)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.ext.junit)
    androidTestImplementation(libs.uiautomator)
}
