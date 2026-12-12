import java.security.KeyStore
import java.security.MessageDigest
import java.util.Properties
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import groovy.json.JsonSlurper

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
val metadataKeys = Properties().apply {
    rootProject.file("metadata-keys.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun embeddedKey(property: String, environment: String, legacyEnvironment: String): String {
    val value = providers.environmentVariable(environment).orNull
        ?: providers.environmentVariable(legacyEnvironment).orNull ?: metadataKeys.getProperty(property, "")
    require(value.isNotBlank()) { "Configure $environment or metadata-keys.properties before building." }
    return "\"" + value.trim().replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
fun telemetryEndpointValue(variable: String): String = providers.environmentVariable(variable).orNull.orEmpty()
    .takeIf { it.length <= 512 && it.all { char -> char.code in 33..126 && char != '"' && char != '\\' } }.orEmpty()

val supportedServerAbis = mapOf(
    "arm64-v8a" to "168045641261c30cef6ce035ad0d14cda74b143f242f844a0733b04680401522",
    "armeabi-v7a" to "b0268b7394aa070b9272d94314dddc39d986f20dffb7ce582514a301fe15f486",
)
val matrixManifest = JsonSlurper().parse(rootProject.file("torrserver-manifest.json")) as Map<*, *>
val matrixVersion = matrixManifest["version"] as String
val selectedServerAbis = (providers.gradleProperty("torrframeAbi").orNull
    ?: providers.gradleProperty("torrserveAbi").orNull)?.let { listOf(it) }
    ?: supportedServerAbis.keys.toList()
require(selectedServerAbis.all { it in supportedServerAbis }) { "Supported TorrServer ABIs: arm64-v8a, armeabi-v7a." }
val releaseCertificateSha256 = "09d5296cad05deca979275c9a23cf665ec6846c0f78099ec6319e880b85d03a7"
val releaseSigning = listOf("KEYSTORE", "STORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD").map {
    providers.environmentVariable("TORRFRAME_RELEASE_$it").orNull
}
val updateFixture = providers.gradleProperty("updateFixture").orNull == "true"
val previewSigning = providers.gradleProperty("previewSigning").orNull == "true"
require(releaseSigning.all { it == null } || releaseSigning.all { !it.isNullOrBlank() }) {
    "Configure all four TORRFRAME_RELEASE_* signing variables."
}
val hasReleaseSigning = releaseSigning.all { it != null }
require(!updateFixture || hasReleaseSigning) { "The update fixture requires the published signing key." }
require(!hasReleaseSigning || !previewSigning) { "Select only one signing configuration." }
val officialTelemetryEndpoint = "https://torrframe-telemetry.strayuglydog.workers.dev/v1/heartbeat"

android {
    signingConfigs {
        if (hasReleaseSigning) create("published") {
            val (path, storePass, alias, keyPass) = releaseSigning.map { requireNotNull(it) }
            val keystore = file(path)
            val actual = runCatching {
                val store = KeyStore.getInstance(keystore, storePass.toCharArray())
                check(store.isKeyEntry(alias))
                MessageDigest.getInstance("SHA-256").digest(store.getCertificate(alias).encoded)
                    .joinToString("") { "%02x".format(it.toInt() and 255) }
            }.getOrNull()
            require(actual == releaseCertificateSha256) {
                "Release signing requires the certificate used for the published TorrFrame 1.0 APK."
            }
            storeFile = keystore
            storePassword = storePass
            keyAlias = alias
            keyPassword = keyPass
        }
    }
    // Both UI languages must remain available for in-app switching, including in bundles.
    bundle { language { enableSplit = false } }
    // Source code and generated R/BuildConfig use the TorrFrame namespace.
    namespace = "tv.torrframe"
    compileSdk = 37
    defaultConfig {
        applicationId = "tv.torrframe"
        minSdk = 26
        targetSdk = 37
        versionCode = 37
        versionName = "2.1.7"
        buildConfigField("boolean", "UPDATE_FIXTURE", "false")
        buildConfigField("String", "MATRIX_VERSION", "\"$matrixVersion\"")
        val buildDate = DateTimeFormatter.ofPattern("ddMMyyyy.HHmm", Locale.ROOT)
            .withZone(ZoneId.of("Asia/Yekaterinburg")).format(Instant.now())
        buildConfigField("String", "BUILD_DATE", "\"$buildDate\"")
        buildConfigField("String", "TMDB_API_KEY", embeddedKey("TMDB", "TORRFRAME_TMDB_API_KEY", "TORRSERVE_TMDB_API_KEY"))
        buildConfigField("String", "OMDB_API_KEY", embeddedKey("OMDB", "TORRFRAME_OMDB_API_KEY", "TORRSERVE_OMDB_API_KEY"))
        buildConfigField("String", "KINOPOISK_API_KEY", embeddedKey("Kinopoisk", "TORRFRAME_KINOPOISK_API_KEY", "TORRSERVE_KINOPOISK_API_KEY"))
        ndk { abiFilters += selectedServerAbis }
        testInstrumentationRunner = providers.gradleProperty("playerSmokeRunner").orNull ?: "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        debug {
            buildConfigField("String", "TELEMETRY_ENDPOINT", "\"${telemetryEndpointValue("TORRFRAME_TELEMETRY_DEBUG_URL")}\"")
        }
        release {
            // Only builds signed for distribution use the production Worker.
            val endpoint = if (hasReleaseSigning) officialTelemetryEndpoint else ""
            buildConfigField("String", "TELEMETRY_ENDPOINT", "\"$endpoint\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = when {
                hasReleaseSigning -> signingConfigs.getByName("published")
                previewSigning -> signingConfigs.getByName("debug")
                else -> null
            }
            if (previewSigning) versionNameSuffix = "-preview"
        }
        if (updateFixture) create("updateFixture") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            buildConfigField("boolean", "UPDATE_FIXTURE", "true")
            buildConfigField("String", "TELEMETRY_ENDPOINT", "\"\"")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/libtorrserver.so" }
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation(project(":torrent-search"))
    implementation(project(":player-ffmpeg"))
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.tv:tv-material:1.1.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.0")
    implementation("io.ktor:ktor-server-cio:3.6.0")
    implementation("io.ktor:ktor-server-websockets:3.6.0")
    implementation("com.google.zxing:core:3.5.4")
    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("org.videolan.android:libvlc-all:3.7.8") {
        exclude(group = "androidx.fragment", module = "fragment")
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:5.5.0")
    testImplementation("org.json:json:20260522")
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.09.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
val verifyTorrServer by tasks.registering {
    val binaries = selectedServerAbis.associateWith { abi -> layout.projectDirectory.file("src/main/jniLibs/$abi/libtorrserver.so") }
    inputs.files(binaries.values)
    inputs.property("matrixVersion", matrixVersion)
    inputs.property("binaryDigests", supportedServerAbis)
    doLast {
        binaries.forEach { (abi, binary) ->
            val digest = MessageDigest.getInstance("SHA-256")
            binary.asFile.inputStream().use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) { val n = input.read(buffer); if(n < 0) break; digest.update(buffer,0,n) }
            }
            check(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == supportedServerAbis.getValue(abi)) {
                "The bundled $abi TorrServer does not match the pinned official $matrixVersion release."
            }
        }
    }
}
tasks.named("preBuild") { dependsOn(verifyTorrServer) }

// Node is used on the build machine only; the APK serves this static bundle.
val phoneWeb = rootProject.layout.projectDirectory.dir("phone-remote-web")
val installPhoneRemoteWeb = tasks.register<Exec>("installPhoneRemoteWeb") {
    workingDir(phoneWeb.asFile)
    commandLine("npm", "ci", "--ignore-scripts", "--no-audit", "--no-fund")
    inputs.files(phoneWeb.file("package.json"), phoneWeb.file("package-lock.json"))
    // Hash npm's installation manifest, not thousands of files in a synced folder.
    // Missing build tools still force a clean npm ci.
    outputs.file(phoneWeb.file("node_modules/.package-lock.json"))
    outputs.upToDateWhen {
        phoneWeb.file("node_modules/.bin/vite").asFile.isFile &&
            phoneWeb.file("node_modules/.bin/tsc").asFile.isFile
    }
}
val buildPhoneRemoteWeb = tasks.register<Exec>("buildPhoneRemoteWeb") {
    dependsOn(installPhoneRemoteWeb)
    workingDir(phoneWeb.asFile)
    commandLine("npm", "run", "build")
    inputs.dir(phoneWeb.dir("src"))
    inputs.files(phoneWeb.file("index.html"), phoneWeb.file("branding.mjs"), phoneWeb.file("vite.config.js"),
        phoneWeb.file("tsconfig.json"), phoneWeb.file("package.json"), phoneWeb.file("package-lock.json"),
        rootProject.layout.projectDirectory.file("../icons/TorrFrame square icon ver2.png"))
    outputs.dir(layout.projectDirectory.dir("src/main/assets/phone-remote"))
}
tasks.named("preBuild") { dependsOn(buildPhoneRemoteWeb) }
