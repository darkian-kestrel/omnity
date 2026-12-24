plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

/*
 * Compile-time stand-ins for the platform pieces the shared code in :shared
 * reaches for: the few android.* classes the moved files use, core's
 * BuildConfig, and the phone-only interface pieces (glass, haptics, the
 * Material look's transport) that the shared interface files call.
 *
 * Nothing here ships: :shared depends on this project with compileOnly, so
 * these classes are on its compile classpath only. At run time the Android
 * apps supply the real android.* classes and their own glass/haptics, and
 * the desktop app supplies its shims (desktop/src/shim), whose signatures
 * match the ones here. Keep the signatures identical on both runtimes.
 */
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(compose.ui)
    implementation(compose.foundation)
    implementation(compose.material3)
    implementation(compose.animation)
}
