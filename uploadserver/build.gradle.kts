plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
    alias(libs.plugins.dokka)
    id("maven-publish")
}

android {
    namespace = "com.jimmyhodgson.uploadserver"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        minSdk = 24
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    lint {
        abortOnError = true
        warningsAsErrors = true
        disable += "GradleDependency"
    }

    publishing {
        singleVariant("release") { withSourcesJar() }
    }
}

kotlin {
    explicitApi()
}

ktlint {
    version.set("2.0.0")
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
}

dokka {
    dokkaPublications.html { failOnWarning.set(true) }
    dokkaSourceSets.configureEach { reportUndocumented.set(true) }
}

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "com.github.JimmyHodgson.UploadServer"
            artifactId = "uploadserver"
            version = providers.environmentVariable("VERSION")
                .getOrElse("0.1.0-SNAPSHOT")
            pom {
                licenses {
                    license {
                        name.set("Mozilla Public License 2.0")
                        url.set("https://mozilla.org/MPL/2.0/")
                    }
                }
            }
            afterEvaluate { from(components["release"]) }
        }
    }
}

dependencies {
    api(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
