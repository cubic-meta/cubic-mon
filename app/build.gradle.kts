import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Release signing template: drop a git-ignored `keystore.properties` into the project root with
// storeFile, storePassword, keyAlias and keyPassword. Without it the release build stays
// unsigned. Debug builds always use the default debug keystore: a debuggable APK signed with
// the release key could replace a user's install and expose its data through `run-as`. The
// keystore itself never belongs in the repo.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "de.cubicmeta.mon"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "de.cubicmeta.mon"
        minSdk = 26
        targetSdk = 37
        versionCode = 6
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystoreProperties.isNotEmpty()) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            optimization {
                enable = true
            }
            // Signed when keystore.properties is present, unsigned otherwise (CI default).
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Pin the Kotlin JVM target to the same Java 17 as compileOptions. AGP 9's built-in Kotlin
    // registers the `kotlin` extension without applying the `org.jetbrains.kotlin.android`
    // plugin id, so configure the extension in afterEvaluate (runs after all plugins applied).
    plugins.withId("com.android.application") {
        afterEvaluate {
            extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension>("kotlin") {
                compilerOptions {
                    jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
                }
            }
        }
    }
    buildFeatures {
        compose = true
    }
    // AGP otherwise embeds the dependency list in the APK's signing block, encrypted with a
    // Google key. Nobody else can read it, and F-Droid rejects APKs that carry it.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    sourceSets {
        // MigrationTestHelper reads the exported schema JSONs from the merged assets of the
        // variant the unit tests run on. Debug only, so a release APK never ships them.
        getByName("debug") { assets.directories.add("$projectDir/schemas") }
    }
    testOptions {
        unitTests {
            // Robolectric needs the app resources (strings, colors) for the notification tests.
            isIncludeAndroidResources = true
            all {
                // Robolectric on JDK 17+ needs these opens (https://robolectric.org/getting-started/).
                it.jvmArgs(
                    "--add-opens=java.base/java.lang=ALL-UNNAMED",
                    "--add-opens=java.base/java.util=ALL-UNNAMED",
                    "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
                    "--add-opens=java.base/java.text=ALL-UNNAMED",
                    "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
                )
                // Robolectric downloads its android-all image at runtime, past Gradle's repositories,
                // from Maven Central by default, which rate-limits build machines that share an address (HTTP 429).
                // It takes Google's mirror of Maven Central instead.
                it.systemProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven-central.storage-download.googleapis.com/maven2",
                )
            }
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.vico.compose.m3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.robolectric)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
