plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

val is_fdroid_build = project.hasProperty("fdroid") ||
    gradle.startParameter.taskNames.any { it.contains("fdroid", ignoreCase = true) }

val release_store_password: String? = System.getenv("KEYSTORE_PASSWORD")
val release_key_password: String? = System.getenv("KEY_PASSWORD")
val release_signing_requested = System.getenv("ASTER_UNSIGNED") != "1" && !is_fdroid_build
val release_tasks_requested = gradle.startParameter.taskNames.any { it.contains("release", ignoreCase = true) }
if (release_signing_requested && release_tasks_requested) {
    if (release_store_password == null) error("KEYSTORE_PASSWORD env var is required for release signing")
    if (release_key_password == null) error("KEY_PASSWORD env var is required for release signing")
}
val wants_release_signing = release_signing_requested && release_store_password != null && release_key_password != null

if (!is_fdroid_build) {
    apply(plugin = "androidx.baselineprofile")
}

android {
    namespace = "org.astermail.android"
    compileSdk = 37

    flavorDimensions += "distribution"

    productFlavors {
        create("full") {
            dimension = "distribution"
            buildConfigField("boolean", "SPECIAL_OFFER", "true")
            buildConfigField("boolean", "ENFORCE_VAULT_OPEN_FLOOR", "true")
            buildConfigField("boolean", "REFUSE_UNGENERATED_RECOVERY_BACKUP", "false")
            buildConfigField("boolean", "REFUSE_SHORT_RECOVERY_CODES", "false")
            buildConfigField("boolean", "ENFORCE_REMEMBERED_HANDSHAKE_FLOOR", "true")
            buildConfigField("boolean", "ENFORCE_MINIMUM_HANDSHAKE_VERSION", "false")
            buildConfigField("long", "MINIMUM_HANDSHAKE_SINCE_MS", "0L")
            buildConfigField("boolean", "MOVE_ARCHIVED_CODE_WRAPS", "false")
            buildConfigField("boolean", "FOLD_VAULT_HISTORY", "false")
        }
        create("fdroid") {
            dimension = "distribution"
            buildConfigField("boolean", "SPECIAL_OFFER", "false")
            buildConfigField("boolean", "ENFORCE_VAULT_OPEN_FLOOR", "true")
            buildConfigField("boolean", "REFUSE_UNGENERATED_RECOVERY_BACKUP", "false")
            buildConfigField("boolean", "REFUSE_SHORT_RECOVERY_CODES", "false")
            buildConfigField("boolean", "ENFORCE_REMEMBERED_HANDSHAKE_FLOOR", "true")
            buildConfigField("boolean", "ENFORCE_MINIMUM_HANDSHAKE_VERSION", "false")
            buildConfigField("long", "MINIMUM_HANDSHAKE_SINCE_MS", "0L")
            buildConfigField("boolean", "MOVE_ARCHIVED_CODE_WRAPS", "false")
            buildConfigField("boolean", "FOLD_VAULT_HISTORY", "false")
        }
    }

    defaultConfig {
        applicationId = "org.astermail.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 260
        versionName = "1.0.56"

        testInstrumentationRunner = "org.astermail.android.StrictMainThreadRunner"
        vectorDrawables { useSupportLibrary = true }
        resValue("string", "contact_sync_account_type", "org.astermail.android.contacts")

        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    signingConfigs {
        create("release") {
            if (wants_release_signing) {
                storeFile = file("${rootProject.projectDir}/keystore/aster-mail-upload-v3.jks")
                storePassword = release_store_password
                keyAlias = "aster-mail"
                keyPassword = release_key_password
            }
        }
    }

    buildTypes {
        debug {
            isDebuggable = System.getenv("ASTER_DEBUGGABLE") == "1"
            applicationIdSuffix = ".debug"
            resValue("string", "contact_sync_account_type", "org.astermail.android.debug.contacts")
        }
        release {
            isDebuggable = false
            isJniDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            if (wants_release_signing) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            vcsInfo { include = false }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }


    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        resources.excludes += "META-INF/versions/**/OSGI-INF/MANIFEST.MF"
        resources.excludes += "/META-INF/LICENSE.md"
        resources.excludes += "/META-INF/LICENSE-notice.md"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = project.hasProperty("screenshots")
        val unit_test_excludes = providers.gradleProperty("unit_test_excludes").orNull
            ?.let { rootProject.file(it).readLines().filter(String::isNotBlank) }
            .orEmpty()
        unitTests.all { test ->
            test.maxHeapSize = "2g"
            test.exclude(unit_test_excludes)
            if (!project.hasProperty("screenshots")) test.exclude("**/screenshots/**")
        }
    }

    androidResources {
        localeFilters += listOf(
            "en", "es", "fr", "de", "it", "pt", "pt-rBR", "nl", "pl",
            "tr", "ru", "zh-rCN", "ja", "ko", "ar", "hi",
        )
    }

    bundle {
        language {
            enableSplit = false
        }
    }
}

androidComponents {
    onVariants(selector().withFlavor("distribution" to "fdroid")) { variant ->
        val variant_name = variant.name.replaceFirstChar { it.uppercase() }
        val art_profile_tasks = setOf(
            "merge${variant_name}ArtProfile",
            "expand${variant_name}ArtProfileWildcards",
            "compile${variant_name}ArtProfile",
        )
        tasks.matching { it.name in art_profile_tasks }.configureEach { enabled = false }
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose_stability.conf"))
    if (project.hasProperty("composeReports")) {
        reportsDestination.set(layout.buildDirectory.dir("compose_reports"))
        metricsDestination.set(layout.buildDirectory.dir("compose_metrics"))
    }
}

configurations.all {
    resolutionStrategy {
        force("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}")
    }
}

dependencies {
    implementation(project(":core-crypto"))
    implementation(project(":core-api"))
    implementation(project(":core-design"))
    implementation(project(":core-storage"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.tabler.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.hilt.android)
    implementation(libs.hilt.navigation.compose)
    ksp(libs.hilt.compiler)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)
    implementation(libs.coil.svg)
    implementation(libs.androidx.webkit)
    implementation(libs.zxing.core)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation("net.zetetic:sqlcipher-android:4.22.0")
    implementation("androidx.sqlite:sqlite:2.4.0")

    implementation(libs.work.runtime.ktx)

    implementation(libs.unifiedpush.connector) {
        exclude(group = "com.google.crypto.tink", module = "tink")
    }

    implementation(libs.bouncycastle.provider)
    implementation(libs.bouncycastle.pgp)
    implementation(libs.jsoup)
    "fullImplementation"(platform(libs.firebase.bom))
    "fullImplementation"(libs.firebase.messaging)
    "fullImplementation"(libs.kotlinx.coroutines.play.services)
    "fullImplementation"(libs.unifiedpush.efcmd)
    "fullImplementation"("com.google.android.play:review-ktx:2.0.2")
    "fullImplementation"("com.android.billingclient:billing:9.2.1")
    "fullImplementation"(libs.play.integrity)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.credentials)
    "fullImplementation"(libs.androidx.credentials.play.services.auth)
    implementation(libs.yubikit.android) {
        exclude(group = "com.squareup.moshi")
    }
    implementation(libs.yubikit.fido) {
        exclude(group = "com.squareup.moshi")
    }
    implementation(libs.androidx.profileinstaller)

    if (!is_fdroid_build) {
        "baselineProfile"(project(":baselineprofile"))
    }

    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.json)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(platform(libs.compose.bom))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.18.1")
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.security.crypto)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.mockk.android)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation(libs.okhttp.mockwebserver)
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    "androidTestFullImplementation"("com.google.android.play:review:2.0.2")
    "androidTestFullImplementation"("androidx.test:core-ktx:1.7.0")
}

if (!is_fdroid_build) {
    apply(plugin = "com.google.gms.google-services")
}
