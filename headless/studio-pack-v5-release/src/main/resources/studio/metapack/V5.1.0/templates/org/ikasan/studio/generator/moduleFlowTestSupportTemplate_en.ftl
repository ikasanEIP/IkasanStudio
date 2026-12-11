package org.ikasan.studio.flowtests.support;

import org.ikasan.studio.flowtests.support.FlowTestSupportFingerprint;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.ikasan.studio.flowtests.support.utils.LocalSftpTestServer;
import org.ikasan.studio.flowtests.support.utils.FlowTestFailureCapture;
import org.ikasan.studio.flowtests.support.utils.FlowTestBatch;
import org.ikasan.studio.flowtests.support.utils.FlowTestFailureDiagnostics;
import org.ikasan.studio.flowtests.support.utils.LocalFtpTestServer;
import org.ikasan.studio.flowtests.support.utils.FileDeliveryAssertions;
import org.ikasan.studio.flowtests.support.utils.FileDeliveryBatchAssertions;
import org.ikasan.studio.flowtests.support.utils.OutputTextSupport;
import org.ikasan.studio.flowtests.support.utils.LocalSmtpTestServer;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.ikasan.studio.flowtests.support.utils.ScheduledEventFixture;

import java.util.Arrays;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import org.ikasan.spec.flow.Flow;
import org.ikasan.spec.flow.FlowElement;
import org.ikasan.spec.flow.FlowEvent;
import org.ikasan.spec.flow.FlowEventListener;
import org.ikasan.spec.module.Module;
import org.ikasan.testharness.flow.rule.IkasanFlowTestRule;
import org.junit.Rule;
import org.junit.rules.Timeout;
import org.junit.rules.TemporaryFolder;
import org.junit.rules.RuleChain;
import org.junit.rules.TestRule;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Developer-owned shared setup. Each call creates a NEW application, never a cached/static context. */
public abstract class ModuleFlowTestSupport {
    private volatile RuntimeException outputTextFailure;
    private FlowTestFailureCapture processingFailures;
    private int deliveryTimeoutSeconds = 10;
    private final TemporaryFolder ftpTestDirectory = TemporaryFolder.builder().assureDeletion().build();

    // Wiring schema changes require an explicit support upgrade; model edits only regenerate the JSON resource.
    private static final int WIRING_SCHEMA_VERSION = 1;
    private static final String SUPPORT_META_PACK = "${supportMetaPack}";
    private JsonNode testWiring;

    private JsonNode testWiring() throws IOException {
        if (testWiring == null) {
            try (InputStream input = ModuleFlowTestSupport.class.getResourceAsStream("/studio-flow-test-wiring.json")) {
                if (input == null) throw new IOException("Missing studio-flow-test-wiring.json. Regenerate application code and rebuild generated resources.");
                testWiring = new ObjectMapper().readTree(input);
            }
            if (testWiring == null || testWiring.path("schemaVersion").asInt() != WIRING_SCHEMA_VERSION)
                throw new IOException("Unsupported flow-test wiring schema. Refresh shared flow-test support.");
            Set<String> fields = new java.util.HashSet<>();
            testWiring.path("modelFields").forEach(field -> fields.add(field.asText()));
            FlowTestSupportFingerprint.verify(testWiring.path("modelFingerprint").asText(), fields);
        }
        return testWiring;
    }

    /** Positive per-delivery wait, shared by producer, file, JMS and path assertions. */
    public static int deliveryTimeoutSeconds(String value) {
        try {
            int seconds = Integer.parseInt(value);
            if (seconds > 0) return seconds;
        } catch (NumberFormatException invalid) { /* Report the setting, not a parser failure. */ }
        throw new IllegalArgumentException("test.delivery.timeout-seconds must be a positive whole number");
    }

    /** Allow startup/cleanup plus multiple sequential delivery waits without a fixed 60-second cap. */
    @Rule
    public TestRule scenarioRules() throws IOException {
        // Do not call scenario overrides here: they can allocate temporary directories/services.
        Map<String, String> properties = moduleTestProperties();
        int seconds = deliveryTimeoutSeconds(properties.getOrDefault("test.delivery.timeout-seconds", "10"));
        // JUnit removes files after the test/context cleanup, and reports deletion failures.
        return RuleChain.outerRule(ftpTestDirectory).around(Timeout.seconds(deliveryTimeoutSeconds(properties.getOrDefault("test.scenario.timeout-seconds",
                String.valueOf(60L + 10L * seconds)))));
    }
    /**
     * Reloads shared test settings from the UTF-8 properties file into a fresh map.
     * Fails if the file is missing rather than silently using application connection defaults.
     *
     * TODO: Review module-wide connections in src/test/resources/module-test.properties.
     * Consult LOCAL_TEST_ENVIRONMENT.md for test values.
     * The whole module's Spring context is loaded. Other components may connect to external
     * services during startup even when their flows are MANUAL. Do not use production endpoints.
     * No credentials are copied from the model into the properties file.
     * For test services you start, use JUnit @Before/@After methods with reliable cleanup,
     * including partial startup failure. Do not stop services owned by another application.
     * If no other components connect during startup, no connection changes are needed.
     * Regenerating this class archives it first and preserves module-test.properties.
     */
    protected Map<String, String> moduleTestProperties() throws IOException {
        JsonNode wiring = testWiring();
        Properties loaded = new Properties();
        try (InputStream input = ModuleFlowTestSupport.class.getResourceAsStream("/module-test.properties")) {
            if (input == null) throw new IOException(
                    "Missing src/test/resources/module-test.properties in user-flow-tests; generate or restore it before testing.");
            loaded.load(new InputStreamReader(input, StandardCharsets.UTF_8));
        }
        Map<String, String> properties = new LinkedHashMap<>();
        for (JsonNode implementation : wiring.path("sampleConsumerClasses"))
            properties.put("studio.sample-consumer." + implementation.asText() + ".fixture-input-enabled", "true");
        String brokerKey = wiring.path("jmsBrokerPropertyKey").asText();
        if (!brokerKey.isBlank()) properties.put("test.jms.broker-url", "${r"${"}" + brokerKey + "}");
        for (String key : loaded.stringPropertyNames()) properties.put(key, loaded.getProperty(key));
        return properties;
    }

    /**
     * Replaces literal spaces with underscores in a resource-directory segment.
     * Does not change runtime names, trim text or sanitise other filesystem characters.
     * @param name non-null flow/component name
     * @return the name with spaces replaced
     */
    protected static String noSpaces(String name) {
        return name.replace(' ', '_');
    }

    /**
     * Reads a classpath fixture as UTF-8 text, preserving whitespace and line endings.
     * @param resourcePath path relative to {@code src/test/resources}; leading slash optional
     * @return the complete fixture text, suitable for expected business payloads
     * @throws IllegalArgumentException if the resource does not exist
     * @throws UncheckedIOException if reading fails
     */
    protected static String readTestResource(String resourcePath) {
        String path = resourcePath.startsWith("/") ? resourcePath : "/" + resourcePath;
        try (InputStream input = ModuleFlowTestSupport.class.getResourceAsStream(path)) {
            if (input == null) throw new IllegalArgumentException(
                    "Missing test resource " + path + "; add it under user-flow-tests/src/test/resources");
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot read test resource " + path, failure);
        }
    }

    /** Fresh scenario overrides for each test invocation; shared settings come from module-test.properties. */
    protected Map<String, String> flowTestProperties() {
        return new LinkedHashMap<>();
    }

    /**
     * Starts a fresh application with shared settings followed by scenario overrides.
     * Enforces a random HTTP port, unique in-memory H2 database and MANUAL flow startup.
     * The caller owns the returned context and must close it with try-with-resources.
     */
    protected final ConfigurableApplicationContext openTestApplication(Map<String, String> flowProperties) throws Exception {
        outputTextFailure = null;
        Map<String, String> properties = new LinkedHashMap<>(moduleTestProperties());
        properties.putAll(flowProperties); // Flow-specific settings override shared connections.
        String brokerOverride = properties.get("test.jms.broker-url");
        String generatedBrokerReference = "${r"${"}" + testWiring().path("jmsBrokerPropertyKey").asText() + "}";
        if (brokerOverride != null && !brokerOverride.equals(generatedBrokerReference)) {
            for (JsonNode key : testWiring().path("jmsBrokerPropertyKeys"))
                properties.putIfAbsent(key.asText(), brokerOverride);
        }
        deliveryTimeoutSeconds = deliveryTimeoutSeconds(properties.getOrDefault("test.delivery.timeout-seconds", "10"));
        // Enforced isolation is scoped to this test application, never the saved Studio model.
        properties.put("server.port", "0");
        properties.put("datasource.url", "jdbc:h2:mem:flowtest_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        properties.put("ikasan.module.activator.startup.type.defaultStartupType", "MANUAL");
        int flowIndex = 0;
        for (JsonNode name : testWiring().path("flowNames"))
            properties.put("ikasan.module.activator.startup.type.flowStartupTypes[" + flowIndex++ + "]", name.asText() + ",MANUAL");
        List<Class<?>> sources = new ArrayList<>();
        sources.add(Class.forName("org.ikasan.studio.boot.Application"));
        Collections.addAll(sources, testConfigurationClasses());
        LocalSftpTestServer sftp = null;
        LocalFtpTestServer ftp = null;
        LocalSmtpTestServer smtp = null;
        ConfigurableApplicationContext startedContext = null;
        try {
            if (Boolean.parseBoolean(properties.getOrDefault("test.ftp.enabled", "false"))) {
                ftp = LocalFtpTestServer.start(properties, ftpTestDirectory.newFolder().toPath());
                for (JsonNode endpoint : testWiring().path("ftpEndpoints")) {
                    ftp.configure(properties, endpoint.path("name").asText(), endpoint.path("secure").asBoolean(false),
                            endpoint.path("remoteHost").asText(), endpoint.path("remotePort").asText(),
                            endpoint.path("username").asText(), endpoint.path("password").asText(), endpoint.path("directory").asText());
                }
            }
            if (Boolean.parseBoolean(properties.getOrDefault("test.smtp.enabled", "false"))) {
                smtp = LocalSmtpTestServer.start();
            }
            if (Boolean.parseBoolean(properties.getOrDefault("test.sftp.enabled", "false"))) {
                sftp = LocalSftpTestServer.start(properties, ftpTestDirectory.newFolder().toPath());
            }
            SpringApplication application = new SpringApplication(sources.toArray(new Class<?>[0]));
            LocalSftpTestServer ownedSftp = sftp;
            if (ownedSftp != null) application.addInitializers(context -> {
                context.getBeanFactory().registerSingleton("studioLocalSftpTestServer", ownedSftp);
                ((DefaultListableBeanFactory) context.getBeanFactory())
                        .registerDisposableBean("studioLocalSftpTestServer", ownedSftp::close);
            });
            LocalFtpTestServer ownedFtp = ftp;
            if (ownedFtp != null) application.addInitializers(context -> {
                context.getBeanFactory().registerSingleton("studioLocalFtpTestServer", ownedFtp);
                // Register before application beans so the server is destroyed after the flows.
                ((DefaultListableBeanFactory) context.getBeanFactory())
                        .registerDisposableBean("studioLocalFtpTestServer", ownedFtp::close);
            });
            LocalSmtpTestServer ownedSmtp = smtp;
            if (ownedSmtp != null) application.addInitializers(context -> {
                context.getBeanFactory().registerSingleton("studioLocalSmtpTestServer", ownedSmtp);
                ((DefaultListableBeanFactory) context.getBeanFactory())
                        .registerDisposableBean("studioLocalSmtpTestServer", ownedSmtp::close);
            });
            String[] arguments = properties.entrySet().stream()
                    .map(entry -> "--" + entry.getKey() + "=" + entry.getValue()).toArray(String[]::new);
            application.addInitializers(context -> {
                for (String key : properties.keySet()) {
                    try { context.getEnvironment().getProperty(key); }
                    catch (IllegalArgumentException invalidReference) {
                        throw new IllegalStateException("Review module-test.properties or scenario overrides: property '"
                                + key + "' refers to a missing or invalid application property. "
                                + "Shared configuration is checked for the whole module. Flow or component renames can change property keys. In Generate Flow Tests, select Refresh test properties (archive existing), then review custom settings against the archived file.", invalidReference);
                    }
                }
            });
            startedContext = application.run(arguments);
            if (ftp != null) {
                Module<Flow> module = startedContext.getBean(Module.class);
                for (JsonNode endpoint : testWiring().path("ftpEndpoints")) {
                    if (endpoint.path("consumer").asBoolean()) ftp.configureConsumer(module.getFlow(endpoint.path("flow").asText())
                            .getFlowElement(endpoint.path("component").asText()).getFlowComponent(), properties);
                }
            }
            if (sftp != null) {
                Module<Flow> module = startedContext.getBean(Module.class);
                for (JsonNode endpoint : testWiring().path("sftpEndpoints")) {
                    String flow = endpoint.path("flow").asText(), component = endpoint.path("component").asText();
                    sftp.configure(module.getFlow(flow).getFlowElement(component).getFlowComponent(),
                            flow, component, endpoint.path("consumer").asBoolean(), properties);
                }
            }
            if (smtp != null) {
                Module<Flow> module = startedContext.getBean(Module.class);
                for (JsonNode endpoint : testWiring().path("smtpEndpoints"))
                    smtp.configure(module.getFlow(endpoint.path("flow").asText())
                            .getFlowElement(endpoint.path("component").asText()).getFlowComponent());
            }
            return startedContext;
        } catch (Exception | Error failure) {
            if (startedContext != null) try { startedContext.close(); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
            if (smtp != null) try { smtp.close(); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
            if (sftp != null) try { sftp.close(); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
            if (ftp != null) try { ftp.close(); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
    /** Override to add scenario-specific Spring configuration classes to each fresh application. */
    protected Class<?>[] testConfigurationClasses() { return new Class<?>[0]; }

    // Defaults preserve older developer-owned tests that use verifyFlow/verifyScenario directly.
    /** Returns the exact model flow name, including spaces; resource-path normalisation does not apply here. */
    protected String getFlowName() {
        throw new UnsupportedOperationException("Override getFlowName() before using runTest()");
    }
    /**
     * Defines component invocation expectations before flow startup, including both input batches.
     * This checks the journey only; use {@link #verifyReceivedOutput} for actual receiver delivery.
     */
    protected void defineExpectedPath(IkasanFlowTestRule harness) {
        throw new UnsupportedOperationException("Define the expected component path");
    }
    /** Override to extract stable business content from the observed producer payload. */
    protected String formatOutputText(Object payload) { return outputText(payload); }

    /** @deprecated Override formatOutputText instead. Retained for existing developer tests. */
    @Deprecated
    protected String outputText(Object payload) { return String.valueOf(payload); }

    /** @deprecated Use formatOutputText(payload, decodeContent) instead. */
    @Deprecated
    protected final String outputText(Object payload, boolean decodeContent) {
        return formatOutputText(payload, decodeContent);
    }

    /** Explicit content conversion; false retains the original String.valueOf behaviour. */
    protected final String formatOutputText(Object payload, boolean stringifyActualOutput) {
        try {
            return stringifyActualOutput ? OutputTextSupport.stringify(payload) : String.valueOf(payload);
        } catch (RuntimeException failure) {
            outputTextFailure = failure;
            throw failure;
        }
    }

    /** Business scenario executed within one owned application context; exceptions fail the test. */
    @FunctionalInterface
    protected interface TestScenario {
        void run(ConfigurableApplicationContext context) throws Exception;
    }
    /** Supplies batch 1 or 2 through the real consumer using the same context and test rule. */
    @FunctionalInterface
    protected interface ContextBatchInput {
        void send(ConfigurableApplicationContext context,
                  IkasanFlowTestRule harness, int batch) throws Exception;
    }

    /**
     * Prepares instance fixtures once per test after Spring starts, before the test flow starts.
     * Override to build expected objects, load resources or seed data through Spring beans.
     * Use supplyInput for per-batch preparation after the flow starts. The default does nothing.
     * @param context the active application context owned by this test
     * @throws Exception if fixture preparation fails; cleanupFixtures will still run
     */
    protected void prepareFixtures(ConfigurableApplicationContext context) throws Exception { }

    /**
     * Releases custom fixtures once per test before Spring closes, including after partial setup.
     * Runs after the standard runner stops the test flow. Tolerate uninitialised fixture fields.
     * Failures are suppressed onto any setup/scenario failure so the original cause is retained.
     * Not called when application startup itself fails, since no fixture setup has begun.
     * The default does nothing; do not close the context or resources owned by Spring/JUnit here.
     * @param context the still-active application context owned by this test
     * @throws Exception if fixture cleanup fails
     */
    protected void cleanupFixtures(ConfigurableApplicationContext context) throws Exception { }

    /**
     * Compatibility for older developer-owned tests that explicitly opted into a review guard.
     * New tests use the overload without a boolean; remove the flag argument to adopt that behaviour.
     */
    @Deprecated
    protected final void runTest(boolean configured, TestScenario scenario) throws Exception {
        assertTrue("This legacy test has not been marked reviewed. Set its flag to true or remove the boolean argument.", configured);
        runTest(scenario);
    }

    /**
     * Compatibility for older developer-owned tests that explicitly opted into a review guard.
     * New tests use the overload without a boolean; remove the flag argument to adopt that behaviour.
     */
    @Deprecated
    protected final void runTest(boolean configured, String output) throws Exception {
        assertTrue("This legacy test has not been marked reviewed. Set its flag to true or remove the boolean argument.", configured);
        runTest(output);
    }

    /**
     * Compatibility for older developer-owned tests that explicitly opted into a review guard.
     * New tests use the overload without a boolean; remove the flag argument to adopt that behaviour.
     */
    @Deprecated
    protected final void runTest(boolean configured, String output, String firstExpected, String secondExpected) throws Exception {
        assertTrue("This legacy test has not been marked reviewed. Set its flag to true or remove the boolean argument.", configured);
        runTest(output, firstExpected, secondExpected);
    }

    /**
     * Compatibility for older developer-owned tests that explicitly opted into a review guard.
     * New tests use the overload without a boolean; remove the flag argument to adopt that behaviour.
     */
    @Deprecated
    protected final void runTest(boolean configured, String output, ContextBatchInput input, String firstExpected, String secondExpected) throws Exception {
        assertTrue("This legacy test has not been marked reviewed. Set its flag to true or remove the boolean argument.", configured);
        runTest(output, input, firstExpected, secondExpected);
    }

    /**
     * Compatibility for older developer-owned tests that explicitly opted into a review guard.
     * New tests use the overload without a boolean; remove the flag argument to adopt that behaviour.
     */
    @Deprecated
    protected final void runObservationTest(boolean configured, String producerName) throws Exception {
        assertTrue("This legacy test has not been marked reviewed. Set its flag to true or remove the boolean argument.", configured);
        runObservationTest(producerName);
    }

    /**
     * Compatibility for older developer-owned tests that explicitly opted into a review guard.
     * New tests use the overload without a boolean; remove the flag argument to adopt that behaviour.
     */
    @Deprecated
    protected final void runObservationTest(boolean configured, String producerName, List<String> expectedPayloadValues) throws Exception {
        assertTrue("This legacy test has not been marked reviewed. Set its flag to true or remove the boolean argument.", configured);
        runObservationTest(producerName, expectedPayloadValues);
    }

    /** Fresh context per scenario, closed even if setup, delivery or assertions fail. */
    protected final void runTest(TestScenario scenario) throws Exception {
        fileDeliveryBatches.reset();
        try (ConfigurableApplicationContext context = openTestApplication(flowTestProperties());
             AutoCloseable fixtures = () -> cleanupFixtures(context)) {
            prepareFixtures(context);
            scenario.run(context);
        } catch (AssertionError | Exception failure) {
            throw FlowTestFailureDiagnostics.contextualise(failure.getMessage() == null
                    ? failure.getClass().getName() : failure.getMessage(), failure, getClass());
        }
    }

    /**
     * Supplies batch 1 or 2 through the real consumer; override in the concrete test.
     * Called after startup on the same flow for both batches. Scheduled inputs must be fully
     * prepared before firing the consumer; do not restart the flow or reset application beans.
     * @param context current scenario's application context
     * @param harness rule attached to the already-running flow
     * @param batch one-based batch number (1 or 2)
     * @throws Exception if fixture preparation or sending fails
     */
    protected void supplyInput(ConfigurableApplicationContext context, IkasanFlowTestRule harness,
                               int batch) throws Exception {
        throw new UnsupportedOperationException("Override supplyInput() to provide test data");
    }

    /**
     * Optional business delivery assertion after the selected producer completes and its payload matches.
     * Override to inspect physical files, captured mail, broker messages or downstream state.
     * The default does nothing: component invocation alone does not prove receiver delivery.
     * @param context current scenario's application context
     * @param batch completed batch number (1 or 2)
     * @param expected expected text for this batch, not cumulative previous batches
     * @throws Exception if receiver access or verification fails
     */
    protected void verifyReceivedOutput(ConfigurableApplicationContext context, int batch,
                                        String expected) throws Exception { }

    private String[] expectedTextOutputs;

    /**
     * Checks the original producer payload on the test thread for one-based batch 1 or 2.
     * Override for business objects and assert their fields directly. No text conversion is
     * performed before this hook. The default compares formatOutputText(actual) with the strings
     * supplied to runTest. Payloads are observed by reference, not deep-copied; sources must
     * not mutate previously delivered objects. Assertion failures still trigger flow cleanup.
     */
    protected void assertOutput(Object actual, int batch) throws Exception {
        assertNotNull("Override assertOutput(actual, batch) or supply expected text to runTest", expectedTextOutputs);
        assertEquals("Output for batch " + batch, expectedTextOutputs[batch - 1], formatOutputText(actual));
    }

    /**
     * Runs two batches using assertOutput for business-object comparisons. Override that hook.
     * Calls verifyReceivedOutput after each assertion, with null expected text in this mode.
     * Keeps the same running flow for both batches and checks idle readiness between them.
     */
    protected final void runTest(String output) throws Exception {
        runOutputTest(output, this::supplyInput, null, true);
    }

    /** Runs the standard two-batch scenario; default assertOutput compares the expected text. */
    protected final void runTest(String output,
                                 String firstExpected, String secondExpected) throws Exception {
        runOutputTest(output, this::supplyInput,
                new String[]{firstExpected, secondExpected}, true);
    }

    /** Standard two-batch scenario with an explicit input callback and output assertion hook. */
    protected final void runTest(String output, ContextBatchInput input,
                                 String firstExpected, String secondExpected) throws Exception {
        runOutputTest(output, input, new String[]{firstExpected, secondExpected}, false);
    }

    /** Coordinates raw observations and assertions without converting business objects to strings. */
    private void runOutputTest(String output, ContextBatchInput input,
                               String[] expected, boolean checkReceiver) throws Exception {
        expectedTextOutputs = expected;
        // Legacy runTest overloads explicitly submit two inputs. Collection-based tests derive their count.
        batchInputCount = 2;
        try {
            runTest(context -> observeScenario(context, getFlowName(), output,
                    PayloadObservation::new, this::defineExpectedPath, (harness, flow, outputs) -> {
                for (int batch = 1; batch <= 2; batch++) {
                    input.send(context, harness, batch);
                    PayloadObservation observation = processingFailures.poll(outputs, deliveryTimeoutSeconds);
                    assertNotNull("No output observed after producer '" + output + "' in flow '" + getFlowName()
                            + "' for batch " + batch + " within " + deliveryTimeoutSeconds + " seconds. Flow state: "
                            + flow.getState() + ". Check earlier flow errors, consumer filename/minimum-age filters and endpoint connections.", observation);
                    assertOutput(observation.payload, batch);
                    if (checkReceiver) verifyReceivedOutput(context, batch, expected == null ? null : expected[batch - 1]);
                    assertEquals("Ready after delivery", Flow.RUNNING, flow.getState());
                    assertNull("No unexpected output while idle", processingFailures.poll(outputs, 1));
                    assertEquals("Ready while idle", Flow.RUNNING, flow.getState());
                }
            }));
        } finally {
            expectedTextOutputs = null;
            batchInputCount = 0;
        }
    }

    /** Checks this batch's text file contents, retaining prior successful delivery expectations internally. */
    protected final void assertDeliveredBatchContents(Path directory, String glob, int batch, String... expected) throws Exception {
        fileDeliveryBatches.assertBatch(directory, glob, batch, Arrays.asList(expected), Duration.ofSeconds(deliveryTimeoutSeconds));
    }

    /** Receiver check for the whole batch, including zero or multiple deliveries. */
    protected void verifyReceivedOutput(ConfigurableApplicationContext context, int batch,
            List<String> expected) throws Exception {
        throw new UnsupportedOperationException("Override verifyReceivedOutput(context, batch, List<String>) to check receiver deliveries");
    }

    /** Inputs are values, not batch numbers. Each batch is sent on the same running flow. */
    @FunctionalInterface
    protected interface InputSender<I> {
        void send(ConfigurableApplicationContext context, IkasanFlowTestRule harness, I input) throws Exception;
    }
    @FunctionalInterface
    protected interface BatchFactory<I> {
        List<FlowTestBatch<I>> create(ConfigurableApplicationContext context) throws Exception;
    }
    @FunctionalInterface
    protected interface BatchDeliveryCheck<I> {
        void verify(ConfigurableApplicationContext context, int batchNumber, FlowTestBatch<I> batch) throws Exception;
    }
    protected static <I> FlowTestBatch<I> batch(List<I> inputs, Map<String, ? extends List<?>> outputs) {
        return new FlowTestBatch<>(inputs, outputs);
    }
    /** Strings use the text adapter; business objects must implement equals (and matching hashCode). */
    protected void assertExpectedOutput(Object expected, Object actualAfterProducer) {
        if (expected instanceof String) assertEquals(expected, formatOutputText(actualAfterProducer));
        else assertEquals("Producer payload differs; review expected values in createInputOutputBatches", expected, actualAfterProducer);
    }
    /** Compatibility for existing tests; new batches contain expected values directly. */
    @Deprecated
    protected final FlowTestBatch.OutputCheck textOutput(String expected) {
        return new FlowTestBatch.OutputCheck() {
            public void verify(Object actual) { assertEquals(expected, formatOutputText(actual)); }
            public String expectedText() { return expected; }
        };
    }
    /** One timer event without a business input. Empty ordinary batches only observe. */
    protected static <I> FlowTestBatch<I> triggeredBatch(Map<String, ? extends List<?>> outputs) {
        return FlowTestBatch.triggered(outputs);
    }
    protected void triggerBatch(ConfigurableApplicationContext context, IkasanFlowTestRule harness) throws Exception {
        JsonNode definition = testWiring().path("testFlows").path(getFlowName());
        if (!"scheduled-context".equals(definition.path("inputMode").asText()))
            throw new IllegalArgumentException("triggeredBatch requires a scheduled-context consumer; override triggerBatch for a custom provider");
        ScheduledEventFixture.fire(harness, definition.path("consumer").asText());
    }

    private IkasanFlowTestRule testHarness(Flow observedFlow) throws IOException {
        java.util.Set<String> debugComponents = new java.util.HashSet<>();
        for (JsonNode name : testWiring().path("testFlows").path(getFlowName()).path("debugComponents"))
            debugComponents.add(name.asText());
        org.ikasan.testharness.flow.listener.FlowEventListenerSubject pathListener = new org.ikasan.testharness.flow.listener.FlowEventListenerSubject(
                org.ikasan.flow.event.DefaultReplicationFactory.getInstance()) {
            @Override public void beforeFlowElement(String module, String name, FlowElement element, FlowEvent event) {
                if (!debugComponents.contains(element.getComponentName())) super.beforeFlowElement(module, name, element, event);
            }
            @Override public void afterFlowElement(String module, String name, FlowElement element, FlowEvent event) {
                if (!debugComponents.contains(element.getComponentName())) super.afterFlowElement(module, name, element, event);
            }
        };
        // The listener overload casts the raw component, unlike startFlow(), which unwraps Spring proxies.
        // Suppress scheduling ourselves through getComponent(), then bypass that unsafe cast.
        return new IkasanFlowTestRule(true) {
            private String timerConsumer;
            private void validatePathComponent(String name, String role, Class<?> expectedType) {
                FlowElement element = observedFlow.getFlowElement(name);
                if (element == null) {
                    String suggestion = "";
                    for (Object candidate : observedFlow.getFlowElements()) {
                        String candidateName = ((FlowElement) candidate).getComponentName();
                        if (candidateName.replaceAll("\\s", "").equalsIgnoreCase(name == null ? "" : name.replaceAll("\\s", ""))) {
                            suggestion = " Did you mean '" + candidateName + "'?";
                            break;
                        }
                    }
                    throw new AssertionError("Flow '" + getFlowName() + "': contains a component named '" + name
                            + "' which does not exist." + suggestion + " Update defineExpectedPath; use the exact component name from the canvas.");
                }
                Object component = getComponent(name); // The harness unwraps Spring proxies.
                if (!expectedType.isInstance(component)) {
                    throw new AssertionError("Flow '" + getFlowName() + "': expected path uses " + role + "('" + name
                            + "'), but the component does not implement " + expectedType.getSimpleName()
                            + ". Update defineExpectedPath to use the correct component role.");
                }
            }
            @Override public IkasanFlowTestRule producer(String name) {
                validatePathComponent(name, "producer", org.ikasan.spec.component.endpoint.Producer.class);
                return super.producer(name);
            }
            @Override public IkasanFlowTestRule splitter(String name) {
                validatePathComponent(name, "splitter", org.ikasan.spec.component.splitting.Splitter.class);
                return super.splitter(name);
            }
            @Override public IkasanFlowTestRule converter(String name) {
                validatePathComponent(name, "converter", org.ikasan.spec.component.transformation.Converter.class);
                return debugComponents.contains(name) ? this : super.converter(name);
            }
            @Override public IkasanFlowTestRule router(String name) {
                validatePathComponent(name, "router", org.ikasan.spec.component.routing.SingleRecipientRouter.class);
                return super.router(name);
            }
            @Override public IkasanFlowTestRule multiRecipientRouter(String name) {
                validatePathComponent(name, "multiRecipientRouter", org.ikasan.spec.component.routing.MultiRecipientRouter.class);
                return super.multiRecipientRouter(name);
            }
            @Override public IkasanFlowTestRule translator(String name) {
                validatePathComponent(name, "translator", org.ikasan.spec.component.transformation.Translator.class);
                return super.translator(name);
            }
            @Override public IkasanFlowTestRule broker(String name) {
                validatePathComponent(name, "broker", org.ikasan.spec.component.endpoint.Broker.class);
                return super.broker(name);
            }
            @Override public IkasanFlowTestRule sequencer(String name) {
                validatePathComponent(name, "sequencer", org.ikasan.spec.component.sequencing.Sequencer.class);
                return super.sequencer(name);
            }

            @Override public IkasanFlowTestRule scheduledConsumer(String name) {
                validatePathComponent(name, "scheduledConsumer", org.ikasan.component.endpoint.quartz.consumer.ScheduledConsumer.class);
                timerConsumer = name;
                return super.scheduledConsumer(name);
            }
            @Override public IkasanFlowTestRule consumer(String name) {
                validatePathComponent(name, "consumer", org.ikasan.spec.component.endpoint.Consumer.class);
                if (getComponent(name) instanceof org.ikasan.component.endpoint.quartz.consumer.ScheduledConsumer)
                    timerConsumer = name;
                return super.consumer(name);
            }
            @Override public IkasanFlowTestRule filter(String name) {
                validatePathComponent(name, "filter", org.ikasan.spec.component.filter.Filter.class);
                return debugComponents.contains(name) ? this : super.filter(name);
            }
            @Override public void startFlow() {
                if (timerConsumer != null) {
                    org.ikasan.component.endpoint.quartz.consumer.ScheduledConsumer consumer = (org.ikasan.component.endpoint.quartz.consumer.ScheduledConsumer) getComponent(timerConsumer);
                    consumer.getConfiguration().setCronExpression("0/5 * * * * ? 2099");
                    consumer.getConfiguration().setEager(false);
                }
                observedFlow.addFlowListener(pathListener);
                try { super.startFlow(pathListener); }
                catch (RuntimeException | Error failure) { observedFlow.removeFlowListener(pathListener); throw failure; }
            }
            @Override public void stopFlow() {
                try { super.stopFlow(); } finally { observedFlow.removeFlowListener(pathListener); }
            }
        }.withFlow(observedFlow);
    }

    // Populated before defineExpectedPath; zero before a scenario is configured.
    private int batchInputCount = 0;
    /** Total input submissions and explicit timer triggers for a simple one-path-per-invocation expectation; routers/splitters need custom paths. */
    protected final int expectedInputCount() { return batchInputCount; }

    protected final <I> void runBatches(List<FlowTestBatch<I>> batches, InputSender<I> sender) throws Exception {
        runBatches(context -> batches, sender, (context, number, batch) -> { });
    }
    protected final <I> void runBatches(BatchFactory<I> factory, InputSender<I> sender) throws Exception {
        runBatches(factory, sender, (context, number, batch) -> { });
    }
    /** Factory runs after prepareFixtures; useful when inputs need Spring beans or temporary services. */
    protected final <I> void runBatches(BatchFactory<I> factory, InputSender<I> sender,
            BatchDeliveryCheck<I> receiverCheck) throws Exception {
        runTest(context -> {
            List<FlowTestBatch<I>> batches = List.copyOf(factory.create(context));
            if (batches.isEmpty()) throw new IllegalArgumentException("Define at least one batch");
            batchInputCount = batches.stream().mapToInt(FlowTestBatch::invocationCount).sum();
            Module<Flow> module = context.getBean(Module.class);
            Flow flow = module.getFlow(getFlowName());
            assertNotNull("Flow must exist: " + getFlowName(), flow);
            for (FlowTestBatch<I> batch : batches) {
                for (String producer : batch.producers()) {
                    FlowElement element = flow.getFlowElement(producer);
                    assertNotNull("Unknown producer '" + producer + "' in flow '" + getFlowName() + "'", element);
                    assertTrue("Expected a producer: " + producer,
                            element.getFlowComponent() instanceof org.ikasan.spec.component.endpoint.Producer);
                }
            }
            java.util.concurrent.atomic.AtomicReference<FlowTestBatch<I>.Observation> active =
                    new java.util.concurrent.atomic.AtomicReference<>();
            FlowEventListener listener = new FlowEventListener() {
                public void beforeFlowElement(String m, String f, FlowElement e, FlowEvent event) { }
                public void afterFlowElement(String m, String f, FlowElement e, FlowEvent event) {
                    FlowTestBatch<I>.Observation observation = active.get();
                    if (observation != null) observation.accept(e.getComponentName(), event.getPayload());
                }
            };
            IkasanFlowTestRule harness = testHarness(flow);
            defineExpectedPath(harness);
            deliveryTimeoutSeconds = deliveryTimeoutSeconds(context.getEnvironment()
                    .getProperty("test.delivery.timeout-seconds", "10"));
            flow.addFlowListener(listener);
            try (FlowTestFailureCapture failures = new FlowTestFailureCapture(flow, getFlowName());
                 AutoCloseable cleanup = flowCleanup(flow, listener, harness::stopFlow)) {
                processingFailures = failures;
                active.set(batches.get(0).observe(this::assertExpectedOutput));
                harness.startFlow();
                for (int index = 0; index < batches.size(); index++) {
                    FlowTestBatch<I> batch = batches.get(index);
                    if (index > 0) active.set(batch.observe(this::assertExpectedOutput));
                    try {
                        if (batch.isTriggered()) { failures.check(); triggerBatch(context, harness); }
                        for (I input : batch.inputs()) { failures.check(); sender.send(context, harness, input); }
                        active.get().verify(Duration.ofSeconds(deliveryTimeoutSeconds), Duration.ofSeconds(1), () -> {
                            failures.check();
                            assertEquals("Flow must remain ready between deliveries", Flow.RUNNING, flow.getState());
                        });
                        receiverCheck.verify(context, index + 1, batch);
                        active.get().assertNoPending();
                        failures.check();
                    } catch (AssertionError | Exception failure) {
                        throw FlowTestFailureDiagnostics.contextualise("Flow '" + getFlowName() + "', batch " + (index + 1)
                                + " of " + batches.size() + " failed: " + failure.getMessage(), failure, getClass());
                    }
                }
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(deliveryTimeoutSeconds);
                while (true) {
                    failures.check();
                    try { harness.assertIsSatisfied(); break; }
                    catch (AssertionError pending) {
                        if (System.nanoTime() >= deadline) throw pending;
                        Thread.sleep(20);
                    }
                }
                assertEquals("Ready after all batches", Flow.RUNNING, flow.getState());
            } finally { processingFailures = null; batchInputCount = 0; }
        });
    }

    /** Wraps nullable payloads so a null value remains distinguishable from a missing event. */
    private static final class PayloadObservation {
        private final Object payload;
        private PayloadObservation(Object payload) { this.payload = payload; }
    }

    /**
     * Concatenates UTF-8 contents when the payload is a list of files, avoiding temporary paths
     * in assertions. Other payloads use their string representation; override formatOutputText for
     * custom conversions. File read failures fail the test rather than hiding missing content.
     */
    protected final String describeFileOutput(Object payload) {
        if (payload instanceof List<?>) {
            List<?> files = (List<?>) payload;
            if (files.stream().allMatch(item -> item instanceof File)) {
                StringBuilder contents = new StringBuilder();
                try {
                    for (Object file : files) contents.append(Files.readString(((File) file).toPath()));
                    return contents.toString();
                } catch (IOException failure) { throw new UncheckedIOException(failure); }
            }
        }
        return String.valueOf(payload);
    }

    /** Returns the test FTP server's directory inside the JUnit temporary folder. */
    protected final Path localFtpDirectory(ConfigurableApplicationContext context) {
        if (context.getBeansOfType(LocalFtpTestServer.class).isEmpty()) {
            throw new IllegalStateException("Enable test.ftp.enabled=true in module-test.properties, or adapt verifyReceivedOutput for your external FTP server");
        }
        return context.getBean(LocalFtpTestServer.class).root();
    }

    /** Returns one endpoint's directory on the local test SFTP server, retained across batches. */
    protected final Path localSftpDirectory(ConfigurableApplicationContext context, String flow, String component) {
        if (context.getBeansOfType(LocalSftpTestServer.class).isEmpty())
            throw new IllegalStateException("Enable test.sftp.enabled=true in module-test.properties");
        return context.getBean(LocalSftpTestServer.class).directory(flow, component);
    }

    /** Returns the owned SMTP inbox; external servers need their own receiver-side assertions. */
    protected final LocalSmtpTestServer localSmtpServer(ConfigurableApplicationContext context) {
        if (context.getBeansOfType(LocalSmtpTestServer.class).isEmpty())
            throw new IllegalStateException("Enable test.smtp.enabled=true in module-test.properties");
        return context.getBean(LocalSmtpTestServer.class);
    }

    /** Returns the context's positive {@code test.delivery.timeout-seconds}, defaulting to ten seconds. */
    protected final Duration deliveryTimeout(ConfigurableApplicationContext context) {
        return Duration.ofSeconds(deliveryTimeoutSeconds(context.getEnvironment()
                .getProperty("test.delivery.timeout-seconds", "10")));
    }

    /** Waits for an exact final file and UTF-8 contents; suitable for local or locally accessible server output. */
    protected final void assertFileContents(Path file, String expected) throws Exception {
        FileDeliveryAssertions.assertFileContents(file, expected, Duration.ofSeconds(deliveryTimeoutSeconds));
    }

    /** Checks exact file count and contents (including duplicates) for a final-filename glob, irrespective of order. */
    protected final void assertDeliveredFileContents(Path directory, String glob, String... expected) throws Exception {
        FileDeliveryAssertions.assertDeliveredFileContents(directory, glob, List.of(expected), Duration.ofSeconds(deliveryTimeoutSeconds));
    }

    /**
     * Compares a physical file with an independent UTF-8 classpath fixture using the shared timeout.
     * @param file local delivered file; resource basenames do not dictate this filename
     * @param resource expected-content path relative to {@code src/test/resources}
     * @throws Exception if the resource cannot be read or delivery cannot be inspected
     * @throws AssertionError if the delivered file does not match before the deadline
     */
    protected final void assertFileMatchesResource(Path file, String resource) throws Exception {
        String expected = readTestResource(resource);
        try { assertFileContents(file, expected); }
        catch (AssertionError failure) {
            throw new AssertionError("Expected resource " + resource + ": " + failure.getMessage(), failure);
        }
    }

    private final FileDeliveryBatchAssertions fileDeliveryBatches = new FileDeliveryBatchAssertions();

    /**
     * Checks this batch's resource expectations, retaining earlier successful batches internally.
     * Pass only the current batch's resources; batch numbers start at 1 for each directory/glob.
     * Exact cumulative file counts and contents are checked without deleting delivered files.
     * Use distinct final filenames in a fresh directory; intentional overwrites need assertFileMatchesResource.
     * History resets at the start of runTest. For independently managed scenarios call resetFileDeliveryBatches().
     * @param directory local output directory owned by this scenario
     * @param glob final-file glob, unchanged between batches
     * @param batch one-based sequential batch number
     * @param resources this batch's expected UTF-8 classpath resources; repeat for duplicate contents
     * @throws Exception on resource or filesystem errors
     * @throws AssertionError if delivered count or contents differ after the shared timeout
     */
    protected final void assertDeliveredFileResources(Path directory, String glob, int batch, String... resources) throws Exception {
        List<String> expected = new ArrayList<>();
        for (String resource : resources) expected.add(readTestResource(resource));
        try { fileDeliveryBatches.assertBatch(directory, glob, batch, expected, Duration.ofSeconds(deliveryTimeoutSeconds)); }
        catch (AssertionError failure) {
            throw new AssertionError("Delivery batch " + batch + ", expected resources " + Arrays.toString(resources)
                    + ": " + failure.getMessage(), failure);
        }
    }

    /** Resets batch expectation history for a custom scenario; delivered files remain untouched. */
    protected final void resetFileDeliveryBatches() { fileDeliveryBatches.reset(); }

    /**
     * Checks cumulative file count and contents against independent classpath fixtures.
     * Resource basenames do not constrain delivered filenames; the glob selects final output files.
     * @param directory fresh local output directory, or downloaded remote output
     * @param glob final-file glob, for example {@code *.xml}
     * @param resources expected UTF-8 resource paths; repeat entries for expected duplicate contents
     * @throws Exception on resource or filesystem errors
     * @throws AssertionError if count/contents differ after the shared timeout
     */
    protected final void assertDeliveredFileResources(Path directory, String glob, String... resources) throws Exception {
        String[] expected = new String[resources.length];
        for (int i = 0; i < resources.length; i++) expected[i] = readTestResource(resources[i]);
        try { assertDeliveredFileContents(directory, glob, expected); }
        catch (AssertionError failure) {
            throw new AssertionError("Expected resources " + Arrays.toString(resources)
                    + ": " + failure.getMessage(), failure);
        }
    }

    /** Observation scenario without initial payload-value expectations. */
    protected final void runObservationTest(String producerName) throws Exception {
        runObservationTest(producerName, List.of());
    }

    /**
     * Observes the real self-generating consumer without injecting fixture input.
     * A successful run checks:
     * <ul>
     *   <li>Events reach and complete the named producer.</li>
     *   <li>The supplied initial payloads match in order, when expectations are provided.</li>
     *   <li>The flow remains RUNNING throughout a one-second observation window.</li>
     *   <li>A fresh later event reaches the producer without a flow or application restart.</li>
     *   <li>Teardown stops the flow and confirms its STOPPED state.</li>
     * </ul>
     * Events may continue during the observation window; this is not a no-input idle test.
     * External delivery, intermediate component order and recovery behaviour are not asserted.
     * Retains only the expected initial samples; subsequent events are counted without storing payloads.
     * Removes the listener and closes the application context during cleanup.
     * @param producerName name of the producer observed through afterFlowElement
     * @param expectedPayloadValues expected initial payload values in order, compared using formatOutputText;
     *                              an empty list skips payload-value assertions
     */
    protected final void runObservationTest(String producerName,
            List<String> expectedPayloadValues) throws Exception {
        List<String> expected = List.copyOf(expectedPayloadValues);
        try (ConfigurableApplicationContext context = openTestApplication(flowTestProperties());
             AutoCloseable fixtures = () -> cleanupFixtures(context)) {
            prepareFixtures(context);
            Module<Flow> module = context.getBean(Module.class);
            Flow flow = module.getFlow(getFlowName());
            assertNotNull("Flow must exist: " + getFlowName(), flow);
            AtomicLong delivered = new AtomicLong();
            BlockingQueue<String> initialOutputs =
                    new ArrayBlockingQueue<>(Math.max(1, expected.size()));
            FlowEventListener listener = new FlowEventListener() {
                public void beforeFlowElement(String m, String f, FlowElement e, FlowEvent event) { }
                /** Counts sink invocations and captures only the bounded initial payload sequence. */
                public void afterFlowElement(String m, String f, FlowElement e, FlowEvent event) {
                    if (producerName.equals(e.getComponentName())) {
                        long index = delivered.incrementAndGet();
                        if (index <= expected.size()) initialOutputs.offer(formatOutputText(event.getPayload()));
                    }
                }
            };
            flow.addFlowListener(listener);
            try (FlowTestFailureCapture failures = new FlowTestFailureCapture(flow, getFlowName());
                 AutoCloseable cleanup = flowCleanup(flow, listener, () -> {
                flow.stop();
                assertEquals("Stopped during test teardown", Flow.STOPPED, flow.getState());
            })) {
                processingFailures = failures;
                flow.start();
                awaitObservedEvent(flow, delivered, 0);
                for (int index = 0; index < expected.size(); index++) {
                    assertEquals("Initial producer payload " + (index + 1), expected.get(index),
                            awaitOutputText(initialOutputs, deliveryTimeoutSeconds));
                }
                // Keep the SAME flow running during the observation window, then require a NEW event.
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
                while (System.nanoTime() < until) {
                    processingFailures.check();
                    assertEquals("Continued running", Flow.RUNNING, flow.getState());
                    Thread.sleep(20);
                }
                awaitObservedEvent(flow, delivered, delivered.get());
            }
        }
    }

    /** Surfaces asynchronous content-decoding failures on the test thread instead of reporting a missing output. */
    private String awaitOutputText(BlockingQueue<String> outputs, int seconds) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        do {
            if (processingFailures != null) processingFailures.check();
            if (outputTextFailure != null) throw outputTextFailure;
            String output = outputs.poll(25, TimeUnit.MILLISECONDS);
            if (processingFailures != null) processingFailures.check();
            if (outputTextFailure != null) throw outputTextFailure;
            if (output != null) return output;
        } while (System.nanoTime() < deadline);
        return null;
    }

    /**
     * Waits up to the configured delivery timeout for the delivery count to exceed the supplied snapshot.
     * Fails if the flow is no longer RUNNING or no new event arrives before the deadline.
     */
    private void awaitObservedEvent(Flow flow,
            AtomicLong delivered, long previous) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(deliveryTimeoutSeconds);
        while (delivered.get() <= previous) {
            processingFailures.check();
            assertEquals("Ready for generated events", Flow.RUNNING, flow.getState());
            if (System.nanoTime() >= deadline) fail("No new event reached the selected producer within " + deliveryTimeoutSeconds + " seconds");
            Thread.sleep(20);
        }
        assertEquals("Running after delivery", Flow.RUNNING, flow.getState());
    }

    /** Sends one numbered batch using the running flow; must not restart or reset its consumer. */
    @FunctionalInterface
    protected interface BatchInput {
        void send(IkasanFlowTestRule harness, int batch) throws Exception;
    }

    /** Common lifecycle; individual tests supply the path, inputs and meaningful expected payloads. */
    protected final void verifyFlow(ConfigurableApplicationContext context, String flowName, String output,
            Function<Object, String> describeOutput,
            Consumer<IkasanFlowTestRule> expectations,
            BatchInput input, String firstExpected, String secondExpected) throws Exception {
        verifyFlow(context, flowName, output, describeOutput, expectations, input, firstExpected, secondExpected, batch -> { });
    }

    /** Receiver-side checks after each observed batch; throw an assertion failure on missing delivery. */
    @FunctionalInterface
    protected interface BatchVerification { void verify(int batch) throws Exception; }

    /**
     * Sends two batches through the same running flow, checking each observed payload and
     * the caller's receiver-side assertions. Between batches, checks that the flow stays
     * RUNNING and produces no unexpected output during a one-second idle window.
     * Delegates component-path verification and flow cleanup to verifyScenario.
     */
    protected final void verifyFlow(ConfigurableApplicationContext context, String flowName, String output,
            Function<Object, String> describeOutput,
            Consumer<IkasanFlowTestRule> expectations,
            BatchInput input, String firstExpected, String secondExpected, BatchVerification receiverCheck) throws Exception {
        verifyScenario(context, flowName, output, describeOutput, expectations, (harness, flow, outputs) -> {
            for (int batch = 1; batch <= 2; batch++) {
                input.send(harness, batch);
                String actual = awaitOutputText(outputs, deliveryTimeoutSeconds);
                assertNotNull("No output observed after producer '" + output + "' in flow '" + flowName
                        + "' for batch " + batch + " within " + deliveryTimeoutSeconds + " seconds. Flow state: "
                        + flow.getState() + ". Check earlier flow errors, consumer filename/minimum-age filters and endpoint connections.", actual);
                assertEquals("Output for batch " + batch, batch == 1 ? firstExpected : secondExpected, actual);
                receiverCheck.verify(batch);
                assertEquals("Ready after delivery", Flow.RUNNING, flow.getState());
                assertNull("No unexpected output while idle", awaitOutputText(outputs, 1));
                assertEquals("Ready while idle", Flow.RUNNING, flow.getState());
            }
        });
    }

    /** Custom scenario with a started flow and a queue of text observations after the selected producer. */
    @FunctionalInterface
    protected interface FlowScenario {
        void verify(IkasanFlowTestRule harness,
                    Flow flow,
                    BlockingQueue<String> outputs) throws Exception;
    }

    /**
     * Attaches the test rule and output listener, starts the flow and runs the supplied scenario.
     * The scenario supplies input and asserts deliveries, branches or deliberate absence.
     * Allows the configured delivery timeout afterward for component-path expectations to finish, then checks
     * that the flow remains RUNNING. Always stops the test flow and removes the output listener;
     * the caller retains ownership of the application context.
     */
    protected final void verifyScenario(ConfigurableApplicationContext context, String flowName, String output,
            Function<Object, String> describeOutput,
            Consumer<IkasanFlowTestRule> expectations,
            FlowScenario scenario) throws Exception {
        observeScenario(context, flowName, output, describeOutput, expectations, scenario::verify);
    }

    @FunctionalInterface
    private interface ObservedScenario<T> {
        void verify(IkasanFlowTestRule harness, Flow flow, BlockingQueue<T> outputs) throws Exception;
    }

    /** Shared listener/lifecycle implementation for text scenarios and raw payload assertions. */
    private <T> void observeScenario(ConfigurableApplicationContext context, String flowName, String output,
            Function<Object, T> describeOutput, Consumer<IkasanFlowTestRule> expectations,
            ObservedScenario<T> scenario) throws Exception {
        deliveryTimeoutSeconds = deliveryTimeoutSeconds(context.getEnvironment()
                .getProperty("test.delivery.timeout-seconds", "10"));
        Module<Flow> module = context.getBean(Module.class);
        Flow flow = module.getFlow(flowName);
        assertNotNull("Flow must exist: " + flowName, flow);
        BlockingQueue<T> outputs = new LinkedBlockingQueue<>();
        FlowEventListener listener = new FlowEventListener() {
            public void beforeFlowElement(String m, String f, FlowElement e, FlowEvent event) { }
            public void afterFlowElement(String m, String f, FlowElement e, FlowEvent event) {
                if (output.equals(e.getComponentName())) outputs.add(describeOutput.apply(event.getPayload()));
            }
        };
        IkasanFlowTestRule harness = testHarness(flow);
        expectations.accept(harness);
        flow.addFlowListener(listener);
        try (FlowTestFailureCapture failures = new FlowTestFailureCapture(flow, flowName);
             AutoCloseable cleanup = flowCleanup(flow, listener, harness::stopFlow)) {
            processingFailures = failures;
            harness.startFlow();
            scenario.verify(harness, flow, outputs);
            // A rejected/filtered event can finish asynchronously without reaching the output listener.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(deliveryTimeoutSeconds);
            while (true) {
                failures.check();
                try { harness.assertIsSatisfied(); break; }
                catch (AssertionError pending) {
                    if (System.nanoTime() >= deadline) throw pending;
                    Thread.sleep(50);
                }
            }
            assertEquals("Ready after scenario", Flow.RUNNING, flow.getState());
        }
    }

    /** Teardown failures are suppressed onto any original startup/assertion failure by try-with-resources. */
    private AutoCloseable flowCleanup(Flow flow, FlowEventListener listener, Runnable stop) {
        return () -> {
            try (AutoCloseable removal = () -> flow.removeFlowListener(listener)) {
                stop.run();
            }
        };
    }

}
