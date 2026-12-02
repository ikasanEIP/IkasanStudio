package org.ikasan.studio.testing.engine;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map.Entry;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathFactory;
import org.ikasan.studio.core.generator.*;
import org.ikasan.studio.core.persistence.json.StudioJson;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("engine")
class AiProjectContractGeneratorTest {
    @Test
    void nestedGuidanceUsesWorkspacePathsWithoutMovingTheProposalInbox() {
        String guide = AiProjectContractGenerator.studioGuide("V4.1.6", true);
        assertThat(guide).contains("sha256sum jar/generated/src/main/model/model.json", "ai-proposals/rename-consumer.studio-proposal.json");
        assertThat(guide).doesNotContain("jar/ai-proposals/", "jar/jar/");
        assertThat(AiProjectContractGenerator.agentsGuide(false)).contains("`generated/src/main/model/model.json`");
    }

    @Test
    void archetypeDiscoveryInstructionsMatchGeneratedInstructions() throws Exception {
        Path discoveryFile = Path.of("ikasan-studio-ancillary", "ikasan-studio-project-archetype",
                "src/main/resources/archetype-resources/AGENTS.md");

        assertThat(Files.readString(discoveryFile)).isEqualTo(AiProjectContractGenerator.agentsGuide(true));
    }

    @Test
    void localEnvironmentTemplateMatchesUnfilteredArchetypeAndKeepsVariableExamplesLiteral() throws Exception {
        Path resources = Path.of("ikasan-studio-ancillary/ikasan-studio-project-archetype/src/main/resources");
        String template = LocalTestEnvironmentTemplate.content();
        assertThat(Files.readString(resources.resolve("archetype-resources/LOCAL_TEST_ENVIRONMENT.md")))
                .isEqualTo(template);
        assertThat(template).contains("${IKASAN_TEST_FTP_PASSWORD}", "env:IKASAN_TEST_SFTP_KEY_FILE",
                "sftp.remoteHost=", "sftp.directory=", "ftp.password=",
                "smtp.toRecipient=", "jms.destinationJndiName=");
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(resources.resolve("META-INF/maven/archetype-metadata.xml").toFile());
        XPath xpath = XPathFactory.newInstance().newXPath();
        String filtered = xpath.evaluate("//fileSet[includes/include='LOCAL_TEST_ENVIRONMENT.md']/@filtered", doc);
        assertThat(filtered).isNotEqualTo("true");
        assertThat(template).contains("root `.gitignore`");
    }

    @Test
    void projectSkillsMatchTheArchetypeAndKeepDiscoveryInsideTheProject() throws Exception {
        Path resources = Path.of("ikasan-studio-ancillary/ikasan-studio-project-archetype/src/main/resources");
        Map<String,String> files = StudioAiSkillTemplates.files(true);
        assertThat(files).containsOnlyKeys(StudioAiSkillTemplates.WORKFLOW_PATH);
        assertThat(StudioAiSkillTemplates.files()).containsOnlyKeys(StudioAiSkillTemplates.WORKFLOW_PATH);
        for (Entry<String,String> entry : files.entrySet()) {
            assertThat(Files.readString(resources.resolve("archetype-resources").resolve(entry.getKey())))
                    .isEqualTo(entry.getValue());
            assertThat(Path.of(entry.getKey()).isAbsolute()).isFalse();
            assertThat(Path.of(entry.getKey()).normalize().startsWith("..")).isFalse();
        }
        assertThat(resources.resolve("archetype-resources/.claude/skills/ikasan-integration-workflow/SKILL.md")).doesNotExist();
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(resources.resolve("META-INF/maven/archetype-metadata.xml").toFile());
        XPath xpath = XPathFactory.newInstance().newXPath();
        assertThat(xpath.evaluate("count(//fileSet[directory='.agents/skills'])", doc)).isEqualTo("1");
        // The Maven archetype descriptor defaults omitted filtering to false.
        assertThat(xpath.evaluate("//fileSet[directory='.agents/skills']/@filtered", doc)).isIn("", "false");
        assertThat(xpath.evaluate("count(//fileSet[starts-with(directory,'.claude')])", doc)).isEqualTo("0");
    }

    @Test
    void schemaAndGuidanceIdentifyTheProtectedSourceOfTruth() throws Exception {
        JsonNode schema = StudioJson.newObjectMapper().readTree(AiProjectContractGenerator.modelSchema());

        assertThat(schema.path("$defs").path("flow").isObject()).isTrue();
        assertThat(AiProjectContractGenerator.agentsGuide()).contains("model.json", "preserve unknown", "fields");
        assertThat(AiProjectContractGenerator.studioGuide("SyntheticGuide"))
                .contains("SyntheticGuide", "component-catalogue.json", "developer-owned",
                        "baseModelSha256", "renameComponent", "Import AI Proposal", "Keep Studio and IntelliJ open",
                        "ai-proposals/", "Review Latest AI Proposal", "temporary file", "notification")
                .doesNotContain("Python 3", "close Studio first", "renaming require Studio");
    }
    @Test
    void completionGuidanceSeparatesScaffoldsFromWorkingCodeAndPreservesOwnership() {
        String guide = AiProjectContractGenerator.studioGuide("V3.3.9");
        assertThat(guide).contains("aim for working behaviour by default", "explicitly requests that scope",
                "Continue", "Locate every required implementation and Spring bean", "A build with no tests", "UnsupportedOperationException",
                "List<File>", "individual File", "non-object message", "javax.jms", "jakarta.jms",
                "newly generated, unmodified stubs", "preserve existing logic", "external requirements",
                "representative success and failure payloads", "runtime behaviour remains unverified",
                "setExceptionResolution", "configureRoutes", "recipeConfigurations");
        assertThat(AiProjectContractGenerator.agentsGuide()).contains("Inspect the file and",
                "its diff first", "ask before replacing", "completion", "unfinished implementations");
    }

}
