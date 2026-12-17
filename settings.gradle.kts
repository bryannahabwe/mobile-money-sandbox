plugins {
    // Downloads a JDK 25 if the machine running Gradle does not have one.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "mobile-money-sandbox"

include("payments-api", "provider-simulator")
