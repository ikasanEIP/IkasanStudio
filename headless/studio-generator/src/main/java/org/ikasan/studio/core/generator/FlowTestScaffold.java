package org.ikasan.studio.core.generator;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.apache.maven.model.Model;
import org.ikasan.studio.core.maven.IkasanPomModel;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.apache.maven.model.io.xpp3.MavenXpp3Writer;
import org.ikasan.studio.core.StudioBuildUtils;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.model.ikasan.instance.ComponentProperty;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.project.ApplicationLayout;

/** Renders developer-owned tests once; normal generation never owns these files. */
public final class FlowTestScaffold {
    public static final String TEST_PROPERTIES_PATH = "user-flow-tests/src/test/resources/module-test.properties";
    public static final String SUPPORT_PATH = "user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/ModuleFlowTestSupport.java";
    private FlowTestScaffold() { }
    /** Default developer-owned test location, shared by generation and navigation. */
    public static String testPath(Flow flow) {
        String className = flow.getJavaClassName() + "FlowTest";
        if (!className.matches("[A-Za-z_$][A-Za-z0-9_$]*"))
            throw new IllegalArgumentException("Invalid flow Java class name.");
        return "user-flow-tests/src/test/java/org/ikasan/studio/flowtests/" + className + ".java";
    }

    public record Scaffold(String rootPom, String testPath, Map<String, String> files) { }

    /** Pack-declared external settings and provider choices affect shared test wiring. */
    public static Set<String> supportModelFields(Module module) {
        Set<String> fields = new TreeSet<>();
        for (Flow flow : module.getFlows()) for (FlowElement component : flow.getFlowElementsNoExternalEndPoints()) {
            component.getComponentMeta().getAllowableProperties().forEach((name, property) -> {
                if (property.getPropertyConfigFileLabel() != null && !property.getPropertyConfigFileLabel().isBlank()) fields.add(name);
            });
            fields.addAll(component.getComponentMeta().getFlowTestInputModeInvalidatedByProperties());
        }
        return fields;
    }

    public static String supportFingerprint(Module module) throws Exception {
        return FlowTestSupportFingerprint.fingerprint(ComponentIO.toJson(module), supportModelFields(module));
    }

    /** Legacy fingerprints or package layouts need one explicit module-support refresh. */
    public static boolean supportNeedsRefresh(String existingSupport, Module module) {
        return !existingSupport.contains("FlowTestFailureDiagnostics.contextualise(")
                || !existingSupport.contains("protected void assertExpectedOutput(")
                || !existingSupport.contains("protected final <I> void runBatches(")
                || !existingSupport.contains("FlowTestFailureCapture")
                || !existingSupport.contains("protected final void runTest(TestScenario scenario)")
                || !existingSupport.contains("new FileDeliveryBatchAssertions()")
                || !existingSupport.contains("protected String formatOutputText(Object payload)")
                || !existingSupport.contains("WIRING_SCHEMA_VERSION = " + ModuleTestWiring.SCHEMA_VERSION + ";")
                || !existingSupport.contains("SUPPORT_META_PACK = \"" + module.getMetaVersion() + "\"");
    }

    public static Scaffold render(Module module, Flow flow, String rootPom, String applicationPom) throws Exception {
        if (flow.getConsumer() == null) throw new IllegalArgumentException("Add a consumer before generating a flow test.");
        Model parent = new MavenXpp3Reader().read(new StringReader(rootPom));
        Model application = new MavenXpp3Reader().read(new StringReader(applicationPom));
        if (!"pom".equals(parent.getPackaging()) || IkasanPomModel.groupId(parent) == null || IkasanPomModel.version(parent) == null
                || parent.getProperties().getProperty("version.ikasan") == null) {
            throw new IllegalArgumentException("Expected a Studio parent POM with groupId, version and version.ikasan.");
        }
        String className = flow.getJavaClassName() + "FlowTest";
        if (!className.matches("[A-Za-z_$][A-Za-z0-9_$]*")) throw new IllegalArgumentException("Invalid flow Java class name.");
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("supportMetaPack", module.getMetaVersion());
        Map<String, ComponentMeta> identities = new TreeMap<>(
                ComponentLibrary.getIkasanComponents(module.getMetaVersion()));
        values.put("supportComponentIdentities", identities);
        values.put("className", className);
        values.put("flowName", flow.getIdentity());
        values.putAll(ModuleTestWiring.values(module));
        values.put("consumerName", flow.getConsumer().getIdentity());
        values.put("localFile", flow.getConsumer().getComponentMeta().isLocalFileConsumer());
        ComponentProperty filenameProperty = flow.getConsumer().getProperty("filenames");
        boolean isolatedFiles = flow.getConsumer().getComponentMeta().isLocalFileConsumer()
                && filenameProperty != null && !filenameProperty.valueNotSet()
                && filenameProperty.getMeta().getPropertyConfigFileLabel() != null;
        values.put("isolatedFiles", isolatedFiles);
        values.put("filenameKey", isolatedFiles ? StudioBuildUtils.substitutePlaceholderInLowerCase(
                module, flow, flow.getConsumer(), filenameProperty.getMeta().getPropertyConfigFileLabel()) : "");
        Map<String, String> methods = Map.of("Converter", "converter", "Translator", "translator", "Broker", "broker", "Producer", "producer", "Splitter", "splitter");
        List<Map<String, String>> executionPath = new ArrayList<>();
        boolean automaticPath = flow.getFlowRoute().getChildRoutes().isEmpty() && flow.getExceptionResolver() == null;
        for (FlowElement element : flow.getFlowRoute().getFlowElements()) {
            if (element.getComponentMeta().isDebug()) continue;
            String type = element.getComponentMeta().getComponentType();
            String method = type == null ? null : methods.get(type.substring(type.lastIndexOf('.') + 1));
            if ("org.ikasan.spec.component.filter.Filter".equals(type)) method = "filter";
            if (method == null) automaticPath = false;
            else executionPath.add(Map.of("method", method, "name", element.getIdentity(),
                    "filterDecision", Boolean.toString("filter".equals(method)
                            && !element.getComponentMeta().isFlowTestPassThroughFilter())));
        }
        automaticPath &= !executionPath.isEmpty() && "producer".equals(executionPath.get(executionPath.size() - 1).get("method"));
        boolean splitterPath = automaticPath && executionPath.stream().anyMatch(step -> "splitter".equals(step.get("method")));
        boolean filterPath = automaticPath && executionPath.stream().anyMatch(step -> "true".equals(step.get("filterDecision")));
        values.put("filterPath", filterPath);
        values.put("splitterPath", splitterPath);
        Map<String,Object> routePath = flow.getExceptionResolver() == null && !flow.getFlowRoute().getChildRoutes().isEmpty()
                ? FlowTestRoutePath.describe(flow.getFlowRoute(), new int[]{0}) : null;
        values.put("routerPath", routePath == null ? Map.of() : routePath);

        List<Map<String, Object>> splitSteps = new ArrayList<>();
        List<String> splitClosings = new ArrayList<>();
        int splitDepth = 0;
        for (Map<String,String> step : executionPath) {
            String indent = "    ".repeat(3 + splitDepth);
            boolean splitter = "splitter".equals(step.get("method"));
            boolean filterDecision = "true".equals(step.get("filterDecision"));
            splitSteps.add(Map.of("method", step.get("method"), "name", step.get("name"),
                    "indent", indent, "splitter", splitter, "filterDecision", filterDecision, "index", splitDepth + 1));
            if (splitter || filterDecision) {
                splitClosings.add(0, indent);
                splitDepth++;
            }
        }
        values.put("splitSteps", splitSteps);
        values.put("splitClosings", splitClosings);
        automaticPath &= !splitterPath && !filterPath;
        ComponentMeta inputMeta = flow.getConsumer().getComponentMeta();
        boolean observationOnly = automaticPath && flow.getFlowRoute().getFlowElements().size() == 1
                && "self-generating".equals(inputMeta.getFlowTestInputMode())
                && inputMeta.getFlowTestInputModeInvalidatedByProperties().stream().allMatch(name ->
                    flow.getConsumer().getProperty(name) == null || flow.getConsumer().getProperty(name).valueNotSet())
                && flow.getFlowRoute().getFlowElements().get(0).getComponentMeta().isFlowTestObservationOnly();
        values.put("scheduledContext", "scheduled-context".equals(inputMeta.getFlowTestInputMode())
                && inputMeta.getFlowTestInputModeInvalidatedByProperties().stream().allMatch(name ->
                    flow.getConsumer().getProperty(name) == null || flow.getConsumer().getProperty(name).valueNotSet()));
        values.put("triggerOnly", Boolean.TRUE.equals(values.get("scheduledContext"))
                && executionPath.stream().anyMatch(step -> "broker".equals(step.get("method"))));
        String implementation = flow.getConsumer().getPropertyValueAsString("userImplementedClassName");
        values.put("sampleSubmission", "sample-submission".equals(inputMeta.getFlowTestInputMode())
                && implementation != null && !implementation.isBlank());
        values.put("sampleConsumerClass", implementation == null ? "" :
                (implementation.contains(".") ? implementation : GeneratorUtils.getUserImplementedClassesPackageName(module, flow) + "." + implementation));
        values.put("expectedInitialOutputs", inputMeta.getFlowTestExpectedInitialOutputs());
        values.put("automaticPath", automaticPath);
        values.put("expectedPath", executionPath);
        values.put("componentNames", flow.getFlowElementsNoExternalEndPoints().stream().map(FlowElement::getIdentity).toList());
        ComponentProperty destination = flow.getConsumer().getProperty("destinationJndiName");
        boolean jmsConsumer = "org.ikasan.component.endpoint.jms.spring.consumer.JmsContainerConsumer".equals(
                flow.getConsumer().getComponentMeta().getImplementingClass())
                && !"true".equalsIgnoreCase(flow.getConsumer().getPropertyValueAsString("pubSubDomain"))
                && destination != null && !destination.valueNotSet()
                && destination.getMeta().getPropertyConfigFileLabel() != null;
        List<FlowElement> jmsOutputs = flow.getFlowElementsNoExternalEndPoints().stream().filter(e -> e.getComponentMeta().isProducer()).toList();
        FlowTestDelivery delivery = FlowTestDelivery.forProducers(jmsOutputs);
        delivery.contributeTo(values);
        String jmsOutputKey = "";
        if (jmsOutputs.size() == 1) {
            FlowElement output = jmsOutputs.get(0);
            ComponentProperty outputDestination = output.getProperty("destinationJndiName");
            if ("org.ikasan.component.endpoint.jms.spring.producer.ArjunaJmsTemplateProducer".equals(output.getComponentMeta().getImplementingClass())
                    && !"true".equalsIgnoreCase(output.getPropertyValueAsString("pubSubDomain"))
                    && outputDestination != null && !outputDestination.valueNotSet()
                    && outputDestination.getMeta().getPropertyConfigFileLabel() != null) {
                jmsOutputKey = StudioBuildUtils.substitutePlaceholderInLowerCase(
                        module, flow, output, outputDestination.getMeta().getPropertyConfigFileLabel());
            }
        }
        values.put("jmsOutputKey", jmsOutputKey);
        values.put("jmsConsumer", jmsConsumer);
        boolean objectMessageInput = false;
        boolean mapMessageInput = false;
        String objectInputType = "java.io.Serializable";
        // Only infer along the initial linear route; do not look through arbitrary transformations/branches.
        if (jmsConsumer) {
            for (FlowElement element : flow.getFlowRoute().getFlowElements()) {
                if (element.getComponentMeta().isFlowTestPassThroughFilter()) continue;
                if (!objectMessageInput) {
                    String input = element.getEffectiveInputTypeDescription();
                    String output = element.getEffectiveOutputTypeDescription();
                    mapMessageInput = input != null && input.matches("(javax|jakarta)\\.jms\\.MapMessage")
                            || input != null && input.matches("(javax|jakarta)\\.jms\\.Message")
                            && output != null && output.matches("(javax|jakarta)\\.jms\\.MapMessage");
                    if (mapMessageInput) break;
                    objectMessageInput = "org.ikasan.component.converter.jms.ObjectMessageToObjectConverter"
                            .equals(element.getComponentMeta().getImplementingClass());
                    if (!objectMessageInput) break;
                } else {
                    String declared = element.getEffectiveInputTypeDescription();
                    if (declared != null && declared.matches("[a-zA-Z_$][\\w$]*(\\.[a-zA-Z_$][\\w$]*)+"))
                        objectInputType = declared;
                    break;
                }
            }
        }
        values.put("objectMessageInput", objectMessageInput);
        values.put("mapMessageInput", mapMessageInput);
        values.put("objectInputType", objectInputType);
        // Infer the observed payload from the last upstream component on an unambiguous linear path.
        // Producers are terminal in metadata, but afterFlowElement still observes their input payload.
        String objectOutputType = "";
        if (automaticPath) {
            String payloadType = flow.getConsumer().getEffectiveOutputTypeDescription();
            for (FlowElement element : flow.getFlowRoute().getFlowElements()) {
                if (element.getComponentMeta().isProducer()) break;
                if (element.getComponentMeta().isFlowTestPassThroughFilter()) continue;
                payloadType = element.getEffectiveOutputTypeDescription();
            }
            if (payloadType != null && payloadType.matches("[a-zA-Z_$][\\w$]*(\\.[a-zA-Z_$][\\w$]*)+")
                    && !payloadType.startsWith("java.") && !payloadType.startsWith("javax.")
                    && !payloadType.startsWith("jakarta.") && !payloadType.startsWith("org.ikasan.")
                    && !payloadType.startsWith("org.quartz.")) objectOutputType = payloadType;
        }
        values.put("objectOutputType", objectOutputType);
        // File-input scenarios use independent text fixtures unless an actual business object was inferred.
        boolean resourceExpectedOutputs = delivery.usesResources()
                || (isolatedFiles && !jmsOutputs.isEmpty() && !(jmsOutputs.size() == 1 && !objectOutputType.isEmpty()));
        values.put("resourceExpectedOutputs", resourceExpectedOutputs);


        values.put("jmsInputKey", jmsConsumer ? StudioBuildUtils.substitutePlaceholderInLowerCase(
                module, flow, flow.getConsumer(), destination.getMeta().getPropertyConfigFileLabel()) : "");
        ComponentProperty patternProperty = flow.getConsumer().getProperty("filenamePattern");
        boolean ftpInput = flow.getConsumer().getComponentMeta().supportsTestFtpServer()
                && patternProperty != null && !patternProperty.valueNotSet()
                && patternProperty.getMeta().getPropertyConfigFileLabel() != null;
        boolean sftpInput = flow.getConsumer().getComponentMeta().supportsTestSftpServer()
                && patternProperty != null && !patternProperty.valueNotSet()
                && patternProperty.getMeta().getPropertyConfigFileLabel() != null;
        values.put("sftpInput", sftpInput);
        values.put("sftpInputPatternKey", sftpInput ? StudioBuildUtils.substitutePlaceholderInLowerCase(
                module, flow, flow.getConsumer(), patternProperty.getMeta().getPropertyConfigFileLabel()) : "");
        values.put("ftpInput", ftpInput);
        values.put("ftpInputPatternKey", ftpInput ? StudioBuildUtils.substitutePlaceholderInLowerCase(
                module, flow, flow.getConsumer(), patternProperty.getMeta().getPropertyConfigFileLabel()) : "");
        values.put("scheduled", flow.getConsumer().getComponentMeta().isTimeEventConsumer());
        values.put("producers", flow.getFlowElementsNoExternalEndPoints().stream()
                .filter(e -> e.getComponentMeta().isProducer()).map(FlowElement::getIdentity).toList());
        values.put("groupId", IkasanPomModel.groupId(parent));
        values.put("artifactId", parent.getArtifactId());
        values.put("version", IkasanPomModel.version(parent));
        values.put("applicationGroupId", application.getGroupId() == null ? IkasanPomModel.groupId(parent) : application.getGroupId());
        values.put("applicationArtifactId", application.getArtifactId());
        values.put("applicationVersion", application.getVersion() == null ? IkasanPomModel.version(parent) : application.getVersion());
        String path = testPath(flow);
        Map<String, String> files = new LinkedHashMap<>();
        files.put(ModuleTestWiring.PATH, ModuleTestWiring.create(module));
        if (!observationOnly) {
            if (ftpInput || sftpInput || isolatedFiles) addSampleResources(files, flow.getIdentity(), flow.getConsumer().getIdentity());
            if (resourceExpectedOutputs) {
                for (FlowElement output : jmsOutputs) addSampleResources(files, flow.getIdentity(), output.getIdentity());
            }
        }
        if (jmsConsumer) files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/ModuleJmsTestConfig.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "moduleJmsTestConfigTemplate_en.ftl", values));
        if (jmsConsumer) files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/utils/JmsFlowTestSupport.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "jmsFlowTestSupportTemplate_en.ftl", values));
        files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/utils/ScheduledEventFixture.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "scheduledEventFixtureTemplate_en.ftl", values));
        files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/FlowTestSupportFingerprint.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "flowTestSupportFingerprintTemplate_en.ftl", values));
        files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/utils/FileInputFixture.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "fileInputFixtureTemplate_en.ftl", values));
        files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/utils/FtpInputFixture.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "ftpInputFixtureTemplate_en.ftl", values));
        files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/utils/LocalSftpTestServer.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "localSftpTestServerTemplate_en.ftl", values));
        files.put(TEST_PROPERTIES_PATH, FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "moduleFlowTestPropertiesTemplate_en.ftl", values));
        files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/utils/LocalFtpTestServer.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "localFtpTestServerTemplate_en.ftl", values));
        files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/utils/FileDeliveryBatchAssertions.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "fileDeliveryBatchAssertionsTemplate_en.ftl", values));
        files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/utils/FileDeliveryAssertions.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "fileDeliveryAssertionsTemplate_en.ftl", values));
        files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/utils/OutputTextSupport.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "outputTextSupportTemplate_en.ftl", values));
        files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/utils/LocalSmtpTestServer.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "localSmtpTestServerTemplate_en.ftl", values));
        files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/utils/FlowTestFailureCapture.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "flowTestFailureCaptureTemplate_en.ftl", values));
        files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/utils/FlowTestFailureDiagnostics.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "flowTestFailureDiagnosticsTemplate_en.ftl", values));
        files.put("user-flow-tests/src/test/java/org/ikasan/studio/flowtests/support/utils/FlowTestBatch.java",
                FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "flowTestBatchTemplate_en.ftl", values));
        files.put(SUPPORT_PATH, FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "moduleFlowTestSupportTemplate_en.ftl", values));
        files.put(path, FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), observationOnly ? "flowObservationTestTemplate_en.ftl" : "flowTestTemplate_en.ftl", values));
        String testPom = FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "flowTestPomTemplate_en.ftl", values);
        if (parent.getModules().contains("jar")) {
            Model tests = new MavenXpp3Reader().read(new StringReader(testPom));
            ApplicationLayout.configureFlowTests(tests);
            StringWriter writer = new StringWriter();
            new MavenXpp3Writer().write(writer, tests);
            testPom = writer.toString();
        }
        files.put("user-flow-tests/pom.xml", testPom);
        files.put("user-flow-tests/README.md", """
                # Flow tests

                These are developer-owned scaffolds using the actual generated application.
                Flow tests live in org.ikasan.studio.flowtests; module wiring lives in its support package.
                Reusable fixtures, assertions and local test servers live in support.utils.
                Utilities are created only when missing and are preserved during shared module setup refreshes.
                Model edits do not require utility regeneration; Studio fixes or Ikasan upgrades may require reviewed updates.
                Existing helpers in the old package are retained. Port custom setup before adopting the new support package.
                Scenario tests use IkasanFlowTestRule; continuous-source observation tests use a bounded counting listener.
                Standard scenarios surface component failures with the flow/component, incoming payload type and original cause.
                This is a success-scenario check; deliberately expected failure/recovery paths need custom observation.
                JMS MapMessage input is inferred from the first component's declared input, or an initial
                Message-to-MapMessage guard. These tests use sendMap with Map fixtures; review the map keys
                against the converter configuration. sendObject(map) creates the wrong JMS message kind.
                Existing JMS helpers need a reviewed update if they lack sendMap; they are never overwritten automatically.
                JMS input normally starts with text. An initial ObjectMessageToObjectConverter selects sendObject and
                object payloads in createInputOutputBatches: populate its TODO with serializable business objects.
                A downstream declared input class is a fixture hint, not automatically constructed business data.
                Existing utils/JmsFlowTestSupport.java is preserved. If it lacks sendObject, archive it outside the .java
                extension and generate again to recreate the missing helper; review/reapply customisations.
                New tests run immediately, starting the configured application and fixtures; no review flag is required.
                Direct self-generating-source/discard-sink observation tests have only TODO 1–2: review settings and observation expectations.
                They check any meta-pack initial payload sequence, count later events, and stop the test flow only during teardown.
                Other scenarios follow TODO 1–4 in the Java test: define input collections per batch, select producer outputs and expected results,
                review component-path expectations, and review shared test connections. Tests run immediately; use failures to guide completion of the TODOs.
                Configure shared test connections in src/test/resources/module-test.properties (UTF-8).
                Studio flow/component renames update recognised test names, property references and fixture directories.
                Business assertions, expected values and custom test class names are preserved.
                Flow renames also rename test classes/files still using the generated name, updating Java references
                and supported run configurations. Conflicting names block the rename.
                Review any custom references reported by Studio, then rebuild and rerun existing tests.
                For remaining stale settings after custom or external refactoring, use Refresh test properties (archive existing) in Generate Flow Tests
                to rebuild settings from the model while keeping business tests and fixtures.
                Review custom settings in the properties backup before running tests.
                For plain FTP endpoints, set test.ftp.enabled=true to start a disposable loopback FTP server per test.
                Local FTP consumers use test.ftp.consumer.min-age-seconds=0 so complete fixtures are immediately discoverable.
                This overrides all module FTP connections and directories; inspect/seed context.getBean(LocalFtpTestServer.class).root().
                Closing the context stops the server; JUnit then removes its temporary files after the test. FTPS requires a separate service.
                The Generate Flow Test dialog can enable local FTP and regenerate shared setup, archiving existing files.
                Unchecked leaves settings unchanged. Selecting FTP preserves unrelated properties and custom credentials.
                For SFTP endpoints, select the local test SFTP option or set test.sftp.enabled=true.
                This starts an embedded SSH server with a generated trusted host key and separate temporary endpoint directories.
                No installed SSH service or Docker is needed. test.sftp.consumer.min-age-seconds defaults to zero.
                localSftpDirectory(context, flowName, componentName) exposes each endpoint directory for input/delivery assertions.
                For email endpoints, the local SMTP option enables test.smtp.enabled=true and a fresh embedded inbox.
                verifyReceivedOutput checks real SMTP delivery against expected email-body resources.
                Review multiple-recipient/attachment assertions using localSmtpServer(context).receivedMessages().
                SMTP configuration overrides affect only the test application's mail producers; mail is never forwarded.
                Skip Existing preserves existing support and still creates missing flow tests and resources.
                Archive and regenerate shared module setup when endpoint mappings change.
                To adopt a utility fix, back up the affected utility and remove it before generating again.
                Missing GreenMail and FTP/MINA dependencies are added to an existing test POM with a backup; other contents are preserved.
                ModuleFlowTestSupport.java loads that file and enforces isolated H2 and test-only startup settings.
                Missing sample-consumer fixture-input defaults are added with a backup; explicit values are preserved.
                Set a fixture-input flag false to retain polling across regeneration; adapt the input scenario accordingly.
                Absent settings retain application defaults; review them before starting the whole module context.
                Each scenario opens and closes a fresh context; contexts and service state are not shared across tests.
                Override prepareFixtures(context) to initialise instance fixtures after Spring starts, before the flow starts.
                cleanupFixtures(context) runs before Spring closes, even after partial setup or test failure.
                Cleanup failures are suppressed onto the original failure; tolerate partially initialised fixtures.
                Standard tests use runBatches with createInputOutputBatches, supplyInput and an optional receiver callback.
                The number of definitions is the batch count; each input list is submitted in the same running flow.
                Expected output values are grouped by producer and ordered within each producer, not across branches.
                Business objects must implement equals and matching hashCode. String expectations use formatOutputText.
                An empty output list means no delivery during the observation window; omitted producers are ignored.
                Outputs need not match input counts. Customise path expectations for routing, filtering and splitting.
                Increase test.scenario.timeout-seconds for large/slow collections; the default total limit is 60 + 10 * delivery timeout.
                Legacy runTest calls continue to run two batches.
                verifyFlow supplies the common lifecycle and two-delivery checks; verifyScenario supports
                deliberate rejection/branch scenarios with explicit expectations and output/absence assertions.
                For JMS queue scaffolds configure test.jms.broker-url and the flow's matching isolated broker/destinations
                in module-test.properties. ModuleJmsTestConfig uses ActiveMQ; adapt it for another provider.
                Test configuration classes can be supplied through testConfigurationClasses(); retrieve sample beans
                from the context explicitly (these tests do not use SpringRunner field injection).
                Flow-specific input overrides remain in the individual test. The support file is created if missing,
                otherwise preserved unless you explicitly select archive and regenerate shared setup.
                Model-dependent connections and flow names are in generated/src/main/resources/studio-flow-test-wiring.json.
                Normal code generation refreshes that file automatically. Shared support needs explicit refresh only
                for a support schema or meta-pack upgrade. Business test names and expected results remain yours to review.
                Consult ../LOCAL_TEST_ENVIRONMENT.md for test services. Never point tests at production systems.
                Test-only MANUAL startup does not change the model or normal application startup settings.

                Run from the project root: `mvn -pl user-flow-tests -am test`.
                For one test: `mvn -pl user-flow-tests -am -Dtest=YourFlowTest -Dsurefire.failIfNoSpecifiedTests=false test`.
                Override assertOutput(Object actual, int batch) for business-object field assertions and call
                runTest(PRODUCER_NAME); this bypasses formatOutputText conversion.
                With text assertions, false uses toString(), not object equality.
                DECODE_OUTPUT_CONTENT_AS_TEXT enables content comparison for Ikasan Payload, bytes, files/paths/file lists and JMS TextMessage.
                It uses UTF-8, rejects unsupported types and never acknowledges/consumes JMS messages; override formatOutputText for other formats.
                Set it false to retain String.valueOf. Receiver delivery assertions remain separate.
                FIRST_BATCH_INPUT and SECOND_BATCH_INPUT define scenario data independently of expected outputs.
                Resource-based scenarios create missing first.txt and second.txt sample fixtures under src/test/resources/<flow>/<component>/.
                Spaces in directory names become underscores. Existing files are preserved, including when regenerating tests.
                Replace sample contents with meaningful input and independent expected outputs before enabling the test.
                Shared assertFileContents / assertDeliveredFileContents wait for exact UTF-8 file delivery and contents.
                Isolated FTP tests check all accumulated output files using localFtpDirectory(context): one new file per batch.
                Adapt assertions for overwrites/checksums; unknown remote receiver locations retain explicit guards.
                For SFTP/remote FTP, inspect the test server filesystem or download files first; these helpers do not access remote paths.
                Assert actual delivery at external receivers as well as observed flow payloads. For routers, assert
                every expected branch and absence of unwanted deliveries. For exclusions, assert stored exclusions
                and delivery of subsequent valid input. Component invocation alone proves none of these.
                Scheduled tests explicitly trigger the consumer; separately verify real scheduling and pacing.
                Isolated test flows stop during teardown; production/demo flows must stay running between batches.

                Migration updates the inherited version.ikasan dependency. Studio never regenerates these tests.
                Run before and after migration; review framework API changes if a future major version needs them.
                Keep assertions unchanged when comparing behaviour. Add application-specific timeouts and reliable
                cleanup for any local services you start. A stuck JVM is a test/shutdown failure, not a passing run.
                """);
        String updated = rootPom;
        if (!parent.getModules().contains("user-flow-tests")) {
            parent.addModule("user-flow-tests");
            StringWriter writer = new StringWriter();
            new MavenXpp3Writer().write(writer, parent);
            updated = writer.toString();
        }
        return new Scaffold(updated, path, Collections.unmodifiableMap(files));
    }
    private static void addSampleResources(Map<String, String> files, String flowName, String componentName) {
        // Match noSpaces() in the generated test without allowing names to escape their resource directory.
        for (String name : List.of(flowName, componentName)) {
            if (name.isBlank() || name.equals(".") || name.equals("..") || name.contains("/") || name.contains("\\")) {
                throw new IllegalArgumentException("Test resource directory requires a flow/component name without path separators: " + name);
            }
        }
        String directory = "user-flow-tests/src/test/resources/" + flowName.replace(' ', '_')
                + "/" + componentName.replace(' ', '_') + "/";
        files.put(directory + "first.txt", "first expected payload");
        files.put(directory + "second.txt", "second expected payload");
    }

}
