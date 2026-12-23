import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

// The online profile (see cloud.properties at the top of the repo).
val cloudProps = Properties().also { p ->
    rootProject.file("cloud.properties").takeIf { it.exists() }?.inputStream()?.use { p.load(it) }
}
fun cloudValue(key: String): String = (System.getenv(key) ?: cloudProps.getProperty(key) ?: "").trim()

// B05a: production signing comes only from CI secrets (see signingConfigs below).
val productionPassword = System.getenv("HOBBIES_SIGNING_PASSWORD")?.takeIf { it.isNotBlank() }
val productionStore = System.getenv("HOBBIES_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }?.let { file(it) }?.takeIf { it.isFile && it.length() > 0 }
val productionSigningReady = productionPassword != null && productionStore != null
// Development CI runs only: build the real app UNSIGNED (it can't be installed) so its manifest can still be checked
// without touching the production key. Never set on main (build.yml); an unsigned APK also fails the certificate check.
val unsignedReleaseCheck = System.getenv("HOBBIES_UNSIGNED_RELEASE_CHECK") == "true"

android {
    namespace = "com.hobbies.tracker"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hobbies.tracker"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "1.0"

        // The online profile (see cloud.properties at the top of the repo).
        buildConfigField("String", "SUPABASE_URL", "\"${cloudValue("SUPABASE_URL").trimEnd('/')}\"")
        buildConfigField("String", "SUPABASE_KEY", "\"${cloudValue("SUPABASE_KEY")}\"")
        buildConfigField("String", "WEB_URL", "\"${cloudValue("WEB_URL")}\"")
    }

    // The production key (personal app) never changes: a different key can't update the app on the phone.
    // B05a: the key file and its password come ONLY from CI secrets (HOBBIES_KEYSTORE_FILE, decoded from
    // HOBBIES_KEYSTORE_BASE64, and HOBBIES_SIGNING_PASSWORD). There is no built-in fallback any more. Without both,
    // the real app has no signing config and any task that would build it stops with an error (fails closed),
    // while Hobbies Test (debug) and the unit tests keep working.
    signingConfigs {
        if (productionSigningReady) {
            create("production") {
                storeFile = productionStore
                storePassword = productionPassword
                keyAlias = "hobbies"
                keyPassword = productionPassword
            }
        }
        // B02a: Hobbies Test has its own, separate test-only key (never the production key), so every
        // Hobbies Test build installs over the previous one. Its password is not a secret: it only protects test builds.
        create("testOnly") {
            storeFile = file("hobbies-test.keystore")
            storePassword = "hobbies-test-only"
            keyAlias = "hobbies-test"
            keyPassword = "hobbies-test-only"
        }
    }

    buildTypes {
        // "Hobbies Test": its own app next to the real one (own package, data and storage), never
        // connected to the real online profile, no update button, no background reminders.
        debug {
            signingConfig = signingConfigs.getByName("testOnly")
            applicationIdSuffix = ".test"
            versionNameSuffix = "-test"
            buildConfigField("String", "SUPABASE_URL", "\"\"")
            buildConfigField("String", "SUPABASE_KEY", "\"\"")
            buildConfigField("String", "WEB_URL", "\"\"")
            buildConfigField("boolean", "IS_TEST", "true")
            buildConfigField("String", "LOGIN_SCHEME", "\"hobbies-test\"")
            manifestPlaceholders["loginScheme"] = "hobbies-test"
            // Android's own Google backup stays off for test data.
            manifestPlaceholders["allowBackup"] = "false"
            // -Phobbies.smallTest=true (owner 2026-12-23): a phone-downloadable build (about 35 MB instead of 57 MB).
            // Drops unused library code only (app/small-test.pro keeps every app class, no renaming or optimising)
            // and leaves out debugger data. Off by default, so CI and the emulator runs build the usual APK.
            // CI check of the same code removal: "[small-test]" in a commit message makes smoke.yml set
            // HOBBIES_SMALL_TEST=debuggable (same small-test.pro, but still debuggable, because the emulator checks use run-as).
            val small = providers.gradleProperty("hobbies.smallTest").orNull
                ?: providers.environmentVariable("HOBBIES_SMALL_TEST").orNull
            if (small == "true" || small == "debuggable") {
                isMinifyEnabled = true
                isDebuggable = small == "debuggable"
                proguardFiles("small-test.pro")
            }
        }
        release {
            buildConfigField("boolean", "IS_TEST", "false")
            buildConfigField("String", "LOGIN_SCHEME", "\"hobbies\"")
            manifestPlaceholders["loginScheme"] = "hobbies"
            manifestPlaceholders["allowBackup"] = "true"
            isMinifyEnabled = false
            // Null when the secrets are missing: then the check below stops the build before anything is packaged.
            signingConfig = signingConfigs.findByName("production")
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
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

// B05a: fail closed. A task that would build, sign or install the real app (release) without the production
// secrets stops here, before anything is packaged. A wrong password stops Gradle's own signing step; a wrong key is
// caught by CI's pinned-certificate check (.github/workflows/build.yml, PROD_CERT).
gradle.taskGraph.whenReady {
    val releaseWork = Regex("^(assemble|package|bundle|install|sign|validateSigning)Release")
    val wanted = allTasks.filter { it.project == project && releaseWork.containsMatchIn(it.name) }.map { it.name }
    if (wanted.isNotEmpty() && !productionSigningReady && !unsignedReleaseCheck) {
        throw GradleException(
            "Production signing secrets are missing or the key file is unreadable (HOBBIES_KEYSTORE_FILE, HOBBIES_SIGNING_PASSWORD). " +
                "The real app was not built or signed: ${wanted.joinToString()}. Hobbies Test (assembleDebug) needs no secrets."
        )
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Phase 8 Mythic (D850): two LOCAL-only switches, never set in CI (build.yml passes neither):
//  - hobbies.privateArt=<dir>: adds a private folder of Hobbies Test pictures (owner-supplied study art that must stay out
//    of this public repository) to the debug assets. Without it the screens use the bundled generic art.
//  - hobbies.shots=true: JVM screen captures (Robolectric, native graphics) of the Mythic screens, from src/testShots.
val privateArt = providers.gradleProperty("hobbies.privateArt").orNull?.let { file(it) }?.takeIf { it.isDirectory }
val shots = providers.gradleProperty("hobbies.shots").orNull == "true"
android {
    sourceSets.getByName("debug").assets.srcDirs(listOfNotNull(privateArt))
    if (shots) {
        sourceSets.getByName("test").java.srcDir("src/testShots/java")
        testOptions.unitTests.isIncludeAndroidResources = true
        testOptions.unitTests.all { it.systemProperty("robolectric.graphicsMode", "NATIVE"); it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2"); it.maxHeapSize = "4g"; it.systemProperty("shots.out", providers.gradleProperty("hobbies.shotsOut").orNull ?: "/tmp/shots") }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")

    val room = "2.6.1"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    ksp("androidx.room:room-compiler:$room")

    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")

    implementation("io.coil-kt:coil-compose:2.7.0")
    // Small celebration animations (our own JSON files in assets/fx, made by scripts/make_lottie.py).
    implementation("com.airbnb.android:lottie-compose:6.6.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    // B04b: the sync engine tests talk to a throwaway PostgreSQL (CI service container); test-only, never in the app.
    testImplementation("org.postgresql:postgresql:42.7.4")
    if (shots) {
        testImplementation("org.robolectric:robolectric:4.14.1")
        testImplementation(composeBom)
        testImplementation("androidx.compose.ui:ui-test-junit4")
        debugImplementation("androidx.compose.ui:ui-test-manifest")
    }
}

// Show the full message of a failing unit test in the CI log (the reports aren't downloadable from the review sandbox).
tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
