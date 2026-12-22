import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

// The screens and the logic, which the Android app compiles as well.
sourceSets.main {
    kotlin.srcDir("../shared/src/kotlin")
    resources.srcDir("../shared/src/resources")
}

val composeVersion = "1.13.0"

dependencies {
    implementation(project(":core"))
    implementation("org.jetbrains.compose.desktop:desktop:$composeVersion")
    implementation("org.jetbrains.compose.material3:material3:$composeVersion")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("org.jmdns:jmdns:3.6.5")
    runtimeOnly("org.slf4j:slf4j-nop:2.0.20")

    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.compose.ui:ui-test:$composeVersion")
    testImplementation("io.grpc:grpc-okhttp:1.86.0")
    testImplementation("io.grpc:grpc-protobuf-lite:1.86.0")
    testImplementation("io.grpc:grpc-stub:1.86.0")
    testImplementation("com.google.protobuf:protobuf-javalite:4.37.1")
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "failed", "skipped"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// Each system needs its own drawing library. All jars for one system end up in build/libs-<system>,
// from where tools/package_desktop.sh makes the installers.
val main = "biz.qbsystems.droidthings.MainKt"
tasks.jar { manifest { attributes("Main-Class" to main) } }

for (system in listOf("linux", "windows")) {
    val native = configurations.create("${system}Runtime") {
        extendsFrom(configurations.runtimeClasspath.get())
        isCanBeConsumed = false
        attributes {
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
            attribute(TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE, objects.named(TargetJvmEnvironment.STANDARD_JVM))
            attribute(KotlinPlatformType.attribute, KotlinPlatformType.jvm)
        }
    }
    // The default jar has the drawing library for all systems, which is 45 MB.
    native.resolutionStrategy.eachDependency {
        if (requested.name == "skiko-awt-runtime-all") {
            useTarget("org.jetbrains.skiko:skiko-awt-runtime-$system-x64:${requested.version}")
            because("only $system is packaged")
        }
    }
    tasks.register<Sync>("${system}Libs") {
        dependsOn(native)
        from(tasks.jar)
        // Two publishers use the same file names, so the group goes in front.
        for (artifact in native.incoming.artifacts.resolvedArtifacts.get()) {
            val group = (artifact.id.componentIdentifier as? ModuleComponentIdentifier)?.group
            from(artifact.file) { if (group != null) rename { "$group.$it" } }
        }
        into(layout.buildDirectory.dir("libs-$system"))
    }
}

tasks.register<JavaExec>("run") {
    mainClass = main
    classpath = sourceSets.main.get().output + configurations["linuxRuntime"]
}
