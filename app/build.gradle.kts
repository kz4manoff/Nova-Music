import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

val localPropertiesFile = rootProject.file("local.properties")
val localProperties = Properties().apply {
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { load(it) }
    }
}

val releaseStorePath = keystoreProperties.getProperty("storeFile")
    ?: System.getenv("NOVA_KEYSTORE_PATH")
val releaseStorePassword = keystoreProperties.getProperty("storePassword")
    ?: System.getenv("NOVA_KEYSTORE_PASSWORD")
val releaseKeyAlias = keystoreProperties.getProperty("keyAlias")
    ?: System.getenv("NOVA_KEY_ALIAS")
val releaseKeyPassword = keystoreProperties.getProperty("keyPassword")
    ?: System.getenv("NOVA_KEY_PASSWORD")

val hasReleaseSigning = !releaseStorePath.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank() &&
    rootProject.file(releaseStorePath).exists()

val resolvedVersionCode = (findProperty("NOVA_VERSION_CODE") as String?)?.toIntOrNull()
    ?: System.getenv("NOVA_VERSION_CODE")?.toIntOrNull()
    ?: 51

val resolvedVersionName = (findProperty("NOVA_VERSION_NAME") as String?)?.takeIf { it.isNotBlank() }
    ?: System.getenv("NOVA_VERSION_NAME")?.takeIf { it.isNotBlank() }
    ?: "1.5.1"

val resolvedUpdateConfigUrl = (findProperty("NOVA_UPDATE_CONFIG_URL") as String?)?.takeIf { it.isNotBlank() }
    ?: System.getenv("NOVA_UPDATE_CONFIG_URL")?.takeIf { it.isNotBlank() }
    ?: "https://nova-website-1tg.pages.dev/update.json"

val resolvedBroadcastRegisterUrl = System.getenv("NOVA_BROADCAST_REGISTER_URL")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("NOVA_BROADCAST_REGISTER_URL") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: "https://nova-website-1tg.pages.dev/api/broadcast/devices/register"

val resolvedBroadcastClientKey = System.getenv("NOVA_BROADCAST_CLIENT_KEY")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("NOVA_BROADCAST_CLIENT_KEY") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: ""

val resolvedDiscoverProvider = System.getenv("NOVA_DISCOVER_PROVIDER")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("NOVA_DISCOVER_PROVIDER") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: "none"

val resolvedDiscoverBackendUrl = System.getenv("NOVA_DISCOVER_BACKEND_URL")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("NOVA_DISCOVER_BACKEND_URL") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: ""

val resolvedJamendoClientId = System.getenv("NOVA_JAMENDO_CLIENT_ID")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("NOVA_JAMENDO_CLIENT_ID") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: ""

val resolvedAudiusApiHost = System.getenv("NOVA_AUDIUS_API_HOST")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("NOVA_AUDIUS_API_HOST") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: "https://api.audius.co"

val resolvedAudiusApiKey = System.getenv("NOVA_AUDIUS_API_KEY")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("NOVA_AUDIUS_API_KEY") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: ""

val resolvedYouTubeApiKey = System.getenv("YOUTUBE_API_KEY")?.takeIf { it.isNotBlank() }?.trim()
    ?: localProperties.getProperty("YOUTUBE_API_KEY")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("YOUTUBE_API_KEY") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: ""

val resolvedYouTubeRegionCode = System.getenv("YOUTUBE_REGION_CODE")?.takeIf { it.isNotBlank() }?.trim()
    ?: localProperties.getProperty("YOUTUBE_REGION_CODE")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("YOUTUBE_REGION_CODE") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: "MA"

val resolvedSoundCloudClientId = System.getenv("SOUNDCLOUD_CLIENT_ID")?.takeIf { it.isNotBlank() }?.trim()
    ?: localProperties.getProperty("SOUNDCLOUD_CLIENT_ID")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("SOUNDCLOUD_CLIENT_ID") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: ""

val resolvedAudiomackConsumerKey = System.getenv("AUDIOMACK_CONSUMER_KEY")?.takeIf { it.isNotBlank() }?.trim()
    ?: localProperties.getProperty("AUDIOMACK_CONSUMER_KEY")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("AUDIOMACK_CONSUMER_KEY") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: ""

val resolvedSpotifyClientId = System.getenv("SPOTIFY_CLIENT_ID")?.takeIf { it.isNotBlank() }?.trim()
    ?: localProperties.getProperty("SPOTIFY_CLIENT_ID")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("SPOTIFY_CLIENT_ID") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: ""

val resolvedGoogleWebClientId = System.getenv("NOVA_GOOGLE_WEB_CLIENT_ID")?.takeIf { it.isNotBlank() }?.trim()
    ?: localProperties.getProperty("NOVA_GOOGLE_WEB_CLIENT_ID")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("NOVA_GOOGLE_WEB_CLIENT_ID") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: ""

val resolvedPremiumVerifyUrl = System.getenv("NOVA_PREMIUM_VERIFY_URL")?.takeIf { it.isNotBlank() }?.trim()
    ?: localProperties.getProperty("NOVA_PREMIUM_VERIFY_URL")?.takeIf { it.isNotBlank() }?.trim()
    ?: (findProperty("NOVA_PREMIUM_VERIFY_URL") as String?)?.takeIf { it.isNotBlank() }?.trim()
    ?: ""

base {
    archivesName.set("NOVA-MUSIC-v$resolvedVersionName")
}

android {
    namespace = "com.novamusic.player"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.novamusic.player"
        minSdk = 26
        targetSdk = 35
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName

        buildConfigField("String", "UPDATE_CONFIG_URL", "\"${resolvedUpdateConfigUrl.replace("\"", "\\\"")}\"")
        buildConfigField("String", "BROADCAST_REGISTER_URL", "\"${resolvedBroadcastRegisterUrl.replace("\"", "\\\"")}\"")
        buildConfigField("String", "BROADCAST_CLIENT_KEY", "\"${resolvedBroadcastClientKey.replace("\"", "\\\"")}\"")
        buildConfigField("String", "DISCOVER_PROVIDER", "\"${resolvedDiscoverProvider.replace("\"", "\\\"")}\"")
        buildConfigField("String", "DISCOVER_BACKEND_URL", "\"${resolvedDiscoverBackendUrl.replace("\"", "\\\"")}\"")
        buildConfigField("String", "JAMENDO_CLIENT_ID", "\"${resolvedJamendoClientId.replace("\"", "\\\"")}\"")
        buildConfigField("String", "AUDIUS_API_HOST", "\"${resolvedAudiusApiHost.replace("\"", "\\\"")}\"")
        buildConfigField("String", "AUDIUS_API_KEY", "\"${resolvedAudiusApiKey.replace("\"", "\\\"")}\"")
        buildConfigField("String", "YOUTUBE_API_KEY", "\"${resolvedYouTubeApiKey.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "YOUTUBE_REGION_CODE", "\"${resolvedYouTubeRegionCode.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "SOUNDCLOUD_CLIENT_ID", "\"${resolvedSoundCloudClientId.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "AUDIOMACK_CONSUMER_KEY", "\"${resolvedAudiomackConsumerKey.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"${resolvedSpotifyClientId.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"${resolvedGoogleWebClientId.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "PREMIUM_VERIFY_URL", "\"${resolvedPremiumVerifyUrl.replace("\\", "\\\\").replace("\"", "\\\"")}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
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

    lint {
        checkReleaseBuilds = true
        abortOnError = false
        disable += setOf("MissingTranslation", "ExtraTranslation")
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*"
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.google.material)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.common)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.documentfile)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.billing.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    debugImplementation(libs.androidx.ui.tooling)
}

val googleServicesFile = file("google-services.json")
val debugGoogleServicesFile = file("src/debug/google-services.json")
if (googleServicesFile.exists() || debugGoogleServicesFile.exists()) {
    apply(plugin = "com.google.gms.google-services")
    val hasDebugClient = debugGoogleServicesFile.exists() ||
        Regex("\"package_name\"\\s*:\\s*\"com\\.novamusic\\.player\\.debug\"")
            .containsMatchIn(googleServicesFile.takeIf { it.exists() }?.readText().orEmpty())
    if (!hasDebugClient) {
        logger.lifecycle(
            "google-services.json does not define com.novamusic.player.debug; disabling processDebugGoogleServices so debug tests succeed while release uses com.novamusic.player."
        )
        tasks.matching { it.name == "processDebugGoogleServices" }.configureEach {
            enabled = false
        }
    }
}
