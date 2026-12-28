plugins { alias(libs.plugins.kotlin.jvm) }

kotlin { jvmToolchain(17) }

dependencies {
    implementation(libs.bouncycastle)
    testImplementation(libs.junit)
}

tasks.test {
    testLogging { events("passed", "failed", "skipped"); showStandardStreams = true }
    systemProperty("sima.vectors", rootProject.file("docs/vectors.json").path)
}
