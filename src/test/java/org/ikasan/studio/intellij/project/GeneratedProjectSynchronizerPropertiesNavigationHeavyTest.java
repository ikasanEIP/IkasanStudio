package org.ikasan.studio.intellij.project;

import com.intellij.openapi.application.impl.NonBlockingReadActionImpl;
import com.intellij.openapi.application.impl.LaterInvocator;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.vfs.LocalFileSystem;
import java.nio.file.Files;
import java.nio.file.Path;
import org.ikasan.studio.core.generator.FlowTemplate;
import org.ikasan.studio.core.generator.ModelTemplate;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.ui.actions.ComponentNavigationAvailability;
import org.ikasan.studio.ui.actions.NavigateToCodeAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiManager;
import com.intellij.testFramework.HeavyPlatformTestCase;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Objects;
import org.ikasan.studio.core.TestFixtures;
import org.ikasan.studio.core.generator.Generator;
import org.ikasan.studio.core.generator.GeneratorUtils;
import org.ikasan.studio.core.generator.PropertiesTemplate;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.FlowElementFactory;
import org.ikasan.studio.core.model.ikasan.instance.FlowRoute;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.intellij.navigation.NavigationTarget;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.viewmodel.AbstractViewHandlerIntellij;
import org.ikasan.studio.ui.viewmodel.IkasanFlowViewHandler;
import org.ikasan.studio.ui.viewmodel.ViewHandlerCache;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;

/**
 * "Jump to Properties": verifies {@link GeneratedProjectSynchronizer#initialisePsiFileHandles()} - the same public entry
 * point production uses to resolve navigation targets on project reload - correctly locates, in a genuinely
 * generated application.properties, both a component's first externalized property and a flow's bespoke
 * "ikasan.flow.configuration[...]" block, purely by deterministic text search (no markers/comments involved) -
 * and correctly finds no target at all for a component/flow with nothing externalized.
 * Heavy because it needs a real (disposable) Project for PSI/VirtualFile support - see
 * {@link StudioPsiStudioBuildUtilsHeavyTests} for the same pattern. Deliberately a
 * single test method (one Flow with the target, another without) rather than two, to keep the Heavy platform
 * project setup/teardown - the expensive part - to one cycle.
 */
public class GeneratedProjectSynchronizerPropertiesNavigationHeavyTest extends HeavyPlatformTestCase {
    // Same test project root StudioPsiStudioBuildUtilsHeavyTests uses - required for
    // StudioProjectFiles.getProjectBaseDir(project) (and so createPropertiesFile) to resolve a real base directory.
    private static final String TEST_DATA_DIR = "/ikasanStandardSampleApps/general/";

    static {
        // Loading metapack component metadata transitively touches Apache MINA SSHD's IoServiceFactory, whose
        // static init spins up a background NIO2 (AsynchronousChannelGroup) thread the first time anything in
        // this JVM loads it - the thread is process-lifetime, not per-test. If this test class happens to be
        // the first thing in the whole suite to touch metapack loading, HeavyPlatformTestCase's ThreadLeakTracker
        // (which snapshots threads at the start of each individual test's setUp()) sees that thread appear
        // during this test and misreports it as leaked by this test. Forcing the load here, in a static
        // initializer that runs at class-load time - before any test's setUp() snapshot is taken - makes sure
        // the thread already exists by the time any per-test leak check runs, whichever test class ends up first.
        try {
            TestFixtures.getEventGeneratingConsumer(TestFixtures.BASE_META_PACK);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        createTestProjectStructure("src/test/testData" + TEST_DATA_DIR);
    }

    @SuppressWarnings("JetBrainsInternalApiUsage")
    public void testImportedModelRestoresJumpToCodeAfterWizardClosesWithoutRestart() throws Exception {
        String pack = "V5.1.0";
        FlowElement consumer = TestFixtures.getEventGeneratingConsumer(pack);
        FlowElement producer = TestFixtures.getLoggingProducer(pack);
        Flow originalFlow = TestFixtures.getUnbuiltFlow(pack).name("Imported Flow").consumer(consumer).build();
        originalFlow.setFlowRoute(FlowRoute.flowRouteBuilder().flow(originalFlow)
                .flowElements(new java.util.ArrayList<>(List.of(producer))).build());
        Module source = TestFixtures.getMyFirstModuleIkasanModule(pack, List.of(originalFlow));
        Module imported = ComponentIO.validatePersistedModuleJson(ModelTemplate.create(source), "bundle import", false);
        Flow flow = imported.getFlows().get(0);
        String pkg = Generator.STUDIO_FLOW_PACKAGE + "." + flow.getJavaPackageName();
        String relative = "generated/src/main/java/" + pkg.replace('.', '/') + "/" + flow.getJavaClassName() + ".java";
        VirtualFile base = StudioProjectFiles.getProjectBaseDir(myProject);
        assertNotNull("Test project base directory is unavailable", base);
        Path file = Path.of(base.getPath()).resolve(relative);
        // Portable import writes directly to disk, then refreshes VFS; no generator-created UI handles.
        Files.createDirectories(file.getParent());
        Files.writeString(file, FlowTemplate.create(pkg, imported, flow));
        VirtualFile generated = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file);
        assertNotNull(generated);
        UiContext context = myProject.getService(UiContext.class);
        context.setIkasanModule(imported);
        context.setViewHandlerFactory(new ViewHandlerCache(myProject));
        List<FlowElement> components = flow.getFlowElementsNoExternalEndPoints();
        assertFalse(ComponentNavigationAvailability.forComponent(myProject, components.get(0)).code());
        Object wizard = new Object();
        LaterInvocator.enterModal(wizard);
        try {
            GeneratedProjectSynchronizer.refreshNavigationWhenSmart(myProject, imported);
            assertFalse(ComponentNavigationAvailability.forComponent(myProject, components.get(0)).code());
        } finally {
            LaterInvocator.leaveModal(wizard);
        }
        PlatformTestUtil.waitWithEventsDispatching("Imported components did not acquire navigation targets",
                () -> components.stream().allMatch(element -> ComponentNavigationAvailability.forComponent(myProject, element).code()), 10);
        String text = Files.readString(file);
        for (FlowElement component : components) {
            NavigationTarget target = ViewHandlerCache.getFlowComponentViewHandler(myProject, component).getCodeNavigationTarget();
            assertTrue(target.isPresent());
            assertEquals(flow.getJavaClassName() + ".java", Objects.requireNonNull(target.psiFile()).getName());
            assertTrue(text.substring(target.offset()).startsWith("\"" + component.getIdentity() + "\""));
        }
        // The actual designer provides a status text area; this isolated test must supply it too.
        context.setCanvasTextArea(new javax.swing.JTextArea());
        // The same action is invoked by the double-click and Jump to Code context menu.
        new NavigateToCodeAction(myProject, components.get(components.size() - 1), true).actionPerformed(null);
        NonBlockingReadActionImpl.waitForAsyncTaskCompletion();
        PlatformTestUtil.waitWithEventsDispatching("Imported source did not open",
                () -> FileEditorManager.getInstance(myProject).isFileOpen(generated), 10);
        FileEditorManager.getInstance(myProject).closeFile(generated);
    }

    public void test_routerCodeNavigationIncludesNestedBranchesAndKeepsMissingClassFallback() throws Exception {
        String pack = TestFixtures.BASE_META_PACK;
        Flow flow = TestFixtures.getUnbuiltFlow(pack)
                .consumer(TestFixtures.getEventGeneratingConsumer(pack)).build();
        FlowRoute root = flow.getFlowRoute();
        FlowRoute branch = FlowRoute.flowRouteBuilder()
                .flow(flow).routeName("route1").build();
        root.getChildRoutes().add(branch);
        FlowElement rootRouter = router(pack, flow, root, "Multi Recipient Router", "RootRouter");
        FlowElement single = router(pack, flow, branch, "Single Recipient Router", "EitherOrRouter");
        FlowElement multi = router(pack, flow, branch, "Multi Recipient Router", "NestedMultiRouter");
        FlowElement missing = router(pack, flow, branch, "Single Recipient Router", "MissingRouter");
        Module module = TestFixtures.getMyFirstModuleIkasanModule(pack, List.of(flow));
        UiContext context = myProject.getService(UiContext.class);
        context.setIkasanModule(module);
        context.setViewHandlerFactory(new ViewHandlerCache(myProject));
        String flowPackage = Generator.STUDIO_FLOW_PACKAGE + "." + flow.getJavaPackageName();
        String userPackage = GeneratorUtils.getUserImplementedClassesPackageName(module, flow);
        String flowPath = "generated/src/main/java/" + flowPackage.replace('.', '/') + "/" + flow.getJavaClassName() + ".java";
        VirtualFile base = StudioProjectFiles.getProjectBaseDir(myProject);
        WriteCommandAction.runWriteCommandAction(myProject, () -> {
            try {
                VfsUtil.saveText(
                        VfsUtil.createDirectoryIfMissing(base, flowPath.substring(0, flowPath.lastIndexOf('/')))
                                .findOrCreateChildData(this, flow.getJavaClassName() + ".java"),
                        "package " + flowPackage + "; public class " + flow.getJavaClassName() + " {}");
                VirtualFile userDir = VfsUtil.createDirectoryIfMissing(base,
                        "user/src/main/java/" + userPackage.replace('.', '/'));
                for (String name : List.of("RootRouter", "EitherOrRouter", "NestedMultiRouter")) {
                    VfsUtil.saveText(userDir.findOrCreateChildData(this, name + ".java"),
                            "package " + userPackage + "; public class " + name + " {}");
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        for (int refresh = 0; refresh < 2; refresh++) {
            new GeneratedProjectSynchronizer(myProject).initialisePsiFileHandles();
            NonBlockingReadActionImpl.waitForAsyncTaskCompletion();
            for (FlowElement router : List.of(rootRouter, single, multi)) {
                NavigationTarget target = ViewHandlerCache.getFlowComponentViewHandler(myProject, router).getCodeNavigationTarget();
                assertTrue(target.isPresent());
                assertEquals(router.getComponentName() + ".java", Objects.requireNonNull(target.psiFile()).getName());
            }
            assertEquals(flow.getJavaClassName() + ".java",
                    Objects.requireNonNull(ViewHandlerCache.getFlowComponentViewHandler(myProject, missing)
                            .getCodeNavigationTarget().psiFile()).getName());
        }
    }

    public void testFirstGenerationAfterRenameReplacesCachedFlowTargets() throws Exception {
        String pack = TestFixtures.BASE_META_PACK;
        FlowElement consumer = TestFixtures.getEventGeneratingConsumer(pack);
        Flow flow = TestFixtures.getUnbuiltFlow(pack).name("Flow 1").consumer(consumer).build();
        Module module = TestFixtures.getMyFirstModuleIkasanModule(pack, List.of(flow));
        UiContext context = myProject.getService(UiContext.class);
        context.setIkasanModule(module);
        context.setViewHandlerFactory(new ViewHandlerCache(myProject));
        String root = Generator.STUDIO_FLOW_PACKAGE;
        StudioProjectFiles.createJavaSourceFile(myProject, StudioProjectFiles.GENERATED_CONTENT_ROOT,
                StudioProjectFiles.SRC_MAIN_JAVA_CODE, root + ".flow1", "Flow1",
                "package " + root + ".flow1; public class Flow1 {}", null);
        VirtualFile base = StudioProjectFiles.getProjectBaseDir(myProject);
        assertNotNull(base);
        VirtualFile oldFile = base.findFileByRelativePath("generated/src/main/java/" + root.replace('.', '/') + "/flow1/Flow1.java");
        assertNotNull(oldFile);
        NavigationTarget oldTarget = NavigationTarget.forFile(
                PsiManager.getInstance(myProject).findFile(oldFile));
        ViewHandlerCache.getFlowViewHandler(myProject, flow).setCodeNavigationTarget(oldTarget);
        ViewHandlerCache.getFlowComponentViewHandler(myProject, consumer).setCodeNavigationTarget(oldTarget);
        flow.setName("Transform The Order");
        GeneratedProjectSynchronizer synchronizer = new GeneratedProjectSynchronizer(myProject);
        Method generate = GeneratedProjectSynchronizer.class.getDeclaredMethod("generateAndSaveJavaCodeIkasanFlow",
                Project.class, Module.class, String.class, Flow.class);
        generate.setAccessible(true);
        GenerationTransactionManager.begin();
        try {
            generate.invoke(synchronizer, myProject, module, root + ".transformtheorder", flow);
            GenerationTransactionManager.commit(myProject);
        } finally {
            GenerationTransactionManager.abort();
        }
        StudioProjectFiles.deleteFile(myProject, oldFile);
        NonBlockingReadActionImpl.waitForAsyncTaskCompletion();
        NavigationTarget target = ViewHandlerCache.getFlowComponentViewHandler(myProject, consumer).getCodeNavigationTarget();
        assertTrue(target.isPresent());
        assertTrue(Objects.requireNonNull(target.psiFile()).isValid());
        assertEquals("TransformTheOrder.java", Objects.requireNonNull(target.psiFile()).getName());
        assertTrue(target.elementToNavigateTo().isValid());
    }

    private FlowElement router(String pack, Flow flow,
                               FlowRoute route,
                               String type, String name) throws Exception {
        ComponentMeta meta = ComponentLibrary.getIkasanComponentByKeyMandatory(pack, type);
        FlowElement router = FlowElementFactory
                .createFlowElement(pack, meta, flow, route, name);
        router.setPropertyValue("userImplementedClassName", name);
        route.getFlowElements().add(router);
        return router;
    }

    public void test_jumpToPropertiesTargets() throws Exception {
        FlowElement ftpConsumer = TestFixtures.getFtpConsumer(TestFixtures.BASE_META_PACK);
        Flow flowWithTargets = TestFixtures.getUnbuiltFlow(TestFixtures.BASE_META_PACK)
                .consumer(ftpConsumer)
                .build();
        flowWithTargets.setPropertyValue("isRecording", true);

        // A consumer with none of its properties set, in a flow with no recording/etc config either - nothing
        // for either navigation mechanism to find.
        FlowElement eventGeneratingConsumer = TestFixtures.getEventGeneratingConsumer(TestFixtures.BASE_META_PACK);
        Flow flowWithoutTargets = Flow.flowBuilder()
                .metapackVersion(TestFixtures.BASE_META_PACK)
                .description("Flow with nothing externalized")
                .name("MyFlow2")
                .consumer(eventGeneratingConsumer)
                .build();

        Module module = TestFixtures.getMyFirstModuleIkasanModule(TestFixtures.BASE_META_PACK, List.of(flowWithTargets, flowWithoutTargets));

        String propertiesContent = PropertiesTemplate.create(module);
        StudioProjectFiles.createPropertiesFile(myProject, propertiesContent);

        UiContext uiContext = myProject.getService(UiContext.class);
        uiContext.setIkasanModule(module);
        uiContext.setViewHandlerFactory(new ViewHandlerCache(myProject));

        AbstractViewHandlerIntellij consumerViewHandlerBefore = ViewHandlerCache.getFlowComponentViewHandler(myProject, ftpConsumer);
        assertThat("no target should exist before initialisePsiFileHandles has run",
                consumerViewHandlerBefore.hasPropertiesNavigationTarget(), is(false));

        new GeneratedProjectSynchronizer(myProject).initialisePsiFileHandles();
        NonBlockingReadActionImpl.waitForAsyncTaskCompletion();

        // Component target: FtpConsumer's alphabetically-first externalized property is active.
        AbstractViewHandlerIntellij consumerViewHandler = ViewHandlerCache.getFlowComponentViewHandler(myProject, ftpConsumer);
        assertThat(consumerViewHandler.hasPropertiesNavigationTarget(), is(true));
        // Read back from the resolved PsiFile itself, not the pre-write local string - IntelliJ may reformat
        // the written file (e.g. line-ending/whitespace normalisation), which would shift offsets.
        String writtenText = Objects.requireNonNull(consumerViewHandler.getPropertiesNavigationTarget().psiFile()).getText();
        int consumerOffset = consumerViewHandler.getPropertiesNavigationTarget().offset();
        String expectedConsumerKey = "myflow1.myftpconsumer.ftp.consumer.active=";
        assertThat(writtenText.substring(consumerOffset, consumerOffset + expectedConsumerKey.length()), is(expectedConsumerKey));

        // Flow target: the bespoke ikasan.flow.configuration[...] block, keyed by flow identity.
        IkasanFlowViewHandler flowViewHandler = ViewHandlerCache.getFlowViewHandler(myProject, flowWithTargets);
        assertThat(flowViewHandler.hasPropertiesNavigationTarget(), is(true));
        int flowOffset = flowViewHandler.getPropertiesNavigationTarget().offset();
        String expectedFlowPrefix = "ikasan.flow.configuration[MyFlow1].";
        assertThat(writtenText.substring(flowOffset, flowOffset + expectedFlowPrefix.length()), is(expectedFlowPrefix));

        // Negative case: nothing externalized for this component or flow.
        AbstractViewHandlerIntellij noTargetComponentViewHandler = ViewHandlerCache.getFlowComponentViewHandler(myProject, eventGeneratingConsumer);
        assertThat("a component with nothing externalized must not get a target",
                noTargetComponentViewHandler.hasPropertiesNavigationTarget(), is(false));
        IkasanFlowViewHandler noTargetFlowViewHandler = ViewHandlerCache.getFlowViewHandler(myProject, flowWithoutTargets);
        assertThat("a flow with no isRecording/recordedEventTimeToLive/invokeContextListeners must not get a target",
                noTargetFlowViewHandler.hasPropertiesNavigationTarget(), is(false));
    }
}
