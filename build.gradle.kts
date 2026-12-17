plugins {
    id("org.springframework.boot") version "4.2.0" apply false
}

subprojects {
    apply(plugin = "java")

    group = "io.github.bryannahabwe"
    version = "1.0.0"

    repositories { mavenCentral() }

    extensions.configure<JavaPluginExtension> {
        toolchain { languageVersion = JavaLanguageVersion.of(25) }
    }

    dependencies {
        "implementation"(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
    }

    tasks.withType<JavaCompile> {
        options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing,-serial", "-Werror"))
    }

    tasks.withType<Test> {
        useJUnitPlatform()
        testLogging { events("passed", "failed", "skipped") }
    }
}
