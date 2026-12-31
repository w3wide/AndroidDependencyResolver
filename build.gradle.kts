import com.vanniktech.maven.publish.SonatypeHost
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.1.10"
    kotlin("plugin.serialization") version "2.1.10"
    id("com.vanniktech.maven.publish") version "0.30.0"
}

group = "com.w3wide"
version = "0.1.0-SNAPSHOT" // x-release-please-version

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

dependencies {
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")

    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.1")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}

tasks.test {
    useJUnitPlatform()
    val runLive = project.findProperty("runLiveTests")?.toString()?.toBoolean() == true
    systemProperty("runLiveTests", runLive.toString())
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = runLive
    }
}

mavenPublishing {
    publishToMavenCentral(SonatypeHost.CENTRAL_PORTAL)
    if (project.hasProperty("signingInMemoryKey")) {
        signAllPublications()
    }

    coordinates("com.w3wide", "android-dependency-resolver", version.toString())

    pom {
        name.set("AndroidDependencyResolver")
        description.set("Lightweight, Android-first Kotlin/JVM Maven & Gradle Module Metadata (.module + .pom) dependency resolver and downloader.")
        inceptionYear.set("2027")
        url.set("https://github.com/w3wide/AndroidDependencyResolver")
        licenses {
            license {
                name.set("MIT License")
                url.set("https://opensource.org/licenses/MIT")
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("w3wide")
                name.set("w3wide")
                url.set("https://github.com/w3wide")
            }
        }
        scm {
            url.set("https://github.com/w3wide/AndroidDependencyResolver")
            connection.set("scm:git:git://github.com/w3wide/AndroidDependencyResolver.git")
            developerConnection.set("scm:git:ssh://git@github.com/w3wide/AndroidDependencyResolver.git")
        }
    }
}
