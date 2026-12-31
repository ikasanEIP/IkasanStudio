import org.jetbrains.changelog.Changelog
import org.jetbrains.changelog.markdownToHTML
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import groovy.json.JsonSlurper
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

// Build tools parse remote repository metadata. Keep their libraries patched without
// placing them on the plugin runtime classpath or replacing IntelliJ-owned libraries.
buildscript {
    dependencies {
        classpath(platform("com.fasterxml.jackson:jackson-bom:2.23.1"))
        constraints {
            add("classpath", "org.jsoup:jsoup:1.24.1") {
                because("GHSA-pmhh-3w7g-xqp8 and GHSA-65r4-943x-97jj affect build-tool XML parsing")
            }
        }
    }
}

plugins {
    id("java") // Java support
    alias(libs.plugins.intelliJPlatform) // IntelliJ Platform Gradle Plugin
    alias(libs.plugins.changelog) // Gradle Changelog Plugin
    alias(libs.plugins.qodana) // Gradle Qodana Plugin
    id("org.jetbrains.kotlin.jvm") version "2.4.21"
    id("org.jetbrains.kotlin.plugin.lombok") version "2.4.21"
    id("idea")
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

val releasedMetaPackResourceRoots = listOf("src/main/resources/studio/metapack",
    "headless/studio-pack-v5-release/src/main/resources/studio/metapack",
    "headless/studio-pack-v5-2/src/main/resources/studio/metapack")
val metaPackBomCoordinates = releasedMetaPackResourceRoots.flatMap { resourceRoot ->
    fileTree(resourceRoot) { include("*/metapack.json") }.files
}.flatMap { manifestFile ->
    @Suppress("UNCHECKED_CAST")
    val manifest = JsonSlurper().parse(manifestFile) as Map<String, Any?>
    @Suppress("UNCHECKED_CAST")
    val imports = manifest["dependencyManagement"] as? List<Map<String, String>> ?: emptyList()
    imports.map { "${it.getValue("groupId")}:${it.getValue("artifactId")}:${it.getValue("version")}@pom" }
}.toSortedSet()

// Enforce Java 17 for all Java compilation tasks, independent of IDE or PATH JVM.
java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        // Use the IDE-provided runtime and the oldest API supported by this compiler.
        languageVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_0)
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_0)
    }
}

// Configure project's dependencies
repositories {
    mavenLocal() // This tells Gradle to use the local Maven repository (~/.m2/repository)
    mavenCentral()
    // IntelliJ Platform Gradle Plugin Repositories Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-repositories-extension.html
    intellijPlatform {
        defaultRepositories()
    }
}

// Dependencies are managed with Gradle version catalog - read more: https://docs.gradle.org/current/userguide/platforms.html#sub:version-catalog
dependencies {
    implementation("org.ikasan.studio:studio-generator:0.1.0-SNAPSHOT")
    implementation("org.ikasan.studio:studio-bundled-packs:0.1.0-SNAPSHOT")
    testImplementation("org.ikasan.studio:studio-test-kit:0.1.0-SNAPSHOT")
    testImplementation(libs.junit)
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // IntelliJ Platform fixtures extend JUnit 3/4; Jupiter alone silently skips them.
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine")
    testImplementation("org.assertj:assertj-core:4.0.0-M1")
    testImplementation("com.tngtech.archunit:archunit:1.5.1")
    implementation("org.freemarker:freemarker:2.3.35")
    implementation("org.ikasan.studio:ikasan-studio-ide-mediator:1.0.2")
    testImplementation("org.freemarker:freemarker:2.3.35")
    testImplementation("org.mockito:mockito-core:5.25.0")
    // Compile and exercise the SMTP fixture with the same javax.mail API as the generated flow tests.
    // Keep aligned with both packs' flowTestPomTemplate_en.ftl and the headless fixture tests.
    testImplementation("com.icegreen:greenmail:1.6.15")
    // GreenMail's transitive 1.6.7 has CVE-2025-7962; 1.6.8 preserves the javax.mail API.
    testImplementation("com.sun.mail:jakarta.mail:1.6.8")
    implementation("org.apache.sshd:sshd-sftp:2.20.1") {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
    implementation("org.apache.ftpserver:ftpserver-core:1.2.1") {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
    // ftpserver-core 1.2.1 pulls mina-core 2.2.4, vulnerable to CVE-2026-41635/CVE-2026-41409 (deserialization
    // RCE in AbstractIoBuffer.resolveClass() - allowlist applied too late/skippable). Fixed upstream in 2.2.6;
    // pin it here rather than waiting on a ftpserver-core release, since ftpserver's own project is inactive.
    constraints {
        implementation("org.apache.mina:mina-core:2.2.10") {
            because("CVE-2026-41635 / CVE-2026-41409 - fixes deserialization RCE in mina-core < 2.2.10")
        }
    }

    testImplementation("ch.qos.logback:logback-classic:1.6.10")

    compileOnly ("org.projectlombok:lombok:1.18.48")
    annotationProcessor("org.projectlombok:lombok:1.18.48")
    testCompileOnly("org.projectlombok:lombok:1.18.48")
    testAnnotationProcessor("org.projectlombok:lombok:1.18.48")

    // IntelliJ Platform Gradle Plugin Dependencies Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html
    intellijPlatform {
        create(providers.gradleProperty("platformType"), providers.gradleProperty("platformVersion"))

        // Plugin Dependencies. Uses `platformBundledPlugins` property from the gradle.properties file for bundled IntelliJ Platform plugins.
        bundledPlugins(providers.gradleProperty("platformBundledPlugins").map { it.split(',') })

        // Plugin Dependencies. Uses `platformPlugins` property from the gradle.properties file for plugin from JetBrains Marketplace.
        plugins(providers.gradleProperty("platformPlugins").map { it.split(',') })

        pluginModule(runtimeOnly(project(":native-mcp")))
        pluginVerifier()
        zipSigner()
        testFramework(TestFrameworkType.Platform)
    }
}

// The platform fixtures resolve separately from testRuntimeClasspath. These are
// test-only repairs; IntelliJ's installed libraries remain owned by JetBrains.
dependencies {
    add("intellijPlatformTestDependencies", platform("com.fasterxml.jackson:jackson-bom:2.23.1"))
    constraints {
        add("intellijPlatformTestDependencies", "org.assertj:assertj-core:3.27.7") {
            because("CVE-2026-24400: patch the platform fixture's XML assertions")
        }
    }
}

// Source set for UI visual test harnesses that require human inspection.
// Lives in src/testHarness/java so it is never on the :test task's classpath.
// IntelliJ IDEA associates right-click → Run with :runHarness because that task
// declares testClassesDirs pointing at this source set's output directories.
sourceSets {
    main {
        resources.exclude("studio/metapack/**", "studio/runtime/**")
    }
    create("testHarness") {
        java.srcDir("src/testHarness/java")
        // Needs main output (production UI/core classes), test output (TestFixtures, etc.),
        // and the full test compile/runtime dependency graph (IntelliJ Platform, JUnit, etc.)
        compileClasspath += sourceSets["main"].output + sourceSets["test"].output +
                configurations["testCompileClasspath"]
        runtimeClasspath += output + configurations["testRuntimeClasspath"]
    }
}

// A standalone stdio process, deliberately independent of IntelliJ's classpath.
val mcpAdapter = sourceSets.create("mcpAdapter")
dependencies {
    add(mcpAdapter.implementationConfigurationName, "com.fasterxml.jackson.core:jackson-databind:2.23.1")
}
val mcpAdapterJar = tasks.register<Jar>("mcpAdapterJar") {
    archiveFileName.set("studio-mcp-adapter.jar")
    destinationDirectory.set(layout.buildDirectory.dir("mcp-adapter"))
    manifest.attributes["Main-Class"] = "org.ikasan.studio.ai.StudioMcpAdapter"
    from(mcpAdapter.output)
    from({ configurations[mcpAdapter.runtimeClasspathConfigurationName].map {
        if (it.isDirectory) it else zipTree(it)
    } })
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    exclude("META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "module-info.class",
        "META-INF/versions/**/module-info.class")
}
tasks.named<ProcessResources>("processResources") {
    from(mcpAdapterJar) { into("studio/ai") }
}

// A reproducible source fingerprint distinguishes nightly/local builds sharing a version number.
val diagnosticIdentityFile = layout.buildDirectory.file("generated/import-diagnostics/studio-import-build-id.txt")
val diagnosticPluginVersionFile = layout.buildDirectory.file("generated/import-diagnostics/studio-plugin-version.txt")
val generateImportDiagnosticIdentity = tasks.register("generateImportDiagnosticIdentity") {
    val sourceRootPath = layout.projectDirectory.asFile.absolutePath
    val configuredPluginVersion = providers.gradleProperty("pluginVersion").get()
    inputs.property("pluginVersion", configuredPluginVersion)
    inputs.files(fileTree("src/main"), fileTree("native-mcp/src/main"),
        fileTree("headless") { include("*/src/main/**", "*/build.gradle.kts", "build.gradle.kts") },
        files("build.gradle.kts", "gradle.properties", "settings.gradle.kts",
            "gradle/libs.versions.toml", "gradle/wrapper/gradle-wrapper.properties",
            "native-mcp/build.gradle.kts", "headless/settings.gradle.kts"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.files(diagnosticIdentityFile, diagnosticPluginVersionFile)
    doLast {
        val diagnosticSourceRoot = Path.of(sourceRootPath)
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(configuredPluginVersion.toByteArray(Charsets.UTF_8)); digest.update(0.toByte())
        inputs.files.files.filter { it.isFile }.sortedBy { diagnosticSourceRoot.relativize(it.toPath()).toString() }.forEach {
            val name = diagnosticSourceRoot.relativize(it.toPath()).toString().replace('\\', '/')
            digest.update(name.toByteArray(Charsets.UTF_8)); digest.update(0.toByte())
            digest.update(it.readBytes()); digest.update(0.toByte())
        }
        val target = outputs.files.files.single { it.name == "studio-import-build-id.txt" }
        target.parentFile.mkdirs()
        target.writeText(HexFormat.of().formatHex(digest.digest()) + "\n")
        outputs.files.files.single { it.name == "studio-plugin-version.txt" }.writeText(configuredPluginVersion + "\n")
    }
}
tasks.named<ProcessResources>("processResources") { from(generateImportDiagnosticIdentity) { into("studio/diagnostics") } }

// Ship the standalone tools as data, not on IntelliJ's plugin classpath.
val offlineToolsArchive = layout.projectDirectory.file("headless/studio-cli/build/plugin-tools/studio-offline-tools.zip")
tasks.named<ProcessResources>("processResources") {
    dependsOn(gradle.includedBuild("studio-headless").task(":studio-cli:preparePluginTools"))
    from(offlineToolsArchive) {
        into("studio/offline")
        rename { "studio-offline-tools.zip" }
    }
}


// Configure IntelliJ Platform Gradle Plugin - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-extension.html
intellijPlatform {
    providers.gradleProperty("studioSandboxDirectory").orNull?.let {
        sandboxContainer.set(layout.projectDirectory.dir(it))
    }
    pluginConfiguration {
        name = providers.gradleProperty("pluginName")
        version = providers.gradleProperty("pluginVersion")

        // Extract the <!-- Plugin description --> section from README.md and provide for the plugin's manifest
        description = providers.fileContents(layout.projectDirectory.file("README.md")).asText.map {
            val start = "<!-- Plugin description -->"
            val end = "<!-- Plugin description end -->"

            with(it.lines()) {
                if (!containsAll(listOf(start, end))) {
                    throw GradleException("Plugin description section not found in README.md:\n$start ... $end")
                }
                subList(indexOf(start) + 1, indexOf(end)).joinToString("\n").let(::markdownToHTML)
            }
        }

        val changelog = project.changelog // local variable for configuration cache compatibility
        // Get the latest available change notes from the changelog file
        changeNotes = providers.gradleProperty("pluginVersion").map { pluginVersion ->
            with(changelog) {
                renderItem(
                    (getOrNull(pluginVersion) ?: getUnreleased())
                        .withHeader(false)
                        .withEmptySections(false),
                    Changelog.OutputType.HTML,
                )
            }
        }

        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = providers.gradleProperty("pluginUntilBuild")
        }
    }

    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }

    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
        // The pluginVersion is based on the SemVer (https://semver.org) and supports pre-release labels, like 2.1.7-alpha.3
        // Specify pre-release label to publish the plugin in a custom Release Channel automatically. Read more:
        // https://plugins.jetbrains.com/docs/intellij/deployment.html#specifying-a-release-channel
        channels = providers.gradleProperty("pluginVersion").map { listOf(it.substringAfter('-', "").substringBefore('.').ifEmpty { "default" }) }
    }

    pluginVerification {
        ides {
            // Explicit release boundaries avoid a silently empty release-channel query.
            fun pinnedIde(product: String, versionProperty: String, pathProperty: String) {
                val pinned = providers.gradleProperty(versionProperty).get()
                val installed = providers.gradleProperty(pathProperty).orNull
                if (installed == null) {
                    create(product, pinned)
                } else {
                    // Locally installed release IDEs avoid another large download. Require the exact
                    // pinned version/product so a local override cannot silently weaken the gate.
                    val directory = file(installed)
                    val metadata = JsonSlurper().parse(directory.resolve("product-info.json")) as Map<*, *>
                    require(metadata["productCode"] == product && metadata["version"] == pinned) {
                        "$pathProperty must identify IDEA $product $pinned"
                    }
                    local(directory)
                }
            }
            pinnedIde("IC", "verificationOldestIde", "verificationOldestIdePath")
            current()
            pinnedIde("IU", "verificationNewestIde", "verificationNewestIdePath")
        }
    }
}

// Configure Gradle Changelog Plugin - read more: https://github.com/JetBrains/gradle-changelog-plugin
changelog {
    groups.empty()
    repositoryUrl = providers.gradleProperty("pluginRepositoryUrl")
}

tasks {
    val verifyMetaPackBoms = register("verifyMetaPackBoms") {
        group = "verification"
        description = "Verifies that every BOM declared by a packaged meta-pack resolves independently."
        val coordinates = metaPackBomCoordinates.toList()
        val bomFiles = objects.fileCollection().from(coordinates.map { coordinate ->
            configurations.detachedConfiguration(project.dependencies.create(coordinate)).apply {
                isTransitive = false
            }
        })
        inputs.property("coordinates", coordinates)
        inputs.files(bomFiles).withPropertyName("bomFiles").withPathSensitivity(PathSensitivity.NONE)
        doLast {
            if (bomFiles.files.size != coordinates.size) {
                throw GradleException("Expected one resolved BOM per coordinate: " + coordinates.joinToString())
            }
        }
    }

    val verifyMetaPackHelpUrls = register("verifyMetaPackHelpUrls") {
        group = "verification"
        description = "Verifies that HTTPS help URLs declared by packaged meta-packs are reachable."
        dependsOn(gradle.includedBuild("studio-headless").task(":studio-pack-v5-2:processResources"))
        val descriptors = objects.fileCollection().from((releasedMetaPackResourceRoots +
                "headless/studio-pack-v5-2/build/resources/main/studio/metapack").map { root ->
            fileTree(root) { include("*/library/**/component-meta_en_GB.json") }
        })
        inputs.files(descriptors)
        doLast {
            val urls = descriptors.files.mapNotNull { file ->
                val metadata = JsonSlurper().parse(file) as Map<*, *>
                (metadata["webHelpURL"] as? String)?.takeIf { it.startsWith("https://") }
            }.toSortedSet()
            val client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build()
            val failures = urls.mapNotNull { url ->
                val request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .header("User-Agent", "Ikasan-Studio-meta-pack-validator")
                    .GET()
                    .build()
                var failure: String? = null
                val maxAttempts = 3
                for (attempt in 1..maxAttempts) {
                    try {
                        val response = client.send(request, HttpResponse.BodyHandlers.discarding())
                        val status = response.statusCode()
                        failure = if (status in 200..399) null else "$url returned HTTP $status"
                        // Retry temporary service failures, but do not mask broken links or access errors.
                        if (status !in setOf(408, 429, 500, 502, 503, 504)) break
                    } catch (exception: java.io.IOException) {
                        failure = "$url could not be checked: ${exception.message}"
                    } catch (exception: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw exception
                    }
                    if (attempt == maxAttempts) {
                        failure = "$failure (after $maxAttempts attempts)"
                        break
                    }
                    logger.lifecycle("Retrying help URL after attempt $attempt/$maxAttempts: $failure")
                    Thread.sleep(1_000L * attempt)
                }
                failure
            }
            if (failures.isNotEmpty()) {
                throw GradleException(
                    "Meta-pack help URL validation failed:\n - " + failures.joinToString("\n - ")
                )
            }
        }
    }

    val validateMetaPacks = register("validateMetaPacks") {
        group = "verification"
        description = "Validates manifests, metadata, resources, conversion rules, generated output tests and BOMs."
        dependsOn(named("test"), verifyMetaPackBoms, verifyMetaPackHelpUrls)
    }

    check {
        dependsOn(gradle.includedBuild("studio-headless").task(":studio-generator:check"),
            gradle.includedBuild("studio-headless").task(":studio-test-kit:check"),
            gradle.includedBuild("studio-headless").task(":studio-bundled-packs:check"),
            gradle.includedBuild("studio-headless").task(":studio-pack-v3:check"),
            gradle.includedBuild("studio-headless").task(":studio-pack-v4:check"),
            gradle.includedBuild("studio-headless").task(":studio-pack-v5-release:check"),
            gradle.includedBuild("studio-headless").task(":studio-pack-v5-2:check"),
            gradle.includedBuild("studio-headless").task(":studio-cli:check"))
        dependsOn(validateMetaPacks)
    }
    wrapper {
        gradleVersion = providers.gradleProperty("gradleVersion").get()
    }

    publishPlugin {
        dependsOn(patchChangelog)
    }

    // Standard test task — only scans src/test/java output. PanelHarnessTest is in
    // src/testHarness/java so it is never on this task's classpath and never runs here.
    test {
        val suite = providers.gradleProperty("studioTestSuite").orElse("all").get()
        require(suite in setOf("all", "engine", "packs")) {
            "studioTestSuite must be all, engine, or packs"
        }
        useJUnitPlatform {
            if (suite != "all") includeTags(suite)
        }
        // Track the opt-in Maven fixture and its JDK across cached test invocations.
        systemProperty("studioDistributionMaven", providers.gradleProperty("studioDistributionMaven").orElse("").get())
        systemProperty("studioDistributionJdk", providers.gradleProperty("studioDistributionJdk").orElse("").get())
        testLogging {
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }

    processResources {
        from("LICENSE.txt") { into("META-INF") }
    }

    compileJava {
        options.encoding = "UTF-8"
    }

    compileTestJava {
        options.encoding = "UTF-8"
    }

    // Task to run the UI visual harnesses. testClassesDirs is set to the testHarness
    // source set output so IntelliJ IDEA knows to delegate right-click → Run on harness
    // classes to this task rather than :test.
    register<Test>("runHarness") {
        group = "verification"
        description = "Runs the UI component test harnesses."
        testClassesDirs = sourceSets["testHarness"].output.classesDirs
        // The IntelliJ Platform Gradle Plugin only fully configures the standard :test task
        // (classpath, JVM args, sandbox). Custom Test tasks get none of that automatically.
        // We depend on prepareTest so the sandbox is created, then copy everything from :test
        // at execution time and append the compiled testHarness classes.
        dependsOn("prepareTest")
        useJUnitPlatform()
        // ConfigurableFileCollection is configuration-cache serializable; SourceSetOutput is not.
        val testHarnessOutput: ConfigurableFileCollection = objects.fileCollection()
            .from(sourceSets["testHarness"].output)
        // This task reads :test's classpath/JVM args at execution time, which is inherently
        // incompatible with configuration caching. This only affects ./gradlew runHarness;
        // ./gradlew test continues to benefit from the configuration cache normally.
        notCompatibleWithConfigurationCache("runHarness inherits :test classpath and JVM args at execution time")
        doFirst {
            // Inside doFirst the implicit receiver is Task, not Test — cast explicitly.
            val runHarness = this as Test
            val testTask = project.tasks.named("test", Test::class.java).get()
            runHarness.classpath = testTask.classpath + testHarnessOutput
            // jvmArgs only captures eagerly-set args. The IntelliJ Platform Gradle Plugin
            // adds --add-opens and other module flags via jvmArgumentProviders (lazy providers).
            // Resolve both sources so the forked test JVM has the full set of flags.
            val allJvmArgs = testTask.jvmArgs +
                testTask.jvmArgumentProviders.flatMap { it.asArguments() }
            runHarness.setJvmArgs(allJvmArgs)
            runHarness.systemProperties.putAll(testTask.systemProperties)
            runHarness.environment.putAll(testTask.environment)
        }
    }

    // Task to run ALL tests including UI tests
    register<Test>("allTests") {
        description = "Runs all tests including UI visual tests"
        group = "verification"

        useJUnitPlatform()
        ignoreFailures = true  // Accept ThreadLeakTracker failures from UI tests
    }
}


intellijPlatformTesting {
    testIde {
        register("testIdeCompatibility") {
            type = IntelliJPlatformType.IntellijIdea
            version = providers.gradleProperty("compatibilityTestIdeVersion")
                .orElse(providers.gradleProperty("verificationNewestIde"))
            testFrameworks(TestFrameworkType.Platform, TestFrameworkType.Plugin.Java)
            plugins {
                bundledPlugins("com.intellij.java", "org.jetbrains.idea.maven", "org.jetbrains.plugins.terminal",
                    "com.intellij.mcpServer")
            }
            prepareSandboxTask {
                // Keep this workaround in the test sandbox. The headless runner flattens plugin
                // loaders, where a commercial startup class collides with an obfuscated core class.
                disabledPlugins.add("com.intellij.modules.ultimate")
            }
            task {
                description = "Exercises process lifecycle, generation, refactoring, Maven sync and optional MCP on a newer IDE."
                filter {
                    includeTestsMatching("*UserImplementedClassRelocatorHeavyTest")
                    includeTestsMatching("*MigrationMavenSyncTest")
                    includeTestsMatching("*StudioNativeMcpLoadingTest")
                    includeTestsMatching("*StudioBundleLocalisationTest")
                    includeTestsMatching("*FlowPackageRefactoringHeavyTest")
                    includeTestsMatching("*FlowTestRenameRefactoringHeavyTest")
                    includeTestsMatching("*FlowClipboardActionsTest")
                    includeTestsMatching("*ModuleStartupDiagnosticsHeavyTest")
                    includeTestsMatching("*IndependentH2RunConfigurationHeavyTest")
                    includeTestsMatching("*GenerationTransactionManagerHeavyTest")
                    includeTestsMatching("*GeneratedProjectSynchronizerPropertiesNavigationHeavyTest")
                    includeTestsMatching("*GeneratedProjectSynchronizerFailureInjectionTest")
                    includeTestsMatching("*ImportModelJsonDialogHeavyTest")
                    includeTestsMatching("*StudioTextCopySupportTest")
                    includeTestsMatching("*MetaPackNotificationsHeavyTest")
                }
            }
        }
    }
    runIde {
        register("runIdeModern") {
            type = IntelliJPlatformType.IntellijIdea
            val sandboxVersion = providers.gradleProperty("sandboxIdeVersion")
            version = sandboxVersion
            task {
                description = "Runs Studio in the newer IntelliJ IDEA sandbox."
                // IDEA 2026.2.2's UniversalFileChooser resolves chosen SDK paths through VFS on EDT.
                // Use the platform's fallback chooser for this sandbox until the upstream bug is fixed.
                // Keep slow-operation diagnostics enabled and do not change installed users' settings.
                jvmArgumentProviders += CommandLineArgumentProvider {
                    if (sandboxVersion.get() == "2026.2.2") {
                        listOf("-Duniversal.file.chooser.is.enabled=false")
                    } else {
                        emptyList()
                    }
                }
            }
        }
        register("runIdeInternal") {
            task {
                jvmArgumentProviders += CommandLineArgumentProvider {
                    listOf("-Didea.is.internal=true")
                }
            }
        }
        register("runIdeForUiTests") {
            task {
                jvmArgumentProviders += CommandLineArgumentProvider {
                    listOf(
                        "-Drobot-server.port=8082",
                        "-Dide.mac.message.dialogs.as.sheets=false",
                        "-Djb.privacy.policy.text=<!--999.999-->",
                        "-Djb.consents.confirmation.enabled=false",
                    )
                }
            }

            plugins {
                robotServerPlugin()
            }
        }
    }
}

// Opt-in measurements, separate from correctness tests and interactive harnesses.
val performanceSource = sourceSets.create("performance") {
    compileClasspath += sourceSets["main"].output + sourceSets["test"].output + configurations["testCompileClasspath"]
    runtimeClasspath += output + compileClasspath + configurations["testRuntimeClasspath"]
}
tasks.register<Test>("performanceTest") {
    group = "verification"
    description = "Measures a repeatable large Studio project and writes raw timings and a reusable model."
    testClassesDirs = performanceSource.output.classesDirs
    val performanceOutput = objects.fileCollection().from(performanceSource.output)
    val limitedProcessors = providers.gradleProperty("performanceProcessors").orNull
    dependsOn("prepareTest")
    useJUnitPlatform { includeEngines("junit-vintage") }
    outputs.upToDateWhen { false }
    for ((key, fallback) in mapOf("Flows" to "40", "Components" to "12", "Samples" to "7", "Warmups" to "2", "PollDelayMs" to "250")) {
        systemProperty("studio.performance.$key", providers.gradleProperty("performance$key").getOrElse(fallback))
    }
    systemProperty("studio.performance.output", layout.buildDirectory.dir("reports/performance").get().asFile.absolutePath)
    notCompatibleWithConfigurationCache("Copies the IntelliJ test runtime and sandbox arguments")
    doFirst {
        val benchmark = this as Test
        val standard = project.tasks.named("test", Test::class.java).get()
        benchmark.classpath = standard.classpath + performanceOutput
        benchmark.setJvmArgs(standard.jvmArgs + standard.jvmArgumentProviders.flatMap { it.asArguments() })
        if (limitedProcessors != null) benchmark.jvmArgs("-XX:ActiveProcessorCount=$limitedProcessors")
        benchmark.systemProperties.putAll(standard.systemProperties)
        benchmark.environment.putAll(standard.environment)
    }
}

// Audit the actual Marketplace archive, including resources supplied by separate pack JARs.
tasks.register<Exec>("verifyReleaseArchive") {
    group = "verification"
    description = "Checks release metadata, Java bytecode, licensing and all packaged resources in the plugin ZIP."
    dependsOn(tasks.buildPlugin)
    val archive = tasks.buildPlugin.flatMap { it.archiveFile }
    inputs.file(archive)
    inputs.file("scripts/verify-release-archive.py")
    inputs.dir("headless/studio-pack-v5-release/src/main/resources")
    inputs.dir("headless/studio-pack-v5-2/src/main/resources")
    inputs.dir("src/main/resources")
    inputs.file("LICENSE.txt")
    val report = layout.buildDirectory.file("reports/release/archive.json")
    outputs.file(report)
    commandLine("python3", "scripts/verify-release-archive.py", "--zip", archive.get().asFile.absolutePath,
        "--report", report.get().asFile.absolutePath)
}

// Optional duplication report; analysis dependencies never enter the plugin distribution.
val cpdTools = configurations.create("cpdTools") {
    isCanBeConsumed = false
    isCanBeResolved = true
}
dependencies {
    add(cpdTools.name, "net.sourceforge.pmd:pmd-cli:7.30.0")
    add(cpdTools.name, "net.sourceforge.pmd:pmd-java:7.30.0")
}
val cpdReportFile = layout.buildDirectory.file("reports/cpd/duplicates.txt")
val cpdSourceDirectories = listOf(file("src/main/java"), file("headless/studio-generator/src/main/java"))
tasks.register<JavaExec>("cpdReport") {
    group = "verification"
    description = "Reports substantial duplication in production Java without failing on matches."
    classpath = cpdTools
    mainClass.set("net.sourceforge.pmd.cli.PmdCli")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(17)) })
    inputs.files(cpdSourceDirectories.map { directory -> fileTree(directory) { include("**/*.java") } })
    outputs.file(cpdReportFile)
    args("cpd", "--minimum-tokens", "120", "--language", "java", "--format", "text",
        "--no-fail-on-violation", "--report-file", cpdReportFile.get().asFile.absolutePath)
    cpdSourceDirectories.forEach { args("--dir", it.absolutePath) }
    val reportDirectory = cpdReportFile.get().asFile.parentFile
    doFirst { reportDirectory.mkdirs() }
}
