plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}

kotlin {
    jvm {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }

    // Verified in CI: JVM only (Android and desktop consume the JVM artifact).
    // Enable the rest on a Mac with: ./gradlew :core:allTests -PallTargets=true
    if (findProperty("allTargets") == "true") {
        iosArm64()
        iosSimulatorArm64()
        macosArm64()
        linuxX64()
        mingwX64()
        js(IR) { nodejs() }
    }

    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

// CLI: ./gradlew :core:cli --args="validate truth/img3-us-four-players.json"
tasks.register<JavaExec>("cli") {
    val main = kotlin.jvm().compilations["main"]
    dependsOn("jvmMainClasses")
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set("scorecard.MainKt")
    workingDir = rootProject.projectDir
}

// One runnable file for the HTTP service: ./gradlew :core:serviceJar && java -jar core/build/libs/scorecard-service.jar serve 8080
tasks.register<Jar>("serviceJar") {
    val main = kotlin.jvm().compilations["main"]
    dependsOn("jvmMainClasses")
    archiveFileName.set("scorecard-service.jar")
    manifest { attributes["Main-Class"] = "scorecard.MainKt" }
    from(main.output.allOutputs)
    from({ main.runtimeDependencyFiles.filter { it.name.endsWith(".jar") }.map { zipTree(it) } })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/versions/**/module-info.class", "module-info.class")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}
