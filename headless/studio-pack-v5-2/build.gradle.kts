import groovy.json.JsonSlurper

plugins { `java-library` }

val metadata = JsonSlurper().parseText(providers.fileContents(layout.projectDirectory.file(
    "src/main/resources/studio/metapack/V5.2.1/metapack.json")).asText.get()) as Map<*, *>
version = metadata["packVersion"] as String
val packId = metadata["id"] as String
val previous = rootProject.file("studio-pack-v5-release/src")

// Keep all release-specific resources in src. Anything defined there replaces the shared file.
val sharedResources = tasks.register<Sync>("prepareCatalogue") {
    // Capture only the directory in the exclusion predicate, so Gradle can cache the task graph.
    val releaseResources = layout.projectDirectory.dir("src/main/resources/studio/metapack/$packId")
    inputs.dir(releaseResources)
    from(previous.resolve("main/resources/studio/metapack/V5.1.0")) {
        include("library/**", "templates/**")
        exclude { !it.isDirectory && releaseResources.file(it.path).asFile.isFile }
        into("studio/metapack/$packId")
        filteringCharset = "UTF-8"
        filesMatching("**/component-meta_en_GB.json") {
            filter { line: String -> line.replace("\"V5.1.0\"", "\"V5.2.1\"")
                .replace("/ikasaneip-5.1.0/", "/ikasaneip-5.2.1/") }
        }
    }
    into(layout.buildDirectory.dir("generated/resources/catalogue"))
}
sourceSets.main { resources.srcDir(sharedResources) }

dependencies { testImplementation(project(":studio-test-kit")) }
val sharedTests = tasks.register<Sync>("prepareFixtureSources") {
    from(previous.resolve("test/java")) { exclude("**/MigrationFixtureTest.java") }
    into(layout.buildDirectory.dir("generated/sources/test"))
}
sourceSets.test { java.srcDir(sharedTests) }
tasks.withType<Test>().configureEach { systemProperty("studio.v5.pack", packId) }
tasks.processTestResources {
    from(previous.resolve("test/resources")) { include("processing/**", "rollback/**") }
}

// The normal contract runs with just this pack. Only the upgrade test needs the previous release.
val migrationPacks = configurations.create("migrationPacks")
dependencies { migrationPacks(project(":studio-pack-v5-release")) }
val migrationTest = tasks.register<Test>("generateMigrationFixtures") {
    description = "Preview, apply and restore a 5.1.0 reactor, then export the upgraded 5.2.1 reactor."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath + migrationPacks
    filter { includeTestsMatching("*MigrationFixtureTest") }
    inputs.files(rootProject.fileTree("../ikasan-studio-ancillary/ikasan-studio-project-archetype/src/main/resources/archetype-resources") {
        include("pom.xml", "jar/pom.xml", "distribution/pom.xml")
    })
    systemProperty("studio.v5.pack", "V5.1.0")
}
tasks.test {
    exclude("**/MigrationFixtureTest.class")
    dependsOn(migrationTest)
}

apply(from = rootProject.file("gradle/ikasan5-fixtures.gradle.kts"))
