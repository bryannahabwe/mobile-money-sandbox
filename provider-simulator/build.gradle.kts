plugins {
    application
}

dependencies {
    implementation("tools.jackson.core:jackson-databind")
}

application { mainClass = "io.github.bryannahabwe.momo.simulator.ProviderSimulator" }
distributions { main { distributionBaseName = "simulator" } }
tasks.installDist { into(layout.buildDirectory.dir("dist")) }
