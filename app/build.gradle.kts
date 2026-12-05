import java.util.Properties

plugins {
    id("gallery.android-application")
}

// Upload key for Google Play. keystore.properties and the .jks file stay on
// your computer: both are in .gitignore. See docs/play-release.md.
val keystoreFile = rootProject.file("keystore.properties")
val keystore = Properties().apply {
    if (keystoreFile.isFile) keystoreFile.inputStream().use { load(it) }
}
val hasUploadKey = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
    .all { key -> !keystore.getProperty(key).isNullOrBlank() }

android {
    namespace = "com.useinoski.gallerycleanup"

    defaultConfig {
        applicationId = "com.useinoski.gallerycleanup"
        // Raise versionCode by one for every upload to Play. Play refuses a
        // bundle whose versionCode it has already seen.
        versionCode = 1
        versionName = "0.1.0"
    }

    signingConfigs {
        if (hasUploadKey) {
            create("upload") {
                storeFile = rootProject.file(keystore.getProperty("storeFile"))
                storePassword = keystore.getProperty("storePassword")
                keyAlias = keystore.getProperty("keyAlias")
                keyPassword = keystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R8 shrinks and obfuscates the release build. Library keep rules
            // come from each AAR; ours are in proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Without keystore.properties the release build is signed with the
            // debug key, so `installRelease` still works for testing the R8
            // build on a phone. Play rejects a debug-signed bundle, so such a
            // build cannot be uploaded by mistake.
            signingConfig = if (hasUploadKey) {
                signingConfigs.getByName("upload")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }
}

if (!hasUploadKey) {
    gradle.taskGraph.whenReady {
        if (allTasks.any { task -> task.path == ":app:bundleRelease" }) {
            logger.warn(
                "keystore.properties not found or incomplete: the release bundle is signed " +
                    "with the debug key and Play will refuse it. See docs/play-release.md.",
            )
        }
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:media"))
    implementation(project(":core:data"))
    implementation(project(":feature:review"))
    implementation(project(":detection"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.work.runtime)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
}

// Fails the build if a library merges network access, all-files access,
// datatransport telemetry components, or a Play Services ML Kit download
// component back in. `./gradlew test` and `./gradlew assembleDebug` both run
// the debug check.
val forbiddenPermissionNames: Set<String> = manifestNameList("gradle/forbidden-permissions.txt")
val forbiddenComponentNames: Set<String> = manifestNameList("gradle/forbidden-manifest-components.txt")
val allowedComponentNames: Set<String> = manifestNameList("gradle/allowed-manifest-components.txt")

listOf("debug", "release").forEach { variant ->
    val cap = variant.replaceFirstChar { it.uppercase() }
    val check = tasks.register("check${cap}MergedManifest") {
        group = "verification"
        description = "Fails if the merged $variant manifest grants network access or ships telemetry components."
        dependsOn("process${cap}MainManifest")
        doLast {
            val root = layout.buildDirectory.get().asFile.resolve("intermediates/merged_manifest/$variant")
            val manifests = root.walkTopDown()
                .filter { file -> file.isFile && file.name == "AndroidManifest.xml" }
                .toList()
            if (manifests.isEmpty()) {
                error("No merged manifest under $root")
            }
            manifests.forEach { manifest ->
                val xml = manifest.readText()
                val permissions = forbiddenPermissionsIn(xml, forbiddenPermissionNames)
                if (permissions.isNotEmpty()) {
                    error(
                        "Merged manifest ${manifest.path} contains forbidden permissions: " +
                            permissions.joinToString() +
                            ". Tahir must not ship INTERNET, ACCESS_NETWORK_STATE, " +
                            "MANAGE_EXTERNAL_STORAGE, or MANAGE_MEDIA.",
                    )
                }
                val components = forbiddenComponentsIn(xml, forbiddenComponentNames, allowedComponentNames)
                if (components.isNotEmpty()) {
                    error(
                        "Merged manifest ${manifest.path} contains forbidden components: " +
                            components.joinToString() +
                            ". Remove datatransport discovery, Play Services resolution UI, " +
                            "and play-services-mlkit-face-detection manifest entries.",
                    )
                }
                val scheduler = jobInfoSchedulerProblem(xml)
                if (scheduler != null) {
                    error("Merged manifest ${manifest.path}: $scheduler")
                }
            }
            // resolutionResult, not resolvedConfiguration: the Android runtime
            // classpath publishes many artifact variants and the file view is ambiguous.
            val playMlkit = configurations.getByName("${variant}RuntimeClasspath")
                .incoming
                .resolutionResult
                .allComponents
                .mapNotNull { component ->
                    component.id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier
                }
                .filter { id ->
                    id.group == "com.google.android.gms" && id.module.startsWith("play-services-mlkit-")
                }
                .map { id -> "${id.group}:${id.module}:${id.version}" }
                .distinct()
            // FaceDetection, FaceDetector, and FaceDetectorOptions are compiled into
            // play-services-mlkit-face-detection. com.google.mlkit:face-detection
            // depends on it and the build does not compile without it. Any other
            // play-services-mlkit artifact is the downloadable model and is forbidden.
            // Bundled text recognition does the same: com.google.mlkit:text-recognition
            // depends on play-services-mlkit-text-recognition (TextRecognition and
            // TextRecognizer are compiled there) and its -common AAR. The Latin model
            // bytes are in the com.google.mlkit artifact, so nothing is downloaded.
            val allowedClients = listOf(
                "com.google.android.gms:play-services-mlkit-face-detection:",
                "com.google.android.gms:play-services-mlkit-text-recognition:",
                "com.google.android.gms:play-services-mlkit-text-recognition-common:",
            )
            val unexpected = playMlkit.filterNot { coordinate ->
                allowedClients.any { allowed -> coordinate.startsWith(allowed) }
            }
            if (unexpected.isNotEmpty()) {
                error(
                    "Unexpected unbundled ML Kit artifacts on the $variant runtime classpath: " +
                        unexpected.joinToString() +
                        ". Only the face-detection and text-recognition API clients pulled by the bundled ML Kit artifacts are allowed.",
                )
            }
        }
    }
    tasks.matching { task -> task.name == "assemble$cap" || task.name == "check" }.configureEach {
        dependsOn(check)
    }
}

tasks.matching { task ->
    task.name == "testDebugUnitTest" || task.name == "testReleaseUnitTest"
}.configureEach {
    dependsOn("checkDebugMergedManifest", "checkReleaseMergedManifest")
}

fun manifestNameList(path: String): Set<String> = rootProject.file(path)
    .readLines()
    .map { line -> line.substringBefore("#").trim() }
    .filter { line -> line.isNotEmpty() }
    .toSet()

fun forbiddenPermissionsIn(xml: String, forbidden: Set<String>): List<String> {
    val tags = Regex("""<uses-permission(?:-sdk-\d+)?\b([^>]*)>""", RegexOption.IGNORE_CASE)
    val name = Regex("""android:name\s*=\s*"([^"]+)"""")
    return tags.findAll(xml).mapNotNull { match ->
        name.find(match.groupValues[1])?.groupValues?.get(1)
    }.filter { permission -> permission in forbidden }.distinct().toList()
}

fun forbiddenComponentsIn(xml: String, forbidden: Set<String>, allowed: Set<String>): List<String> {
    val tags = Regex("""<(service|receiver|provider|activity)\b([^>]*)>""", RegexOption.IGNORE_CASE)
    val name = Regex("""android:name\s*=\s*"([^"]+)"""")
    val fromTags = tags.findAll(xml).mapNotNull { match ->
        name.find(match.groupValues[2])?.groupValues?.get(1)
    }.filter { component ->
        component !in allowed && (
            component in forbidden ||
                component.contains("datatransport") ||
                component.contains("play-services-mlkit")
            )
    }
    val artifact = if (xml.contains("play-services-mlkit-face-detection")) {
        listOf("play-services-mlkit-face-detection")
    } else {
        emptyList()
    }
    return (fromTags + artifact).distinct().toList()
}

fun jobInfoSchedulerProblem(xml: String): String? {
    val service = "com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService"
    val tags = Regex("""<service\b[^>]*android:name="$service"[^>]*>""")
        .findAll(xml)
        .map { match -> match.value }
        .toList()
    if (tags.isEmpty()) return "missing $service"
    val unlocked = tags.filterNot { tag ->
        tag.contains("""android:exported="false"""") &&
            tag.contains("""android:permission="android.permission.BIND_JOB_SERVICE"""")
    }
    if (unlocked.isNotEmpty()) {
        return "$service must stay exported=false and require BIND_JOB_SERVICE"
    }
    return null
}
