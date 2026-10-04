import java.net.URI
import java.util.Properties

fun validateApiBaseUrl(value: String): String {
    val uri = runCatching { URI(value) }.getOrNull()
    require(
        uri != null &&
            uri.scheme in setOf("http", "https") &&
            !uri.host.isNullOrBlank() &&
            uri.userInfo == null &&
            uri.rawQuery == null &&
            uri.rawFragment == null &&
            value.endsWith("/")
    ) {
        "apiBaseUrl must be an absolute http(s) URL with a host, no credentials/query/fragment, and a trailing '/': $value"
    }
    return value
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}
val apiBaseUrl = validateApiBaseUrl(
    providers.gradleProperty("apiBaseUrl").orNull
        ?: localProperties.getProperty("apiBaseUrl")
        ?: "http://10.0.2.2:8000/api/v1/"
)
val reviewBackendEnabled = providers.gradleProperty("reviewBackendEnabled")
    .orNull
    ?.toBooleanStrictOrNull()
    ?: false
val focusSyncEnabled = providers.gradleProperty("focusSyncEnabled").orNull?.toBooleanStrict() ?: false
val focusRawSyncEnabled = providers.gradleProperty("focusRawSyncEnabled").orNull?.toBooleanStrict() ?: false
val focusPlanOutcomeEnabled = providers.gradleProperty("focusPlanOutcomeEnabled").orNull?.toBooleanStrict() ?: false
val focusLongitudinalEnabled = providers.gradleProperty("focusLongitudinalEnabled").orNull?.toBooleanStrict() ?: false

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.dagger.hilt.android")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.scheduleplan"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.scheduleplan"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        // 后端地址：显式 -PapiBaseUrl 优先，其次 local.properties（不入库），最后回退模拟器宿主机
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
        buildConfigField("boolean", "BACKEND_ENABLED", "true")
        buildConfigField("boolean", "FOCUS_SYNC_ENABLED", focusSyncEnabled.toString())
        buildConfigField("boolean", "FOCUS_RAW_SYNC_ENABLED", focusRawSyncEnabled.toString())
        buildConfigField("boolean", "FOCUS_PLAN_OUTCOME_ENABLED", focusPlanOutcomeEnabled.toString())
        buildConfigField("boolean", "FOCUS_LONGITUDINAL_ENABLED", focusLongitudinalEnabled.toString())
        buildConfigField("boolean", "REVIEW_BUILD", "false")
        buildConfigField("String", "DEFAULT_USER_REFERENCE", "\"他\"")
        buildConfigField("String", "DEFAULT_AI_NAME", "\"小棠\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
    }

    buildTypes {
        create("review") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".review"
            versionNameSuffix = "-review"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("debug")
            buildConfigField(
                "String",
                "API_BASE_URL",
                if (reviewBackendEnabled) "\"$apiBaseUrl\"" else "\"https://backend.invalid/api/v1/\""
            )
            buildConfigField("boolean", "BACKEND_ENABLED", reviewBackendEnabled.toString())
            buildConfigField("boolean", "REVIEW_BUILD", "true")
            buildConfigField("String", "DEFAULT_USER_REFERENCE", "\"用户\"")
            buildConfigField("String", "DEFAULT_AI_NAME", "\"AI 助手\"")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    testBuildType = "review"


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

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }

    sourceSets {
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Compose BOM
    val composeBom = platform("androidx.compose:compose-bom:2024.05.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    // E6 synthetic Compose acceptance host; review is a local verification build type.
    "reviewImplementation"("androidx.compose.ui:ui-test-manifest")

    // Foundation
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.navigation:navigation-compose:2.7.7")
    implementation("androidx.hilt:hilt-navigation-compose:1.2.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Room
    val roomVersion = "2.6.1"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // Hilt
    implementation("com.google.dagger:hilt-android:2.51.1")
    ksp("com.google.dagger:hilt-compiler:2.51.1")
    implementation("androidx.hilt:hilt-work:1.2.0")
    ksp("androidx.hilt:hilt-compiler:1.2.0")

    // WorkManager
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // Retrofit + OkHttp
    val retrofitVersion = "2.11.0"
    implementation("com.squareup.retrofit2:retrofit:$retrofitVersion")
    implementation("com.squareup.retrofit2:converter-gson:$retrofitVersion")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-sse:4.12.0")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.11.0")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
