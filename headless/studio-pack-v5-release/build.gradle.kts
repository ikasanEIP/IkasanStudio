import groovy.json.JsonSlurper

plugins { `java-library` }

// Released Ikasan 5 adapter, included in normal plugin and CLI distributions.
val metadata = JsonSlurper().parseText(providers.fileContents(layout.projectDirectory.file(
    "src/main/resources/studio/metapack/V5.1.0/metapack.json")).asText.get()) as Map<*, *>
version = metadata["packVersion"] as String

dependencies { testImplementation(project(":studio-test-kit")) }

// Keep the ordinary pack contracts isolated; only migration rehearsals load older packs.
val migrationPacks = configurations.create("migrationPacks")
dependencies {
    migrationPacks(project(":studio-pack-v3"))
    migrationPacks(project(":studio-pack-v4"))
}
tasks.named<Test>("test") { exclude("**/MigrationFixtureTest.class") }
tasks.register<Test>("generateMigrationFixtures") {
    description = "Rehearse V3/V4 to V5 model migration and export generated applications."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath + migrationPacks
    filter { includeTestsMatching("*MigrationFixtureTest") }
}

apply(from = rootProject.file("gradle/ikasan5-fixtures.gradle.kts"))
