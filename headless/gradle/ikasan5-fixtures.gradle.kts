// The two release adapters run the same checks on separate, single-pack classpaths.
val sourceSets = extensions.getByType<SourceSetContainer>()

interface FixtureServices {
    @get:Inject val fileSystem: FileSystemOperations
}

fun Test.exportFixture(property: String, directory: String) {
    val destination = layout.buildDirectory.dir(directory)
    outputs.dir(destination)
    // Capture Gradle's file service and the output directory, never the project or script.
    val fileOps = objects.newInstance<FixtureServices>().fileSystem
    doFirst { fileOps.delete { delete(destination) } }
    systemProperty("studio.v5.$property", destination.get().asFile.absolutePath)
}

tasks.named<Test>("generateMigrationFixtures") {
    exportFixture("migration", "migration-fixtures")
}

// Export a real generated application for Maven/JDK 25 checks without changing sample projects.
tasks.register<Test>("generateCompatibilityFixture") {
    description = "Render the Ikasan 5 release compilation fixture (does not start flows)."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    filter { includeTestsMatching("*DevelopmentFixtureTest") }
    exportFixture("fixture", "compatibility-fixture")
}

// Deliberately compile-only: these fixtures contain business TODOs and endpoint placeholders.
tasks.register<Test>("generateComponentCoverageFixture") {
    description = "Render every V5 runtime component and its flow test for compilation coverage."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    filter { includeTestsMatching("*ComponentCoverageTest") }
    exportFixture("components", "component-coverage-fixture")
}

// Nine isolated apps: real local transport runtime verification is an explicit Maven/JDK 25 gate.
tasks.register<Test>("generateRuntimeTransportFixtures") {
    description = "Render local JMS, SMTP, FTP and SFTP runtime scenarios."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    filter { includeTestsMatching("*RuntimeTransportFixtureTest") }
    exportFixture("transports", "runtime-transports")
}

// Intentional transaction failures are separate from success-only generated scenarios.
tasks.register<Test>("generateRollbackFixtures") {
    description = "Render local JMS, FTP and SFTP transaction rollback and retry scenarios."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    filter { includeTestsMatching("*RollbackFixtureTest") }
    exportFixture("rollback", "rollback-fixtures")
}

tasks.register<Test>("generateProcessingFixtures") {
    description = "Render live V5 routing, filtering, splitting, translation and Jakarta XML scenarios."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    filter { includeTestsMatching("*ProcessingFixtureTest") }
    exportFixture("processing", "processing-fixtures")
}

tasks.register<Test>("generateInputFixtures") {
    description = "Render V5 timer-only and local-file input scenarios, including transparent debug components."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    filter { includeTestsMatching("*InputFixtureTest") }
    exportFixture("inputs", "input-fixtures")
}

// Real application and flow test module boundaries, using the checked-in archetype POMs.
val reactorPomFiles = listOf("pom.xml", "jar/pom.xml", "distribution/pom.xml").map {
    rootProject.file("../ikasan-studio-ancillary/ikasan-studio-project-archetype/src/main/resources/archetype-resources/$it")
}
tasks.named<Test>("test") { inputs.files(reactorPomFiles) }
tasks.register<Test>("generateReactorFixture") {
    description = "Render the actual archetype reactor with a runnable V5 flow test."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    filter { includeTestsMatching("*ReactorFixtureTest") }
    inputs.files(reactorPomFiles)
    exportFixture("reactor", "reactor-fixture")
}
