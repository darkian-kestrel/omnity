plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

/*
 * Compile-time stand-ins for the platform pieces the shared code in :shared
 * and :shared-ui reaches for: the few android.* classes the moved files use,
 * core's BuildConfig, and the phone-only interface pieces (glass, haptics,
 * the Material look's transport) that the :shared-ui interface files call.
 *
 * Nothing here ships: :shared and :shared-ui depend on this project with
 * compileOnly, so these classes are on their compile classpaths only. At
 * run time the Android apps supply the real android.* classes, the phone
 * its own glass/haptics, and the desktop app its shims (desktop/src/shim),
 * whose signatures match the ones here. Keep the signatures identical on
 * both runtimes.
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
