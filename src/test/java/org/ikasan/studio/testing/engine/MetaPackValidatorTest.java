package org.ikasan.studio.testing.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.maven.model.Dependency;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.metapack.model.ComponentPropertyMeta;
import org.ikasan.studio.core.metapack.model.ComponentTypeMeta;
import org.ikasan.studio.core.metapack.model.DistributionProfile;
import org.ikasan.studio.core.metapack.model.ExceptionActionMeta;
import org.ikasan.studio.core.metapack.model.ExceptionResolverMeta;
import org.ikasan.studio.core.metapack.model.MetaPackManifest.MavenPlugin;
import org.ikasan.studio.core.metapack.model.MetaPackManifest.Distribution;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.metapack.validation.MetaPackValidator;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

@Tag("engine")
class MetaPackValidatorTest {
    private static MetaPackManifest deployment(int api, Distribution distribution) {
        MetaPackManifest base = manifest();
        return new MetaPackManifest(2, base.id(), base.ikasanVersion(), base.javaVersion(),
                base.dependencyManagement(), base.compatibilityOverrides(), "1.0.0", api, List.of(), distribution);
    }

    @Test void validatesDistributionContractAndPreservesStandaloneForExistingPacks() throws Exception {
        List<DistributionProfile> profiles = List.of(DistributionProfile.values());
        DistributionProfile standalone = DistributionProfile.STUDIO_STANDALONE;
        Assertions.assertEquals(List.of(standalone), manifest().deployment().supportedProfiles());
        Distribution valid = new Distribution(standalone, profiles, "3.5.15", "4.3.4", true, true, null, List.of());
        MetaPackValidator.validate("SyntheticValidator", deployment(8, valid), validComponents());
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", deployment(7, valid), validComponents()))
                .hasMessageContaining("distribution requires generatorApiVersion 8");
        for (Distribution invalid : List.of(
                new Distribution(standalone, List.of(DistributionProfile.IKASAN_SHELL), "3.5.15", null, true, false, null, List.of()),
                new Distribution(standalone, profiles, "LATEST", "4.3.4", true, true, null, List.of()),
                new Distribution(standalone, profiles, "3.5.15", null, true, true, null, List.of()),
                new Distribution(standalone, profiles, "3.5.15", "4.3.4", true, true, null,
                        List.of(new MetaPackManifest.Coordinate("com.h2database", "h2", "2.2.1"))))) {
            assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", deployment(8, invalid), validComponents()))
                    .isInstanceOf(StudioBuildException.class);
        }
    }

    private static MetaPackManifest withPlugins(int api, List<MetaPackManifest.MavenPlugin> plugins) {
        MetaPackManifest base = manifest();
        return new MetaPackManifest(2, base.id(), base.ikasanVersion(), base.javaVersion(),
                base.dependencyManagement(), base.compatibilityOverrides(), "1.0.0", api, plugins);
    }

    @Test void validatesPluginDefaultsAndRequiresApiFiveWithoutChangingLegacyManifests() throws Exception {
        MavenPlugin plugin = new MetaPackManifest.MavenPlugin("org.apache.maven.plugins", "maven-compiler-plugin", "3.8.0");
        MetaPackValidator.validate("SyntheticValidator", withPlugins(5, List.of(plugin)), validComponents());
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", withPlugins(4, List.of(plugin)), validComponents()))
                .hasMessageContaining("mavenPlugins requires generatorApiVersion 5");
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", withPlugins(5, List.of(plugin, plugin)), validComponents()))
                .hasMessageContaining("duplicate Maven plugin");
    }

    @Test void paletteGroupRequiresApiSixAndIsReadFromDescriptor() throws Exception {
        ComponentMeta decoded = new ObjectMapper().readValue("{\"name\":\"Example\",\"paletteGroup\":\"Shared\"}", ComponentMeta.class);
        Assertions.assertEquals("Shared", decoded.getPaletteGroup());
        Map<String, ComponentMeta> components = validComponents();
        components.values().iterator().next().setPaletteGroup(decoded.getPaletteGroup());
        MetaPackValidator.validate("SyntheticValidator", revisionManifest("1.0.0", 6), components);
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", revisionManifest("1.0.0", 5), components))
                .hasMessageContaining("paletteGroup: requires generatorApiVersion 6");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", " Shared", "Shared ", "Shared\nOther"})
    void rejectsInvalidPaletteGroup(String group) {
        Map<String, ComponentMeta> components = validComponents();
        components.values().iterator().next().setPaletteGroup(group);
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", revisionManifest("1.0.0", 6), components))
                .hasMessageContaining("paletteGroup");
    }

    @ParameterizedTest
    @ValueSource(strings = {"LATEST", "[3,4)", "${team.version}", "3.+", ""})
    void rejectsUnresolvedOrDynamicPluginDefaults(String version) {
        MavenPlugin plugin = new MetaPackManifest.MavenPlugin("org.apache.maven.plugins", "maven-compiler-plugin", version);
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", withPlugins(5, List.of(plugin)), validComponents()))
                .isInstanceOf(StudioBuildException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "int", "byte[]", "org.example.Outer$Inner", "org.example.Outer$1", "$", "$$$",
            "org.example.$Factory_1", "java.util.List<java.lang.String>",
            "java.util.Map<String, java.util.List<Integer>>", "java.lang.String[] (auto-converted)"
    })
    void acceptsExistingJavaTypeFormats(String type) throws Exception {
        Map<String,ComponentMeta> components = validComponents();
        ComponentMeta component = components.values().iterator().next();
        component.setProducedOutputType(type);
        MetaPackValidator.validate("SyntheticValidator", manifest(), components);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            ".Type", "org..Type", "org.Type.", "1Type", "Type!", "List<String", "Type[][]"
    })
    void rejectsMalformedJavaTypes(String type) {
        assertInvalidJavaType(type);
    }

    @Test
    void validatesLongJavaTypesWithoutExcessiveBacktracking() {
        assertTimeoutPreemptively(Duration.ofSeconds(3), () -> {
            acceptsExistingJavaTypeFormats("$".repeat(20_000));
            acceptsExistingJavaTypeFormats("org.".repeat(10_000) + "Type$Inner");
            assertInvalidJavaType("$".repeat(20_000) + "!");
            assertInvalidJavaType("org.".repeat(10_000) + "!");
        });
    }

    private static void assertInvalidJavaType(String type) {
        Map<String,ComponentMeta> components = validComponents();
        ComponentMeta component = components.values().iterator().next();
        component.setImplementingClass(type);
        component.setProducedOutputType(type);
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", manifest(), components))
                .isInstanceOf(StudioBuildException.class)
                .hasMessageContaining("invalid qualified Java name")
                .hasMessageContaining("invalid Java type declaration");
    }

    @Test
    void rejectsAnIkasanDependencyFromAnotherRelease() {
        ComponentMeta component = new ComponentMeta();
        component.setName("Broken");
        component.setJarDependencies(Set.of(dependency("org.ikasan", "ikasan-ftp-endpoint", "9.8.6")));

        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", manifest(), Map.of("Broken", component)))
                .hasMessageContaining("instead of 9.8.7");
    }

    @Test
    void rejectsAnUndocumentedThirdPartyOverride() {
        ComponentMeta component = new ComponentMeta();
        component.setName("Broken");
        component.setJarDependencies(Set.of(dependency("example", "library", "1.2.3")));

        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", manifest(), Map.of("Broken", component)))
                .hasMessageContaining("without a matching compatibilityOverrides entry");
    }

    /**
     * implementingClass is no longer @lombok.NonNull (see ComponentMeta), so a meta-pack component omitting it
     * deserializes to null instead of failing construction with a raw, context-free Jackson/Lombok error - this
     * validator is now what actually catches it, with a message naming the offending component and field.
     */
    @Test
    void rejectsAComponentMissingImplementingClass() {
        ComponentMeta component = new ComponentMeta();
        component.setName("Broken");

        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", manifest(), Map.of("Broken", component)))
                .hasMessageContaining("implementingClass")
                .hasMessageContaining("is required");
    }

    @Test
    void preservesLegacySchemaOneWithoutInventingARevision() throws Exception {
        MetaPackManifest legacy = new ObjectMapper().readValue("""
                {"schemaVersion":1,"id":"SyntheticValidator","ikasanVersion":"9.8.7",
                 "javaVersion":"17","dependencyManagement":[
                 {"groupId":"org.ikasan","artifactId":"ikasan-eip-standalone-bom","version":"9.8.7"}]}
                """, MetaPackManifest.class);
        Assertions.assertNull(legacy.packVersion());
        MetaPackValidator.validate("SyntheticValidator", legacy, validComponents());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.0.0", "2.7.1-SNAPSHOT"})
    void packRevisionIsIndependentOfRuntimeVersion(String revision) throws Exception {
        MetaPackValidator.validate("SyntheticValidator", revisionManifest(revision, 1), validComponents());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"latest", "1.+", "[1,2)", "1.0"})
    void rejectsMissingOrDynamicPackRevisions(String revision) {
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", revisionManifest(revision, 1), Map.of()))
                .hasMessageContaining("packVersion");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(ints = {0, MetaPackValidator.GENERATOR_API_VERSION + 1})
    void rejectsMissingOrIncompatibleGeneratorApi(Integer api) {
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", revisionManifest("1.0.0", api), Map.of()))
                .hasMessageContaining("generatorApiVersion");
    }

    @ParameterizedTest
    @ValueSource(strings = {"(?=a)a", "(a)\\1", "a++", "["})
    void rejectsUnsupportedExternalPackExpressionsWithPropertyContext(String expression) {
        Map<String,ComponentMeta> components = validComponents();
        ComponentPropertyMeta property = ComponentPropertyMeta.builder()
                .propertyName("customerRule").validation(expression).build();
        components.values().iterator().next().setAllowableProperties(Map.of("customerRule", property));
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", manifest(), components))
                .hasMessageContaining("customerRule.validation")
                .hasMessageContaining("RE2/J")
                .hasMessageContaining("without lookaround, backreferences or possessive quantifiers");
    }

    @Test
    void semanticValidationRequiresApiTwoAndUnknownRulesAreRejected() throws Exception {
        Map<String,ComponentMeta> components = validComponents();
        ComponentPropertyMeta property = ComponentPropertyMeta.builder()
                .propertyName("packageName").validationKind("JAVA_PACKAGE").build();
        components.values().iterator().next().setAllowableProperties(Map.of("packageName", property));
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", revisionManifest("1.0.0", 1), components))
                .hasMessageContaining("packageName.validationKind").hasMessageContaining("requires generatorApiVersion 2");
        MetaPackValidator.validate("SyntheticValidator", revisionManifest("1.0.0", 2), components);
        property.setValidationKind("TYPO");
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", revisionManifest("1.0.0", 2), components))
                .hasMessageContaining("packageName.validationKind").hasMessageContaining("supported value is JAVA_PACKAGE");
    }

    @Test
    void checksCategoryAndExceptionActionExpressionsBeforeEditorUse() {
        Map<String,ComponentMeta> components = validComponents();
        ComponentMeta component = components.values().iterator().next();
        ComponentPropertyMeta property = ComponentPropertyMeta.builder()
                .propertyName("nestedRule").validation("(?=a)a").build();
        component.getComponentTypeMeta().setAllowableProperties(Map.of("nestedRule", property));
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", manifest(), components))
                .hasMessageContaining("category.allowableProperties.nestedRule.validation");
        component.getComponentTypeMeta().setAllowableProperties(Map.of());
        ExceptionActionMeta action = ExceptionActionMeta.builder()
                .actionName("retry").actionProperties(Map.of("nestedRule", property)).build();
        ExceptionResolverMeta resolver = ExceptionResolverMeta.builder()
                .name(component.getName()).componentType("End Point").implementingClass("")
                .componentTypeMeta(component.getComponentTypeMeta()).allowableProperties(Map.of())
                .actionList(List.of(action)).build();
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", manifest(), Map.of(resolver.getName(), resolver)))
                .hasMessageContaining("actionList[0].actionProperties.nestedRule.validation");
    }

    @Test
    void missingPropertiesReportEndpointTextKeyInsteadOfThrowingNullPointer() {
        Map<String,ComponentMeta> components = validComponents();
        ComponentMeta component = components.values().iterator().next();
        component.setAllowableProperties(null);
        component.setEndpointTextKey("missing");
        assertThatThrownBy(() -> MetaPackValidator.validate("SyntheticValidator", manifest(), components))
                .hasMessageContaining("endpointTextKey")
                .hasMessageContaining("references unknown property missing");
    }

    private static Map<String, ComponentMeta> validComponents() {
        ComponentTypeMeta category = ComponentTypeMeta.builder().componentShortType("End Point").build();
        category.setComponentShortType("End Point");
        ComponentMeta component = new ComponentMeta();
        component.setName("Synthetic endpoint");
        component.setComponentType("End Point");
        component.setComponentTypeMeta(category);
        component.setAllowableProperties(Map.of());
        component.setImplementingClass("org.example.Endpoint");
        return Map.of(component.getName(), component);
    }

    private static MetaPackManifest revisionManifest(String revision, Integer api) {
        MetaPackManifest legacy = manifest();
        return new MetaPackManifest(2, legacy.id(), legacy.ikasanVersion(), legacy.javaVersion(),
                legacy.dependencyManagement(), legacy.compatibilityOverrides(), revision, api);
    }

    private static MetaPackManifest manifest() {
        return new MetaPackManifest(1, "SyntheticValidator", "9.8.7", "17",
                List.of(new MetaPackManifest.BomImport(
                        "org.ikasan", "ikasan-eip-standalone-bom", "9.8.7")), List.of());
    }

    private static Dependency dependency(String group, String artifact, String version) {
        Dependency dependency = new Dependency();
        dependency.setGroupId(group);
        dependency.setArtifactId(artifact);
        dependency.setVersion(version);
        return dependency;
    }
}
