import java.net.URI
import java.security.MessageDigest
import java.util.Properties

// -PgithubTest builds the GitHub test app (docs/github-test/README.md): its own applicationId, name and
// version, shots go to a private GitHub repo, and it has no server inbox address or token in it. Without the
// property every task, the applicationId, the name, the version and the behavior are the live app's.
val githubTest = hasProperty("githubTest")

fun propertiesOf(f: File) = Properties().apply { if (f.isFile) f.inputStream().use { load(it) } }

// mine.properties holds what only the maker's own live app needs: its update address, its server's name and
// its signing. The public copy of this code doesn't have that file, so there the shareable app is the only app.
val mine = propertiesOf(file("mine.properties"))

// -PpublicBuild builds the shareable BotMonkey: its own applicationId, version line and release key, a setup
// card that asks where shots go, and downloads from GitHub Releases. Nothing private may be baked in.
// -PpublicBuild=test is the same app with its own name and icon badge, to tell it apart while testing.
val publicBuild = !githubTest && (hasProperty("publicBuild") || mine.isEmpty)
val publicTest = publicBuild && findProperty("publicBuild") == "test"
val repo = findProperty("botmonkeyRepo") as String  // gradle.properties: the one place that names it
// A test build may take its downloads from another folder (latest.json and speech/) before the repo exists.
val downloads = (findProperty("botmonkeyDownloads") as String?)?.also {
    check(publicTest) { "-PbotmonkeyDownloads is only for -PpublicBuild=test" }
}
val updateBase = when {
    !publicBuild -> mine.getProperty("updateBase")
    downloads != null -> downloads
    else -> "https://github.com/$repo/releases/latest/download/"
}
// The speech files have a release of their own that never changes, so an app update doesn't carry them again.
val speechBase = if (publicBuild && downloads == null) "https://github.com/$repo/releases/download/speech-v1/" else "${updateBase}speech/"

// The server screenshot inbox address and its secret token. Read at build time from
// -PclaudeScreensUrl= / -PclaudeScreensToken= or, on the server, the private settings and .../token,
// so the token is never in git. Missing = the bubble says "This build has no inbox address".
// The shareable build has neither: handing it one stops the build.
fun claudeScreens(property: String, file: String): String =
    if (publicBuild) "".also { check((findProperty(property) as String?).isNullOrEmpty()) { "-P$property must not go into the shareable build" } }
    else if (githubTest) "" else
    (findProperty(property) as String?)
        ?: File(System.getProperty("user.home"), ".config/claude-screens/$file")
            .takeIf { it.isFile }?.readText()?.trim()
        ?: ""

// Speech: sherpa-onnx (Apache 2.0), the engine that runs Parakeet on the phone. Its Android library
// (Kotlin API + native code) comes from the project's GitHub release and is fetched once into libs/
// (git-ignored: 58 MB). The checksum pins the exact file, so a changed download fails the build.
val sherpaVersion = "2.0.4"
val sherpaSha256 = "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc"
val sherpaAar: File = file("libs/sherpa-onnx-$sherpaVersion.aar").also { aar ->
    fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes())
        .joinToString("") { "%02x".format(it) }
    if (!aar.isFile || sha(aar) != sherpaSha256) {
        aar.parentFile.mkdirs()
        logger.lifecycle("Downloading sherpa-onnx $sherpaVersion for speech...")
        URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar")
            .toURL().openStream().use { input -> aar.outputStream().use { input.copyTo(it) } }
        check(sha(aar) == sherpaSha256) { "sherpa-onnx download has the wrong checksum" }
    }
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // Paparazzi renders the editor to PNG on the server (no phone needed): ./gradlew recordPaparazziDebug
    id("app.cash.paparazzi")
}

android {
    namespace = "com.monkeyhouse.claudebubble"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.monkeyhouse.claudebubble"
        // 31 = Android 12 (the vibration API we use). The phone runs 14+.
        minSdk = 31
        targetSdk = 35
        // Bump both for every release: the app only offers an update with a higher versionCode.
        // This line carries the engine-picker tester: 0.6.0 (vc16), then 0.6.1 (vc18) and 0.6.2 (vc19) on top of live
        // 0.5.5 (vc17). The phone won't install a lower versionCode over the one it has.
        versionCode = 33
        versionName = "0.6.16"
        // Only the phone's kind of processor: keeps the speech engine's native code to one copy (~12 MB).
        ndk { abiFilters += "arm64-v8a" }
        buildConfigField("String", "CLAUDE_SCREENS_URL", "\"${claudeScreens("claudeScreensUrl", "url")}\"")
        buildConfigField("String", "CLAUDE_SCREENS_TOKEN", "\"${claudeScreens("claudeScreensToken", "token")}\"")
        buildConfigField("boolean", "GITHUB_TEST", githubTest.toString())
        buildConfigField("boolean", "PUBLIC_BUILD", publicBuild.toString())
        buildConfigField("String", "SHOWN_NAME", "\"${if (githubTest) "BotMonkey GitHub test" else if (publicTest) "BotMonkey public test" else "BotMonkey"}\"")
        buildConfigField("String", "PUBLIC_REPO", "\"$repo\"")
        buildConfigField("String", "UPDATE_BASE", "\"$updateBase\"")
        buildConfigField("String", "SPEECH_BASE", "\"$speechBase\"")
        // How sentences name the inbox's server, and where the speech model comes from.
        buildConfigField("String", "SERVER_NAME", "\"${if (publicBuild) "your server" else mine.getProperty("server")}\"")
        buildConfigField("String", "DOWNLOADS_FROM", "\"${if (publicBuild) "GitHub" else mine.getProperty("server")}\"")
        if (githubTest) {
            // Installs beside the live app; its own version line, starting at 1.
            applicationId = "com.monkeyhouse.claudebubble.githubtest"
            versionCode = 2
            versionName = "0.1.1"
        }
        if (publicBuild) {
            applicationId = "com.monkeyhouse.botmonkey"
            // The testers were 1.0.0 to 1.1.2 (vc1 to 4). The first real release starts the names over at 1.0.0;
            // phones compare only versionCode, so it installs over a tester.
            versionCode = 11
            versionName = "1.0.6"
        }
    }
    if (publicBuild) {
        // As below: the shortcut's targetPackage and the backup rules; the test build adds its name and icons.
        listOf("debug", "release").forEach { type ->
            sourceSets.getByName(type).res.srcDir("src/publicBuild/res")
            if (publicTest) sourceSets.getByName(type).res.srcDir("src/publicTest/res")
            sourceSets.getByName(type).manifest.srcFile("src/publicBuild/AndroidManifest.xml")
        }
    }
    if (githubTest) {
        // Build-type folders are layered over src/main, so these replace the name strings, the shortcut
        // (its targetPackage follows the test id) and add the manifest's backup rules.
        listOf("debug", "release").forEach { type ->
            sourceSets.getByName(type).res.srcDir("src/githubTest/res")
            sourceSets.getByName(type).manifest.srcFile("src/githubTest/AndroidManifest.xml")
        }
    }

    // The shareable app's own release key: a properties file outside every repo with storeFile, storePassword,
    // keyAlias and keyPassword. Every update must be signed with this key, or phones refuse it. Without the
    // file the release APK comes out unsigned; a debug key is never accepted.
    val keyFile = File(findProperty("botmonkeyKey") as String? ?: "${System.getProperty("user.home")}/.config/botmonkey-release/key.properties")
    if (publicBuild && keyFile.isFile) {
        val key = propertiesOf(keyFile)
        fun of(name: String) = checkNotNull(key.getProperty(name)) { "$name is missing in $keyFile" }
        val store = keyFile.parentFile.resolve(of("storeFile"))
        check(store.name != "debug.keystore" && of("keyAlias") != "androiddebugkey") { "The shareable app can't be signed with a debug key." }
        signingConfigs.create("botmonkey") {
            storeFile = store
            storePassword = of("storePassword")
            keyAlias = of("keyAlias")
            keyPassword = of("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            // The maker's own app is sideloaded on one phone: release builds are signed with the server's debug key
            // (~/.android/debug.keystore). Different applicationId, so the
            // two apps never collide; same key, so every later build installs over this one.
            signingConfig = if (publicBuild) signingConfigs.findByName("botmonkey") else signingConfigs.getByName(mine.getProperty("signing"))
        }
    }
    packaging {
        // The speech engine's JNI library needs only libonnxruntime; the C and C++ APIs are unused.
        jniLibs.excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
    }
    buildFeatures {
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// A released app looks for its updates in this repo for good, so the real one must be named by then.
if (publicBuild && !publicTest) tasks.matching { it.name == "assembleRelease" }.configureEach {
    doFirst { check(!repo.startsWith("OWNER/")) { "Name the GitHub repo first: botmonkeyRepo in gradle.properties" } }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation(files(sherpaAar))
    // Photo mode: CameraX shows the live camera in the bubble's window and takes the photo.
    val cameraX = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")
}
