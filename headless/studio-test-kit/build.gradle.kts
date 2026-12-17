plugins { `java-library` }
dependencies {
    api(project(":studio-generator"))
    api(platform("org.junit:junit-bom:6.1.3"))
    api("org.junit.jupiter:junit-jupiter-api")
    testRuntimeOnly(project(":studio-bundled-packs"))
}

// A closed classpath for the offline acceptance runner. Never load a pack as executable code.
tasks.register<Sync>("acceptanceLibraries") {
    from(tasks.jar, configurations.runtimeClasspath)
    into(layout.buildDirectory.dir("acceptance-lib"))
}
