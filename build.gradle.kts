plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// Windows still limits paths to 260 characters. When the checkout sits in a deep folder,
// pass -PsimaBuildRoot=<short path> and build output goes there instead.
providers.gradleProperty("simaBuildRoot").orNull?.let { root ->
    allprojects { layout.buildDirectory.set(file("$root/${if (path == ":") "root" else name}")) }
}
