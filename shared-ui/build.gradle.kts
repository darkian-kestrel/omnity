plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

/*
 * The interface pieces only the phone and the desktop draw: the bottom dock,
 * the side rail, the player's transport buttons and the tips they anchor.
 * They were the phone app's own before the :shared migration, and they
 * reach for the phone-only platform
 * pieces declared in :platform-api (glass, haptics, the Material look's
 * transport and echo clock, the system-bar insets, the cover flight's
 * dismiss), which the phone supplies in :app and the desktop in its shim.
 *
 * They sit in their own module, not in :shared, because :shared is linked into
 * the TV and watch apps through :core (see core/build.gradle.kts), and those
 * apps draw chrome of their own and supply none of the phone's pieces: with
 * the dock and buttons in :shared, a TV or watch release retained them (the
 * phone's keep rules keep every com.darkian.omnity class) while their glass,
 * haptics and the rest were nowhere on the classpath, and R8 failed the build
 * on the missing classes. The phone and desktop apps depend on this module
 * directly; :core does not, so TV and watch never link it.
 *
 * The platform pieces and Compose are compileOnly here, exactly as in
 * :shared: against :platform-api's declarations and AndroidX's jvmstubs of
 * the apps' Compose generation (BOM 2026.03.01), with each app supplying the
 * real classes at run time. The data types these files draw from (settings,
 * translations, page motion) are :shared's, depended on with api.
 */
kotlin {
    jvm {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
    sourceSets {
        commonMain.dependencies {
            api(project(":shared"))
        }
        jvmMain.dependencies {
            compileOnly(project(":platform-api"))
            compileOnly("androidx.compose.ui:ui-jvmstubs:1.10.6")
            compileOnly("androidx.compose.foundation:foundation-jvmstubs:1.10.6")
            compileOnly("androidx.compose.foundation:foundation-layout-jvmstubs:1.10.6")
            compileOnly("androidx.compose.animation:animation-jvmstubs:1.10.6")
            compileOnly("androidx.compose.animation:animation-core-jvmstubs:1.10.6")
            compileOnly("androidx.compose.material3:material3-jvmstubs:1.4.0")
            compileOnly("org.jetbrains.compose.material:material-icons-extended-desktop:1.7.3")
            compileOnly("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
        }
    }
}
