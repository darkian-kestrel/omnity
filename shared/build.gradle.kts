plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

/*
 * Code every Omnity app runs unchanged: song and album models, lyrics
 * parsing, album matching, the room crypto, the YouTube Music client and
 * parser, settings, lyrics from every source, Subsonic, the add-on
 * protocol, Listen Together and Connect, and the interface pieces the
 * phone and desktop draw the same (the dock, the side rail, the player's
 * buttons, page motion, tips). The phone, TV and watch get it through
 * :core; the desktop depends on it directly. One copy runs everywhere:
 * nothing is compiled from :core's or :app's source folders any more.
 *
 * Only a JVM target. What's here still uses java.util, java.security and
 * javax.crypto, so it lives in jvmMain; files move to commonMain as those
 * uses are replaced.
 *
 * The platform pieces this code reaches for (the android.* classes it
 * touches, core's BuildConfig, the phone's glass and haptics) are declared
 * in :platform-api, depended on here with compileOnly: the phone apps
 * supply the real classes, the desktop its stand-ins, and the signatures
 * match. The same goes for Compose and the network libraries: compileOnly
 * here, the platform's own copies at run time (AndroidX Compose and the
 * phone's Ktor/OkHttp on Android, Compose Multiplatform and the desktop's
 * Ktor/OkHttp on the desktop), so nothing is bundled twice.
 */

/*
 * NewPipeExtractor as :core strips it (see core/build.gradle.kts): the jar
 * resolved on its own, Utils.class left out because jvmMain/java carries
 * the patched copy. Made here, not taken from :core, so this module does
 * not depend on the module that depends on it.
 */
val newPipeExtractorRaw: Configuration by configurations.creating {
    isTransitive = false
    isCanBeConsumed = false
}
dependencies {
    newPipeExtractorRaw("com.github.TeamNewPipe:NewPipeExtractor:v0.26.3")
}
val newPipeStripped = tasks.register<org.gradle.api.tasks.bundling.Jar>("stripNewPipeExtractorUtils") {
    archiveFileName.set("NewPipeExtractor-v0.26.3-noutils.jar")
    destinationDirectory.set(layout.buildDirectory.dir("stripped-libs"))
    from(newPipeExtractorRaw.elements.map { jars -> jars.map { zipTree(it.asFile) } }) {
        exclude("org/schabi/newpipe/extractor/utils/Utils.class")
        exclude("org/schabi/newpipe/extractor/utils/Utils\$*.class")
    }
}

// The Java sources (NewPipe's Utils) compile at the same target as the Kotlin:
// without this, compileJava takes the running JDK's target (21 on CI) and the
// Kotlin/Java target check fails the build before anything compiles.
tasks.withType<JavaCompile>().configureEach {
    sourceCompatibility = "17"
    targetCompatibility = "17"
}

kotlin {
    jvm {
        withJava()
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
    sourceSets {
        commonMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
        }
        jvmMain.dependencies {
            compileOnly(project(":platform-api"))
            // Plugin-managed Compose (CMP 1.12.2). This jar runs on the phone too, so
            // the Android apps' Compose BOM is the matching AndroidX generation
            // (2026.09.00: Compose 1.12.1, Material3 1.4.0 — see app/build.gradle.kts):
            // code compiled against a newer Compose than the phone runs calls classes
            // it does not have. Do not pin these down separately; they move together.
            compileOnly(compose.ui)
            compileOnly(compose.foundation)
            compileOnly(compose.material3)
            compileOnly(compose.animation)
            compileOnly(compose.materialIconsExtended)
            compileOnly("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            compileOnly("io.ktor:ktor-client-core:3.5.2")
            compileOnly("io.ktor:ktor-client-okhttp:3.5.2")
            compileOnly("io.ktor:ktor-client-content-negotiation:3.5.2")
            compileOnly("io.ktor:ktor-serialization-kotlinx-json:3.5.2")
            compileOnly("com.squareup.okhttp3:okhttp:5.3.2")
            compileOnly("com.squareup.okio:okio:3.17.0")
            compileOnly("org.json:json:20240303")
            compileOnly("com.google.code.findbugs:jsr305:3.0.2")
            // Stream resolution's helper (Utils.java, in jvmMain/java), against
            // stripped NewPipeExtractor: two definitions of Utils cannot both ship.
            compileOnly(files(newPipeStripped))
        }
        jvmTest.dependencies {
            implementation("junit:junit:4.13.2")
        }
    }
}
