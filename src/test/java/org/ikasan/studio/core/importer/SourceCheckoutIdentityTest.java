package org.ikasan.studio.core.importer;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import java.nio.file.Path;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.configuration.LocalConfigurationImport.Candidate;
import org.ikasan.studio.core.importer.SourceCheckoutIdentity.Check;
import org.ikasan.studio.core.importer.SourceCheckoutIdentity.Inspection;
import org.ikasan.studio.core.importer.SourceModuleImport.Analysis;
import org.ikasan.studio.core.importer.SourceModuleImport.PropertyFile;

class SourceCheckoutIdentityTest {
    @TempDir Path root;
    private Path source() { return root.resolve("checkout"); }
    private Path target() { return root.resolve("destination"); }
    private void write(Path base, String file, String contents) throws Exception {
        Path path = base.resolve(file); Files.createDirectories(path.getParent()); Files.writeString(path, contents);
    }
    private void destination(String name) throws Exception {
        write(target(), "generated/src/main/model/model.json", new ObjectMapper().writeValueAsString(
                Map.of("modelFormat", "ikasan-studio-documents", "module", Map.of("name", name))));
        write(target(), "generated/src/main/java/studio/Factory.java", "package studio; class Factory { @javax.annotation.Resource org.customer.Custom custom; }");
        write(target(), "pom.xml", "<project><modelVersion>4.0.0</modelVersion><groupId>example</groupId><artifactId>destination</artifactId><version>1</version></project>");
    }
    private void module(String directory, String name) throws Exception {
        String prefix = directory.isEmpty() ? "" : directory + "/";
        write(source(), prefix + "pom.xml", "<project><modelVersion>4.0.0</modelVersion><groupId>example</groupId><artifactId>different-artifact</artifactId><version>1</version></project>");
        write(source(), prefix + "src/main/java/org/customer/Custom.java", "package org.customer; public class Custom { void existing() {} }");
        if (name != null) write(source(), prefix + "src/main/resources/application.properties", "module.name=" + name + "\n");
    }
    private SourceModuleImport.Analysis analyse() throws Exception { return SourceModuleImport.analyse(source(), target(), () -> { }); }

    @Test void pairsReactorConfigWithOnlyTheSelectedModulesLocalOverride() throws Exception {
        destination("orders");
        module("jar", null);
        write(source(), "config/orders.properties", "module.name=orders\nservice.debug=${debug.flag}\n");
        String local = "jar/src/test/resources/orders-override.properties";
        write(source(), local, "debug.flag=false\n");
        write(source(), "jar/src/test/resources/other-override.properties", "debug.flag=true\n");
        write(source(), "jar/src/test/java/org/example/Bad.java", "invalid test Java");
        write(source(), "src/test/resources/orders-override.properties", "debug.flag=true\n");
        write(source(), EnvironmentProperties.LOCAL_IMPORTS + "/last/local-test.properties", "module.name=private\n");
        Analysis single = analyse();
        assertThat(single.identity().status()).isEqualTo(SourceCheckoutIdentity.Status.MATCH);
        assertThat(single.properties()).extracting(SourceModuleImport.PropertyFile::source).containsExactly("config/orders.properties");
        assertThat(single.files()).noneMatch(file -> file.source().contains("src/test"));
        assertThat(SourceConfigurationDiscovery.overrides(single)).containsOnlyKeys("config/orders.properties");
        assertThat(SourceConfigurationDiscovery.overrides(single).get("config/orders.properties"))
                .extracting(Candidate::source).containsExactly(local);
        module("sibling", "other");
        write(source(), "sibling/src/test/resources/orders-override.properties", "module.name=orders\n");
        Analysis selected = SourceModuleImport.analyse(source(), target(), "jar", () -> { });
        assertThat(selected.identity().names()).isEmpty();
        assertThat(SourceConfigurationDiscovery.overrides(selected).get("config/orders.properties"))
                .extracting(Candidate::source).containsExactly(local);
        assertThat(selected.identity().inspection().sourceInputs()).noneMatch(input -> input.file().contains("src/test/"));
    }

    @Test void coreApplicationGetsOnlyDirectCompanionsAndSymbolicLinksAreExcluded() throws Exception {
        destination("Orders");
        module("", "Orders");
        String main = "src/main/resources/application.properties";
        String test = "src/test/resources/application.properties";
        write(source(), "src/main/resources/application-dev.properties", "host=example\n");
        write(source(), "src/test/resources/config/application-prod.properties", "module.name=Unrelated\n");
        write(source(), "src/test/resources/application-test.properties", "host=test\n");
        assertThat(SourceConfigurationDiscovery.overrides(analyse())).isEmpty();
        write(source(), test, "module.name=TestOnly\n");
        write(source(), "src/test/resources/Orders-override.properties", "host=local\n");
        Analysis analysis = analyse();
        assertThat(analysis.suggestedProperties()).isNotNull().extracting(PropertyFile::source).isEqualTo(main);
        assertThat(analysis.identity().status()).isEqualTo(SourceCheckoutIdentity.Status.MATCH);
        assertThat(SourceConfigurationDiscovery.overrides(analysis)).containsOnlyKeys(main);
        assertThat(SourceConfigurationDiscovery.overrides(analysis).get(main)).extracting(Candidate::source)
                .containsExactly(test, "src/test/resources/Orders-override.properties");
        assertThat(analysis.properties()).noneMatch(file -> file.source().contains("src/test/"));
        Files.delete(source().resolve(test));
        Files.createSymbolicLink(source().resolve(test), source().resolve(main));
        assertThat(SourceConfigurationDiscovery.overrides(analysis).get(main)).extracting(Candidate::source)
                .containsExactly("src/test/resources/Orders-override.properties");
    }

    @Test void exactModuleNameMatchesRegardlessOfDirectoryAndArtifactHints() throws Exception {
        destination("OrderModule"); module("", "OrderModule");
        Analysis analysis = analyse();
        assertThat(analysis.identity().status()).isEqualTo(SourceCheckoutIdentity.Status.MATCH);
        assertThat(analysis.identity().matchedImplementations()).contains("org.customer.Custom");
        Path report = SourceModuleImport.apply(analysis, Set.of("src/main/java/org/customer/Custom.java"), Set.of(), false);
        assertThat(Files.readString(report)).contains("Imported module: OrderModule", "Status: MATCH");
    }

    @Test void mismatchIsCaseSensitiveAndRequiresExplicitApprovalInCoreApply() throws Exception {
        destination("OrderModule"); module("", "ordermodule");
        Analysis analysis = analyse();
        assertThat(analysis.identity().status()).isEqualTo(SourceCheckoutIdentity.Status.MISMATCH);
        assertThatThrownBy(() -> SourceModuleImport.apply(analysis, Set.of("src/main/java/org/customer/Custom.java"), Set.of(), false))
                .hasMessageContaining("Explicitly approve");
        assertThat(target().resolve("user")).doesNotExist();
        Path report = SourceModuleImport.apply(analysis, Set.of("src/main/java/org/customer/Custom.java"), Set.of(), false, true);
        assertThat(Files.readString(report)).contains("explicitly approved", "ordermodule");
    }

    @Test void missingExternalAndConflictingProfileNamesStayUnverified() throws Exception {
        destination("Orders"); module("", null);
        assertThat(analyse().identity().status()).isEqualTo(SourceCheckoutIdentity.Status.UNVERIFIED);
        write(source(), "src/main/resources/application.properties", "module.name=${MODULE_NAME:Orders}\n");
        assertThat(analyse().identity().status()).isEqualTo(SourceCheckoutIdentity.Status.UNVERIFIED);
        write(source(), "src/main/resources/application.properties", "module.name=Orders\n");
        write(source(), "src/main/resources/application-int.properties", "module.name=OtherOrders\n");
        Check check = analyse().identity();
        assertThat(check.status()).isEqualTo(SourceCheckoutIdentity.Status.UNVERIFIED);
        assertThat(check.names()).containsExactly("Orders", "OtherOrders");
        assertThatThrownBy(() -> SourceModuleImport.apply(analyse(), Set.of(), Set.of(), false)).hasMessageContaining("Explicitly approve");
    }

    @Test void escapedUnicodeAndSameProfileNamesMatchWithoutResolvingTheIdeEnvironment() throws Exception {
        destination("日本"); module("", "\\u65e5\\u672c");
        write(source(), "config/module.properties", "module.name=\\u65e5\\u672c\n");
        assertThat(analyse().identity().status()).isEqualTo(SourceCheckoutIdentity.Status.MATCH);
        write(source(), "config/external.properties", "module.name=@module.name@\n");
        assertThat(analyse().identity().status()).isEqualTo(SourceCheckoutIdentity.Status.UNVERIFIED);
    }

    @Test void studioGeneratedIdentityIsReadWithoutOfferingGeneratedSourceForImport() throws Exception {
        destination("StudioModule"); module("", null);
        Files.delete(source().resolve("src/main/java/org/customer/Custom.java"));
        write(source(), "user/pom.xml", "<project><modelVersion>4.0.0</modelVersion><groupId>example</groupId><artifactId>user</artifactId><version>1</version></project>");
        write(source(), "user/src/main/java/org/customer/Custom.java", "package org.customer; public class Custom { }");
        write(source(), "generated/src/main/resources/application.properties", "module.name=StudioModule\n");
        write(source(), "generated/src/main/model/model.json", "{\"name\":\"StudioModule\"}");
        write(source(), "generated/src/main/java/studio/OriginalFactory.java", "package studio; class OriginalFactory { }");
        Analysis analysis = analyse();
        assertThat(analysis.identity().status()).isEqualTo(SourceCheckoutIdentity.Status.MATCH);
        assertThat(analysis.files()).extracting(SourceModuleImport.FileChoice::source).contains("user/src/main/java/org/customer/Custom.java")
                .noneMatch(path -> path.startsWith("generated/"));
    }

    @Test void reactorUniqueMatchScopesClassesPropertiesAndDependenciesAndKeepsTheVerifiedLocalParent() throws Exception {
        destination("Right"); module("right", "Right"); module("wrong", "Wrong");
        write(source(), "pom.xml", "<project><modelVersion>4.0.0</modelVersion><groupId>example</groupId><artifactId>parent</artifactId><version>1</version><packaging>pom</packaging><dependencies><dependency><groupId>customer</groupId><artifactId>parent-library</artifactId><version>1</version></dependency></dependencies></project>");
        write(source(), "right/pom.xml", "<project><modelVersion>4.0.0</modelVersion><parent><groupId>example</groupId><artifactId>parent</artifactId><version>1</version></parent><artifactId>right</artifactId></project>");
        write(source(), "wrong/pom.xml", "<project><modelVersion>4.0.0</modelVersion><groupId>example</groupId><artifactId>wrong</artifactId><version>1</version><dependencies><dependency><groupId>customer</groupId><artifactId>wrong-library</artifactId><version>1</version></dependency></dependencies></project>");
        Analysis analysis = analyse();
        assertThat(analysis.identity().candidate().directory()).isEqualTo("right");
        assertThat(analysis.files()).allMatch(file -> file.source().startsWith("right/"));
        assertThat(analysis.properties()).allMatch(file -> file.source().startsWith("right/"));
        assertThat(analysis.dependencies()).extracting(d -> d.dependency().getArtifactId()).contains("parent-library").doesNotContain("wrong-library");
    }

    @Test void reactorConfigurationIdentifiesSingleApplicationAndSuggestsOnlyAUniqueMatch() throws Exception {
        destination("anvil-instrument");
        module("jar", null);
        write(source(), "pom.xml", "<project><modelVersion>4.0.0</modelVersion><artifactId>reactor</artifactId><packaging>pom</packaging></project>");
        String config = "config/anvil-instrument.properties";
        write(source(), config, "module.name=anvil-instrument\nuser.setting=123\n");

        Analysis analysis = analyse();
        assertThat(analysis.identity().status()).isEqualTo(SourceCheckoutIdentity.Status.MATCH);
        assertThat(analysis.identity().candidate().directory()).isEqualTo("jar");
        assertThat(analysis.suggestedProperties()).isNotNull().extracting(PropertyFile::source).isEqualTo(config);
        assertThat(analysis.files()).allMatch(file -> file.source().startsWith("jar/"));
        assertThat(target().resolve("user")).doesNotExist();

        write(source(), "config/anvil-production.properties", "module.name=anvil-instrument\n");
        Analysis ambiguous = analyse();
        assertThat(ambiguous.properties()).extracting(SourceModuleImport.PropertyFile::source)
                .contains(config, "config/anvil-production.properties");
        assertThat(ambiguous.suggestedProperties()).isNull();
        assertThatThrownBy(() -> SourceModuleImport.apply(analysis, Set.of(), Set.of(), false))
                .hasMessageContaining("changed since review");

        Files.delete(source().resolve("config/anvil-production.properties"));
        write(source(), config, "module.name=${MODULE_NAME}\n");
        Analysis filenameOnly = analyse();
        assertThat(filenameOnly.identity().status()).isEqualTo(SourceCheckoutIdentity.Status.UNVERIFIED);
        assertThat(filenameOnly.suggestedProperties()).isNotNull().extracting(PropertyFile::source).isEqualTo(config);
    }

    @Test void reactorConfigurationDoesNotVerifyAnUnidentifiedSibling() throws Exception {
        destination("Orders");
        module("first", null);
        module("second", null);
        write(source(), "config/orders.properties", "module.name=Orders\n");

        Inspection inspection = SourceCheckoutIdentity.inspect(source(), target(), () -> { });
        assertThat(inspection.automaticCandidate()).isNull();
        Analysis selected = SourceModuleImport.analyse(source(), target(), "second", () -> { });
        assertThat(selected.identity().status()).isEqualTo(SourceCheckoutIdentity.Status.UNVERIFIED);
        assertThat(selected.files()).allMatch(file -> file.source().startsWith("second/"));
        assertThat(selected.suggestedProperties()).isNotNull().extracting(PropertyFile::source).isEqualTo("config/orders.properties");
    }

    @Test void multiplePlausibleModulesRequireSelectionAndDoNotMergeSiblings() throws Exception {
        destination("Same"); module("one", "Same"); module("two", "Same");
        Inspection inspection = SourceCheckoutIdentity.inspect(source(), target(), () -> { });
        assertThat(inspection.automaticCandidate()).isNull();
        assertThatThrownBy(this::analyse).hasMessageContaining("Choose the source module");
        Analysis selected = SourceModuleImport.analyse(source(), target(), "two", () -> { });
        assertThat(selected.files()).allMatch(file -> file.source().startsWith("two/"));
        assertThat(selected.identity().status()).isEqualTo(SourceCheckoutIdentity.Status.MATCH);
        write(source(), "two/src/main/resources/application-int.properties", "module.name=OtherProfile\n");
        assertThat(SourceCheckoutIdentity.inspect(source(), target(), () -> { }).automaticCandidate()).isNull();
        assertThatThrownBy(this::analyse).hasMessageContaining("Choose the source module");
        assertThatThrownBy(() -> SourceModuleImport.analyse(source(), target(), "../outside", () -> { })).hasMessageContaining("Choose the source module");
    }

    @Test void identityChangesIncludingAddedProfilesAndDestinationRenameInvalidateReviewBeforeWrites() throws Exception {
        destination("Orders"); module("", "Orders");
        Analysis analysis = analyse();
        write(source(), "src/main/resources/application-dev.properties", "module.name=Wrong\n");
        assertThatThrownBy(() -> SourceModuleImport.apply(analysis, Set.of(), Set.of(), false, true)).hasMessageContaining("changed since review");
        assertThat(target().resolve("user")).doesNotExist();
        Files.delete(source().resolve("src/main/resources/application-dev.properties"));
        Analysis refreshed = analyse(); destination("Renamed");
        assertThatThrownBy(() -> SourceModuleImport.apply(refreshed, Set.of(), Set.of(), false, true)).hasMessageContaining("changed since review");
    }

    @Test void stagedMergesApplyOnlyReviewedLinesAndKeepOriginalAndStaleGuards() throws Exception {
        destination("Orders"); module("", "Orders");
        write(source(), "src/main/java/org/customer/Custom.java", "package org.customer; public class Custom { void chosenDebug() {} void skipDebug() {} }");
        String oldDestination = "package org.customer; public class Custom { void keep() {} }";
        String merged = "package org.customer; public class Custom { void keep() {} void chosenDebug() {} }";
        write(target(), "user/src/main/java/org/customer/Custom.java", oldDestination);
        Analysis analysis = analyse(); String key = "src/main/java/org/customer/Custom.java";
        String original = Files.readString(source().resolve(key));
        assertThatThrownBy(() -> SourceModuleImport.apply(analysis, Set.of(key), Set.of(), false, false, Map.of(key, merged)))
                .hasMessageContaining("Approve replacement");
        Path report = SourceModuleImport.apply(analysis, Set.of(key), Set.of(), true, false, Map.of(key, merged));
        assertThat(Files.readString(target().resolve("user/src/main/java/org/customer/Custom.java"))).isEqualTo(merged).doesNotContain("skipDebug");
        assertThat(Files.readString(source().resolve(key))).isEqualTo(original);
        assertThat(Files.readString(report)).contains("Staged Java merges applied");
        Analysis refreshed = analyse(); write(target(), "user/src/main/java/org/customer/Custom.java", oldDestination);
        assertThatThrownBy(() -> SourceModuleImport.apply(refreshed, Set.of(key), Set.of(), true, false, Map.of(key, merged)))
                .hasMessageContaining("Destination changed");
        assertThatThrownBy(() -> SourceModuleImport.apply(refreshed, Set.of(), Set.of(), true, false, Map.of(key, merged)))
                .hasMessageContaining("selected Java source files");
        Analysis sourceReview = analyse(); write(source(), key, "package org.customer; public class Custom { void changedAfterReview() {} }");
        assertThatThrownBy(() -> SourceModuleImport.apply(sourceReview, Set.of(key), Set.of(), true, false, Map.of(key, merged)))
                .hasMessageContaining("Original source changed");
    }
}
