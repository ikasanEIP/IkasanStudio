package org.ikasan.studio.intellij.importer;

import com.intellij.diff.DiffManager;
import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.requests.DiffRequest;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.diff.util.DiffUserDataKeys;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.JarFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.DumbModeTestUtils;
import com.intellij.testFramework.HeavyPlatformTestCase;
import com.intellij.testFramework.IndexingTestUtil;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.ui.table.JBTable;
import java.awt.Component;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import javax.swing.*;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableModel;
import org.apache.maven.model.Dependency;
import org.ikasan.studio.core.importer.SourceCheckoutIdentity.Candidate;
import org.ikasan.studio.core.importer.SourceCheckoutIdentity.Check;
import org.ikasan.studio.core.importer.SourceCheckoutIdentity.Declaration;
import org.ikasan.studio.core.importer.SourceCheckoutIdentity.Inspection;
import org.ikasan.studio.core.importer.SourceCheckoutIdentity.Status;
import org.ikasan.studio.core.importer.SourceModuleImport.Analysis;
import org.ikasan.studio.core.importer.SourceModuleImport.FileChoice;
import org.ikasan.studio.core.importer.SourceModuleImport.ManagedFile;
import org.ikasan.studio.core.importer.SourceModuleImport.ReviewAction;
import org.ikasan.studio.core.importer.SourceModuleImport.SpringRegistration;
import org.ikasan.studio.core.importer.SourceModuleImport.SupportStatus;
import org.ikasan.studio.core.importer.SourceModuleImport;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.project.ApplicationLayout;
import org.ikasan.studio.core.project.StudioProjectLayout;
import org.ikasan.studio.intellij.project.GeneratedProjectSynchronizer;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.intellij.psi.StudioPsiUtils;
import org.ikasan.studio.ui.StudioBundle;
import org.jetbrains.org.objectweb.asm.ClassWriter;
import org.jetbrains.org.objectweb.asm.MethodVisitor;
import org.jetbrains.org.objectweb.asm.Opcodes;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

public class ImportSourceModuleDialogHeavyTest extends HeavyPlatformTestCase {
    public void testSpringReviewOffersPreviewButtonsAndTracksViewportWidth() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            Method content = dialog.getClass().getDeclaredMethod("springRegistrationContent",
                    SpringRegistration.class, JCheckBox.class);
            content.setAccessible(true);
            SpringRegistration candidate = new SpringRegistration("user/ImportedSourceComponents.java",
                    "class ImportedSourceComponents {}", List.of("test.ComponentFactory"), List.of("Example bean"),
                    List.of(), Map.of());
            JScrollPane review = (JScrollPane) content.invoke(dialog, candidate, new JCheckBox());
            assertEquals(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER, review.getHorizontalScrollBarPolicy());
            assertTrue(((Scrollable) review.getViewport().getView()).getScrollableTracksViewportWidth());

            Method preview = dialog.getClass().getDeclaredMethod("springPreviewButton",
                    String.class, String.class, String.class, boolean.class);
            preview.setAccessible(true);
            for (String key : List.of("sourceImport.registration.viewFile", "sourceImport.registration.factoryDetails")) {
                String label = StudioBundle.message(key);
                JPanel controls = (JPanel) preview.invoke(dialog, label, label, "Preview text", true);
                JButton button = (JButton) controls.getComponent(0);
                assertEquals(label, button.getText());
                assertTrue(button.isEnabled());
            }
        } finally {
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

    private static Path compiledFactory(Path workspace) throws Exception {
        Path output = Files.createDirectory(workspace.resolve("classes"));
        ClassWriter component = new ClassWriter(0);
        component.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT
                        | Opcodes.ACC_ANNOTATION, "org/springframework/stereotype/Component", null, "java/lang/Object",
                new String[]{"java/lang/annotation/Annotation"});
        writeClass(output, "org/springframework/stereotype/Component", component);
        ClassWriter router = new ClassWriter(0);
        router.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fixture/Router", "<T:Ljava/lang/Object;>Ljava/lang/Object;",
                "java/lang/Object", null);
        writeClass(output, "fixture/Router", router);
        ClassWriter publisher = new ClassWriter(0);
        publisher.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fixture/Publisher", null, "java/lang/Object", null);
        writeClass(output, "fixture/Publisher", publisher);
        ClassWriter base = new ClassWriter(0);
        base.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fixture/Base", "<C:Ljava/lang/Object;>Ljava/lang/Object;",
                "java/lang/Object", null);
        MethodVisitor create = base.visitMethod(Opcodes.ACC_PUBLIC, "create",
                "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/Object;", "(Ljava/lang/String;Ljava/lang/String;)TC;", null);
        create.visitCode();
        create.visitInsn(Opcodes.ACONST_NULL);
        create.visitInsn(Opcodes.ARETURN);
        create.visitMaxs(1, 3);
        create.visitEnd();
        writeClass(output, "fixture/Base", base);
        ClassWriter factory = new ClassWriter(0);
        factory.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fixture/Factory",
                "<T:Ljava/lang/Object;>Lfixture/Base<Lfixture/Router<TT;>;>;", "fixture/Base", null);
        factory.visitAnnotation("Lorg/springframework/stereotype/Component;", true).visitEnd();
        writeClass(output, "fixture/Factory", factory);
        ClassWriter beanAnnotation = new ClassWriter(0);
        beanAnnotation.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT
                        | Opcodes.ACC_ANNOTATION, "org/springframework/context/annotation/Bean", null, "java/lang/Object",
                new String[]{"java/lang/annotation/Annotation"});
        writeClass(output, "org/springframework/context/annotation/Bean", beanAnnotation);
        ClassWriter configuration = new ClassWriter(0);
        configuration.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fixture/FactoryAutoConfiguration", null, "java/lang/Object", null);
        MethodVisitor bean = configuration.visitMethod(Opcodes.ACC_PUBLIC, "xpathRouterComponentFactory",
                "()Lfixture/Factory;", "()Lfixture/Factory<Ljava/lang/String;>;", null);
        bean.visitAnnotation("Lorg/springframework/context/annotation/Bean;", true).visitEnd();
        bean.visitCode();
        bean.visitInsn(Opcodes.ACONST_NULL);
        bean.visitInsn(Opcodes.ARETURN);
        bean.visitMaxs(1, 1);
        bean.visitEnd();
        writeClass(output, "fixture/FactoryAutoConfiguration", configuration);
        Path bootImports = output.resolve("META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports");
        Files.createDirectories(bootImports.getParent());
        Files.writeString(bootImports, "fixture.FactoryAutoConfiguration\n");
        return output;
    }

    public void testResolvesACompiledSpringFactoryWithAnInheritedGenericReturnType() throws Exception {
        Path workspace = createTempDirectory().toPath();
        Path output = compiledFactory(workspace);
        Path generated = Files.createDirectory(workspace.resolve("generated"));
        Path flowPath = Files.writeString(generated.resolve("Flow.java"), "class Flow {}");
        VirtualFile root = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(generated);
        assertNotNull(root);
        ModuleRootModificationUtil.addContentRoot(getModule(), root);
        ModuleRootModificationUtil.addModuleLibrary(getModule(), "compiled fixture", List.of(output.toUri().toString()), List.of());
        VirtualFile flow = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(flowPath);
        assertNotNull(flow);
        // Adding a library can queue another indexing cycle after the project first becomes smart.
        IndexingTestUtil.waitUntilIndexesAreReady(getProject());
        Future<String> resolved = ApplicationManager.getApplication().executeOnPooledThread(() ->
                StudioPsiUtils.resolveSpringFactory(getProject(), flow, "fixture.Factory", true, "fixture.Router"));
        assertEquals("xpathRouterComponentFactory", PlatformTestUtil.waitForFuture(resolved));
    }

    private static final String LOCAL_FACTORY = "src/main/java/demo/ComponentFactory.java";
    private static final String FLOW = "src/main/java/demo/OrdersFlow.java";
    private static final String PUBLISHER = "src/main/java/demo/PublisherFlow.java";
    private static final String PUBLISHER_FACTORY = "src/main/java/demo/PublisherFactory.java";

    private static final class PendingMaven implements SourceImportFollowUp.MavenSync {
        int attempts;
        Runnable success;
        Runnable failure;

        @Override public void start(Project project, Runnable imported, Runnable failed) {
            attempts++;
            success = imported;
            failure = failed;
        }
    }

    private static void write(Path root, String name, String text) throws Exception {
        Path path = root.resolve(name);
        Files.createDirectories(path.getParent());
        Files.writeString(path, text);
    }

    private Path legacyCheckout(Path destination) throws Exception {
        Path checkout = createTempDirectory().toPath();
        String pom = "<project><modelVersion>4.0.0</modelVersion><groupId>demo</groupId><artifactId>orders</artifactId><version>1</version>";
        write(destination, "pom.xml", pom + "</project>");
        write(destination, "generated/src/main/model/model.json", "{\"name\":\"orders\",\"version\":\"V4.1.6\"}");
        write(destination, "generated/src/main/java/studio/Application.java", """
                package studio;
                @org.springframework.context.annotation.ComponentScan("org.ikasan.studio.boot")
                class Application {}
                """);
        write(destination, "generated/src/main/java/studio/ComponentFactoryOrders.java", """
                package studio;
                class ComponentFactoryOrders {
                    @jakarta.annotation.Resource demo.XPathFilter assetFilter;
                    @jakarta.annotation.Resource fixture.Router orderRouter;
                    @jakarta.annotation.Resource fixture.Producer ionProducer;
                }
                """);
        write(checkout, "pom.xml", pom + """
                <dependencies><dependency><groupId>demo</groupId><artifactId>legacy-xml</artifactId>
                <version>2</version></dependency></dependencies></project>
                """);
        write(checkout, "config/orders.properties", "module.name=orders\n");
        write(checkout, "src/main/java/demo/XPathFilter.java", """
                package demo;
                public class XPathFilter implements Filter<String> {
                    public void setConfiguration(String configuration) {}
                    public void setConfiguredResourceId(String id) {}
                }
                interface Filter<T> {}
                """);
        write(checkout, LOCAL_FACTORY, """
                package demo;
                @org.springframework.stereotype.Component
                public class ComponentFactory {
                    @org.springframework.context.annotation.Bean
                    public Filter<String> xpathFilter(String config) {
                        XPathFilter filter = new XPathFilter();
                        filter.setConfiguration(config);
                        filter.setConfiguredResourceId("orders-assetFilter");
                        return filter;
                    }
                }
                """);
        write(checkout, FLOW, """
                package demo;
                import fixture.Factory;
                import fixture.MissingFactory;
                public class OrdersFlow {
                    static final String CONFIG_NAME_SUFFIX = "OrderImportFlow";
                    static final String CONFIG_PREFIX = "orders.import.flow";
                    @jakarta.annotation.Resource Factory<String> router;
                    @jakarta.annotation.Resource MissingFactory producer;
                    @org.springframework.context.annotation.Bean public Object flow() {
                        return builder.getFlowBuilder("Orders")
                            .singleRecipientRouter("Order Router", router.create(CONFIG_NAME_SUFFIX, CONFIG_PREFIX))
                            .producer("Ion Producer", producer.create(CONFIG_NAME_SUFFIX, CONFIG_PREFIX));
                    }
                }
                """);
        write(checkout, "src/main/java/demo/Helper.java", """
                package demo;
                class Helper {
                    static final String CONFIG_NAME_SUFFIX = "WrongFlow";
                    static final String CONFIG_PREFIX = "wrong.prefix";
                }
                """);
        write(destination, "generated/src/main/java/studio/ComponentFactoryPublisherFlow.java", """
                package studio;
                class ComponentFactoryPublisherFlow {
                    @jakarta.annotation.Resource demo.MessageConverter objectConverter;
                    @jakarta.annotation.Resource fixture.Publisher outboundProducer;
                }
                """);
        write(checkout, "src/main/java/demo/MessageConverter.java", """
                package demo;
                @SuppressWarnings("unchecked")
                public class MessageConverter {}
                """);
        write(checkout, PUBLISHER_FACTORY, """
                package demo;
                @org.springframework.stereotype.Component
                public class PublisherFactory extends fixture.Base<fixture.Publisher> {}
                """);
        write(checkout, PUBLISHER, """
                package demo;
                @org.springframework.context.annotation.Configuration
                public class PublisherFlow {
                    public static final String CONFIG_PREFIX = "orders.publisher.flow";
                    public static final String CONFIG_NAME_SUFFIX = "PublisherFlow";
                    @jakarta.annotation.Resource private PublisherFactory factory;
                    @org.springframework.context.annotation.Bean public Object flow() {
                        return builder.getFlowBuilder("Publisher Flow")
                            .converter("Object Converter", new MessageConverter())
                            .producer("Outbound Producer", factory.create(CONFIG_NAME_SUFFIX, CONFIG_PREFIX + ".producer"));
                    }
                }
                """);
        return checkout;
    }

    private void attachFactoryJar(Path destination) throws Exception {
        Path workspace = createTempDirectory().toPath();
        Path classes = compiledFactory(workspace);
        Path jar = workspace.resolve("legacy-xml-2.jar");
        try (JarOutputStream stream = new JarOutputStream(Files.newOutputStream(jar));
             Stream<Path> entries = Files.walk(classes)) {
            for (Path entry : entries.filter(Files::isRegularFile).toList()) {
                stream.putNextEntry(new JarEntry(FileUtil.toSystemIndependentName(classes.relativize(entry).toString())));
                Files.copy(entry, stream);
                stream.closeEntry();
            }
        }
        VirtualFile generated = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(destination.resolve("generated"));
        assertNotNull(generated);
        ModuleRootModificationUtil.addContentRoot(getModule(), generated);
        VirtualFile user = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(destination.resolve("user/src/main/java"));
        assertNotNull(user);
        PsiTestUtil.addContentRoot(getModule(), user);
        PsiTestUtil.addSourceRoot(getModule(), user);
        VirtualFile library = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(jar);
        assertNotNull(library);
        VirtualFile root = JarFileSystem.getInstance().getJarRootForLocalFile(library);
        assertNotNull(root);
        assertNotNull(root.findFileByRelativePath("fixture/Factory.class"));
        ModuleRootModificationUtil.addModuleLibrary(getModule(), "legacy-xml", List.of(root.getUrl()), List.of());
    }

    private SourceImportReviewPanel transfer(ImportSourceModuleDialog dialog, Path checkout, Path destination,
                                             PendingMaven sync) throws Exception {
        Analysis initial = SourceModuleImport.analyse(checkout, destination, () -> { });
        assertEquals(3, initial.inlineFactoryCalls().size());
        assertEquals(1, initial.inlineWiring().constructions().size());
        dialog.acceptAnalysis(initial, checkout);
        SimpleDiffRequest pomDiff = requiredComparison(dialog.pomComparison());
        String proposedPom = ((DocumentContent) pomDiff.getContents().get(1)).getDocument().getText();
        assertFalse(Files.readString(destination.resolve("pom.xml")).contains("legacy-xml"));
        ((JButton) field(dialog, "copyAllNewButton")).doClick();
        JTable table = (JTable) field(dialog, "table");
        int helper = initial.files().stream().map(FileChoice::source).toList().indexOf("src/main/java/demo/Helper.java");
        table.setRowSelectionInterval(table.convertRowIndexToView(helper), table.convertRowIndexToView(helper));
        Document merged = ((DocumentContent) requiredComparison(dialog.comparison(table)).getContents().get(1)).getDocument();
        WriteAction.run(() -> merged.setText("// reviewed edit\n" + merged.getText()));
        PlatformTestUtil.waitWithEventsDispatching("Local registration was lost before Maven import",
                () -> !((Timer) fieldValue(dialog, "mergeRefresh")).isRunning() && dialog.isOKActionEnabled()
                        && Boolean.FALSE.equals(fieldValue(dialog, "springReviewPending"))
                        && fieldValue(dialog, "registrationCandidate") != null, 15);
        SpringRegistration local = (SpringRegistration) field(dialog, "registrationCandidate");
        assertEquals(1, local.adaptations().size());
        assertFalse(local.javaSource().contains("fixture.Factory"));
        assertTrue(local.javaSource().contains("Bean(\"objectConverter\")"));
        assertTrue(local.javaSource().contains("return new demo.MessageConverter();"));
        assertFalse(local.javaSource().contains("outboundProducer"));
        Field approved = dialog.getClass().getDeclaredField("approvedRegistration");
        approved.setAccessible(true);
        approved.set(dialog, local);
        try (MockedStatic<StudioProjectFiles> files = Mockito.mockStatic(StudioProjectFiles.class)) {
            files.when(() -> StudioProjectFiles.getApplicationBasePath(getProject())).thenReturn(destination.toString());
            ((JTextField) field(dialog, "source")).postActionEvent();
        }
        PlatformTestUtil.waitWithEventsDispatching("Refreshing the checkout lost the approval",
                () -> dialog.isOKActionEnabled() && Boolean.FALSE.equals(fieldValue(dialog, "springReviewPending")), 15);
        assertNotSame(initial, field(dialog, "analysis"));
        assertEquals(local, field(dialog, "approvedRegistration"));
        assertFalse(((Map<?, ?>) field(dialog, "stagedJava")).isEmpty());
        assertFalse(Files.exists(destination.resolve("user/" + LOCAL_FACTORY)));
        assertFalse(dialog.isDisposed());
        assertNull(dialog.doValidate());
        assertFalse((Boolean) field(dialog, "reviewFailed"));
        dialog.doOKAction();
        SourceImportReviewPanel page = (SourceImportReviewPanel) field(dialog, "followUp");
        assertTrue("The reviewed transfer must commit before Maven sync", page.active());
        PlatformTestUtil.waitWithEventsDispatching("Maven import was not requested",
                () -> sync.attempts == 1 || page.canRetry(), 15);
        assertEquals(((JTextArea) field(page, "status")).getText(), 1, sync.attempts);
        assertFalse(dialog.isDisposed());
        assertFalse(dialog.isOKActionEnabled());
        assertTrue(Files.readString(destination.resolve(local.destination())).contains("demo.ComponentFactory.class"));
        assertEquals(local.javaSource(), Files.readString(destination.resolve(local.destination())));
        String adapted = Files.readString(destination.resolve("user/" + LOCAL_FACTORY));
        assertTrue(adapted.contains("{ \"xpathFilter\", \"assetFilter\" }"));
        assertTrue(adapted.contains("public demo.XPathFilter xpathFilter"));
        assertTrue(adapted.contains("filter.setConfiguration(config);"));
        assertTrue(adapted.contains("filter.setConfiguredResourceId(\"orders-assetFilter\");"));
        assertTrue(Files.readString(checkout.resolve(LOCAL_FACTORY)).contains("public Filter<String> xpathFilter"));
        assertTrue(proposedPom.contains("<artifactId>legacy-xml</artifactId>"));
        assertEquals(proposedPom, Files.readString(destination.resolve("pom.xml")).replace("\r\n", "\n"));
        assertTrue(Files.readString(destination.resolve("user/src/main/java/demo/Helper.java")).startsWith("// reviewed edit"));
        return page;
    }

    public void testOneSessionKeepsLocalAdaptationAndMergeThroughFailedSyncRetryAndQualifiedJarAdapter() throws Exception {
        Path destination = createTempDirectory().toPath();
        Path checkout = legacyCheckout(destination);
        PendingMaven sync = new PendingMaven();
        ImportSourceModuleDialog dialog = new ImportSourceModuleDialog(getProject(), false, sync);
        try {
            SourceImportReviewPanel page = transfer(dialog, checkout, destination, sync);
            String pom = Files.readString(destination.resolve("pom.xml"));
            String adapted = Files.readString(destination.resolve("user/" + LOCAL_FACTORY));
            Runnable staleSuccess = sync.success;
            sync.failure.run();
            PlatformTestUtil.waitWithEventsDispatching("Missing failure review", () -> page.review() != null, 20);
            assertTrue(page.review().mavenFailed());
            assertNull(page.review().registration());
            assertTrue(page.review().details(false).contains("fixture.Factory"));
            assertEquals(page.checkpoint(), SourceImportFollowUp.Checkpoint.pending(getProject()));
            ((JButton) field(page, "retry")).doClick();
            PlatformTestUtil.waitWithEventsDispatching("Missing retry", () -> sync.attempts == 2, 15);
            staleSuccess.run();
            attachFactoryJar(destination);
            assertNull(page.review());
            DumbModeTestUtils.runInDumbModeSynchronously(getProject(), () -> {
                sync.success.run();
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
                assertTrue(((JTextArea) fieldValue(page, "status")).getText().contains(
                        StudioBundle.message("sourceImport.session.indexing")));
                assertNull(page.review());
            });
            PlatformTestUtil.waitWithEventsDispatching("Missing final review", () -> page.review() != null, 20);
            SourceImportFollowUp.Review finalReview = page.review();
            String findings = finalReview.details(true);
            assertNotNull(findings, finalReview.registration());
            String code = finalReview.registration().javaSource();
            assertTrue(code, code.contains("Qualifier(\"xpathRouterComponentFactory\")"));
            assertEquals(List.of("demo.PublisherFactory"), finalReview.registration().components());
            assertFalse(code, code.contains("fixture.Factory.class"));
            assertTrue(code, code.contains("factory.create(\"OrderImportFlow\", \"orders.import.flow\")"));
            assertTrue(code, code.contains("Bean(\"orderRouter\")"));
            assertTrue(code, code.contains("Bean(\"outboundProducer\")"));
            assertTrue(code, code.contains("factory.create(\"PublisherFlow\", \"orders.publisher.flow.producer\")"));
            assertFalse(code, code.contains("objectConverter"));
            assertFalse(code, code.contains("ionProducer"));
            assertEquals(findings, 1, finalReview.remaining().size());
            assertTrue(findings, findings.contains("ionProducer") && findings.contains("fixture.Producer")
                    && findings.contains("fixture.MissingFactory") && findings.contains(FLOW + ":12"));
            assertFalse(findings.contains("assetFilter"));
            assertFalse(findings.contains("orderRouter"));
            assertFalse(findings.contains("objectConverter"));
            assertFalse(Files.exists(destination.resolve(finalReview.registration().destination())));
            ((JCheckBox) field(page, "include")).doClick();
            assertTrue(((JTextArea) field(page, "issues")).getText().contains("orderRouter"));
            assertTrue(finalReview.details(false).contains(FLOW + ":11"));
            ((JCheckBox) field(page, "include")).doClick();
            dialog.doOKAction();
            assertTrue(dialog.isDisposed());
            assertNull(SourceImportFollowUp.Checkpoint.pending(getProject()));
            assertEquals(code, Files.readString(destination.resolve(finalReview.registration().destination())));
            assertEquals(adapted, Files.readString(destination.resolve("user/" + LOCAL_FACTORY)));
            assertEquals(pom, Files.readString(destination.resolve("pom.xml")));
            assertTrue(Files.readString(destination.resolve("user/src/main/java/demo/Helper.java")).startsWith("// reviewed edit"));
            Analysis reopened = SourceModuleImport.analyse(checkout, destination, () -> { });
            assertNull(SourceModuleImport.previewSpringRegistration(reopened, Set.of(), Map.of()));
            assertEquals(1, SourceModuleImport.remainingActions(reopened, null).size());
            try (Stream<Path> reports = Files.list(destination.resolve("user/import-reviews"))) {
                List<Path> saved = reports.toList();
                assertEquals(2, saved.size());
                for (Path report : saved) if (!report.endsWith(page.checkpoint().report())) {
                    String text = Files.readString(report);
                    assertTrue(text, text.contains(page.checkpoint().report()) && text.contains("fixture.MissingFactory"));
                }
            }
        } finally {
            if (!dialog.isDisposed()) dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

    public void testIncompatibleInheritedReturnTypeBlocksOnlyTheCopiedFactoryCall() throws Exception {
        Path destination = createTempDirectory().toPath();
        Path checkout = legacyCheckout(destination);
        Path source = checkout.resolve(PUBLISHER_FACTORY);
        Files.writeString(source, Files.readString(source).replace("fixture.Publisher", "fixture.Router<String>"));
        PendingMaven sync = new PendingMaven();
        ImportSourceModuleDialog dialog = new ImportSourceModuleDialog(getProject(), false, sync);
        try {
            SourceImportReviewPanel page = transfer(dialog, checkout, destination, sync);
            attachFactoryJar(destination);
            sync.success.run();
            PlatformTestUtil.waitWithEventsDispatching("Missing factory review", () -> page.review() != null, 20);
            String findings = page.review().details(true);
            assertTrue(findings, findings.contains("outboundProducer") && findings.contains(PUBLISHER + ":10")
                    && findings.contains(StudioBundle.message("sourceImport.factory.METHOD", "demo.PublisherFactory", "fixture.Publisher")));
            assertFalse(findings, findings.contains("objectConverter"));
            assertNotNull(page.review().registration());
            String code = page.review().registration().javaSource();
            assertFalse(code, code.contains("outboundProducer"));
            assertTrue(code, code.contains("Bean(\"orderRouter\")"));
            dialog.doOKAction();
        } finally {
            if (!dialog.isDisposed()) dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

    public void testExistingCheckoutResumesAtMavenAndSavesTheReviewBesideTheApplication() throws Exception {
        Path root = Path.of(getProject().getBasePath());
        String pom = "<project><modelVersion>4.0.0</modelVersion><groupId>demo</groupId><artifactId>orders</artifactId><version>1</version></project>";
        write(root, "pom.xml", pom.replace("orders", "parent"));
        write(root, "jar/pom.xml", pom);
        write(root, StudioProjectLayout.COMMON, new ApplicationLayout("orders", true).marker());
        write(root, StudioProjectLayout.ADOPTION, "{\"applicationPackage\":\"studio\",\"original\":{}}");
        write(root, "jar/src/main/java/demo/Helper.java", "package demo; public class Helper {}");
        write(root, "generated/src/main/model/model.json", "{\"name\":\"orders\",\"version\":\"V4.1.6\"}");
        write(root, "generated/src/main/java/studio/Application.java", "package studio; class Application {}");
        String transfer = "jar/import-reviews/" + UUID.randomUUID() + ".md";
        write(root, transfer, "Original transfer");
        StudioProjectFiles.loadLayout(getProject(), root);
        Analysis analysis = SourceModuleImport.analyse(root.resolve("jar"), root, () -> { });
        SourceImportFollowUp.Checkpoint checkpoint = SourceImportFollowUp.Checkpoint.committed(
                analysis, root.resolve(transfer), true, false);
        checkpoint.remember(getProject());
        PendingMaven sync = new PendingMaven();
        ImportSourceModuleDialog dialog = new ImportSourceModuleDialog(getProject(), false, sync);
        try {
            ((JButton) field(dialog, "resume")).doClick();
            SourceImportReviewPanel page = (SourceImportReviewPanel) field(dialog, "followUp");
            PlatformTestUtil.waitWithEventsDispatching("Missing sync for adopted module", () -> sync.attempts == 1, 15);
            sync.success.run();
            PlatformTestUtil.waitWithEventsDispatching("Missing review after Maven reload", () -> page.review() != null, 20);
            assertEquals(analysis.originalPom(), page.review().saved().originalPom());
            dialog.doOKAction();
            assertTrue(dialog.isDisposed());
            assertNull(SourceImportFollowUp.Checkpoint.pending(getProject()));
            assertEquals(pom, Files.readString(root.resolve("jar/pom.xml")));
            assertEquals("Original transfer", Files.readString(root.resolve(transfer)));
            try (Stream<Path> reports = Files.list(root.resolve("jar/import-reviews"))) {
                assertEquals(2L, reports.count());
            }
            assertFalse(Files.exists(root.resolve("user")));
        } finally {
            checkpoint.forget(getProject());
            if (!dialog.isDisposed()) dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

    public void testPlainSourceTransferFinishesWithoutSchedulingAnUnnecessaryMavenSync() throws Exception {
        Path destination = createTempDirectory().toPath();
        Path checkout = createTempDirectory().toPath();
        String pom = "<project><modelVersion>4.0.0</modelVersion><groupId>demo</groupId>"
                + "<artifactId>local</artifactId><version>1</version></project>";
        write(checkout, "pom.xml", pom);
        write(checkout, "config/local.properties", "module.name=local\n");
        write(checkout, "src/main/java/demo/Helper.java", "package demo; public class Helper {}");
        write(destination, "pom.xml", pom);
        write(destination, "generated/src/main/model/model.json", "{\"name\":\"local\",\"version\":\"V4.1.6\"}");
        write(destination, "generated/src/main/java/studio/Application.java", "package studio; class Application {}");
        PendingMaven sync = new PendingMaven();
        ImportSourceModuleDialog dialog = new ImportSourceModuleDialog(getProject(), false, sync);
        try {
            dialog.acceptAnalysis(SourceModuleImport.analyse(checkout, destination, () -> { }), checkout);
            ((JButton) field(dialog, "copyAllNewButton")).doClick();
            assertNull(dialog.pomComparison());
            PlatformTestUtil.waitWithEventsDispatching("Missing initial review", dialog::isOKActionEnabled, 15);
            dialog.doOKAction();
            SourceImportReviewPanel page = (SourceImportReviewPanel) field(dialog, "followUp");
            PlatformTestUtil.waitWithEventsDispatching("No local review", () -> page.review() != null, 15);
            assertEquals(0, sync.attempts);
            assertEquals(StudioBundle.message("sourceImport.session.noFindings"), page.review().details(false));
            dialog.doOKAction();
            assertTrue(dialog.isDisposed());
            assertEquals(pom, Files.readString(destination.resolve("pom.xml")));
            assertTrue(Files.exists(destination.resolve("user/src/main/java/demo/Helper.java")));
        } finally {
            if (!dialog.isDisposed()) dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

    public void testFinishingAfterCancelledMavenRecordsBothUncheckedCallsWithoutWritingLibraryBeans() throws Exception {
        Path destination = createTempDirectory().toPath();
        Path checkout = legacyCheckout(destination);
        PendingMaven sync = new PendingMaven();
        ImportSourceModuleDialog dialog = new ImportSourceModuleDialog(getProject(), false, sync);
        try {
            SourceImportReviewPanel page = transfer(dialog, checkout, destination, sync);
            String local = Files.readString(destination.resolve("user/" + LOCAL_FACTORY));
            sync.failure.run();
            PlatformTestUtil.waitWithEventsDispatching("Missing failed sync review", () -> page.review() != null, 20);
            String findings = page.review().details(false);
            assertTrue(findings, findings.contains(StudioBundle.message("sourceImport.session.mavenFailed")));
            assertTrue(findings, findings.contains("orderRouter") && findings.contains(FLOW + ":11"));
            assertTrue(findings, findings.contains("ionProducer") && findings.contains(FLOW + ":12"));
            assertTrue(findings, findings.contains("outboundProducer") && findings.contains(PUBLISHER + ":10"));
            assertFalse(findings, findings.contains("objectConverter"));
            assertFalse(findings, findings.contains("assetFilter"));
            dialog.doOKAction();
            assertTrue(dialog.isDisposed());
            assertNull(SourceImportFollowUp.Checkpoint.pending(getProject()));
            assertEquals(local, Files.readString(destination.resolve("user/" + LOCAL_FACTORY)));
            try (Stream<Path> files = Files.list(destination.resolve("user/src/main/java/org/ikasan/studio/boot/imported"))) {
                assertEquals(List.of("ImportedSourceComponents.java"), files.map(file -> file.getFileName().toString()).toList());
            }
            try (Stream<Path> files = Files.list(destination.resolve("user/import-reviews"))) {
                Path report = files.filter(path -> !path.endsWith(page.checkpoint().report())).findFirst().orElseThrow();
                assertTrue(Files.readString(report).contains(findings));
            }
        } finally {
            if (!dialog.isDisposed()) dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

    public void testPauseDuringMavenResumesSavedTransferAndRejectsStaleSourceWithoutWritingAdapter() throws Exception {
        Path destination = createTempDirectory().toPath();
        Path checkout = legacyCheckout(destination);
        PendingMaven sync = new PendingMaven();
        ImportSourceModuleDialog first = new ImportSourceModuleDialog(getProject(), false, sync);
        SourceImportReviewPanel paused;
        try {
            paused = transfer(first, checkout, destination, sync);
        } finally {
            first.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
        String adopted = Files.readString(destination.resolve("user/" + LOCAL_FACTORY));
        sync.success.run();
        PendingMaven next = new PendingMaven();
        ImportSourceModuleDialog resumed = new ImportSourceModuleDialog(getProject(), true, next);
        try {
            JButton resume = (JButton) field(resumed, "resume");
            assertTrue(resume.isVisible());
            try (MockedStatic<StudioProjectFiles> files = Mockito.mockStatic(StudioProjectFiles.class)) {
                files.when(() -> StudioProjectFiles.getApplicationBasePath(getProject())).thenReturn(destination.toString());
                resume.doClick();
            }
            SourceImportReviewPanel page = (SourceImportReviewPanel) field(resumed, "followUp");
            PlatformTestUtil.waitWithEventsDispatching("Missing resumed sync", () -> next.attempts == 1, 15);
            assertEquals(paused.checkpoint(), page.checkpoint());
            assertFalse(page.checkpoint().properties());
            assertNull(paused.review());
            Path pom = destination.resolve("pom.xml");
            String corrected = Files.readString(pom) + "\n<!-- corrected during sync -->\n";
            Files.writeString(pom, corrected);
            attachFactoryJar(destination);
            next.success.run();
            PlatformTestUtil.waitWithEventsDispatching("Stale sync was accepted", page::canRetry, 20);
            assertNull(page.review());
            resumed.doOKAction();
            PlatformTestUtil.waitWithEventsDispatching("Missing reload of changed POM", () -> next.attempts == 2, 15);
            next.success.run();
            PlatformTestUtil.waitWithEventsDispatching("Missing resumed review", () -> page.review() != null, 20);
            SourceImportFollowUp.Review before = page.review();
            assertNotNull(before.details(true), before.registration());
            Path flow = checkout.resolve(FLOW);
            String original = Files.readString(flow);
            Files.writeString(flow, original.replace("orders.import.flow", "orders.new.flow"));
            resumed.doOKAction();
            assertTrue(page.canRetry());
            assertTrue(((JTextArea) field(page, "status")).getText().contains(StudioBundle.message("sourceImport.session.stale")));
            assertFalse(Files.exists(destination.resolve(before.registration().destination())));
            resumed.doOKAction();
            PlatformTestUtil.waitWithEventsDispatching("No sync on recheck", () -> next.attempts == 3, 15);
            next.success.run();
            PlatformTestUtil.waitWithEventsDispatching("No new preview", () -> page.review() != null, 20);
            assertTrue(page.review().registration().javaSource().contains("orders.new.flow"));
            assertEquals(corrected, Files.readString(pom));
            assertEquals(adopted, Files.readString(destination.resolve("user/" + LOCAL_FACTORY)));
            assertFalse(Files.exists(destination.resolve(before.registration().destination())));
            ModuleRootModificationUtil.updateModel(getModule(), model -> model.getModuleLibraryTable()
                    .removeLibrary(Objects.requireNonNull(model.getModuleLibraryTable().getLibraryByName("legacy-xml"))));
            resumed.doOKAction();
            assertTrue("Removing the reviewed JAR must invalidate the preview", page.canRetry());
            assertFalse(Files.exists(destination.resolve(before.registration().destination())));
        } finally {
            resumed.close(DialogWrapper.CANCEL_EXIT_CODE);
            paused.checkpoint().forget(getProject());
        }
    }

    private static void writeClass(Path root, String name, ClassWriter writer) throws Exception {
        writer.visitEnd();
        Path file = root.resolve(name + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, writer.toByteArray());
    }

    public void testMissingDestinationIsLabelledAndCopyGuidanceTracksStagingAfterSorting() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            Analysis base = (SourceModuleImport.Analysis) field(dialog, "analysis");
            FileChoice first = base.files().get(0);
            FileChoice second = base.files().get(1);
            List<FileChoice> files = List.of(
                    new SourceModuleImport.FileChoice(first.source(), first.destination(), first.bytes(), null, false, false, "New"),
                    new SourceModuleImport.FileChoice(second.source(), second.destination(), second.bytes(), "", false, false, "Existing empty file"));
            dialog.acceptAnalysis(new SourceModuleImport.Analysis(base.sourceRoot(), base.destinationRoot(), files,
                    base.beans(), base.properties(), base.dependencies(), base.notes(), base.originalPom(), base.generatedInputs(),
                    base.managedFiles(), base.supportInputs(), base.identity()), base.sourceRoot());
            JTable table = (JTable) field(dialog, "table");
            TableModel model = table.getModel();
            assertTrue(model.getValueAt(0, 2).toString().startsWith(
                    StudioBundle.message("sourceImport.file.new", first.destination())));
            assertFalse(model.getValueAt(1, 2).toString().startsWith(
                    StudioBundle.message("sourceImport.file.new", second.destination())));
            table.getRowSorter().toggleSortOrder(1);
            int row = table.convertRowIndexToView(0);
            table.setRowSelectionInterval(row, row);
            JTextArea details = (JTextArea) field(dialog, "fileDetails");
            assertTrue(details.getText().contains(StudioBundle.message("sourceImport.file.newHelp")));
            int destinationColumn = table.convertColumnIndexToView(2);
            JLabel label = (JLabel) table.prepareRenderer(table.getCellRenderer(row, destinationColumn), row, destinationColumn);
            assertTrue(label.getToolTipText().contains(first.destination()));
            assertTrue(label.getToolTipText().contains(StudioBundle.message("sourceImport.file.newHelp")));
            model.setValueAt(Boolean.TRUE, 0, 0);
            assertTrue(details.getText().contains(StudioBundle.message("sourceImport.file.newSelected")));
            model.setValueAt(Boolean.FALSE, 0, 0);
            assertTrue(details.getText().contains(StudioBundle.message("sourceImport.file.newHelp")));
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testSourceReviewHonoursThePropertiesStepChosenInTheParentJourney() throws Exception {
        for (boolean selected : new boolean[]{false, true}) {
            ImportSourceModuleDialog dialog = new ImportSourceModuleDialog(getProject(), selected);
            try { assertEquals(selected, ((JCheckBox) field(dialog, "properties")).isSelected()); }
            finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
        }
    }

    public void testAnalysisDefaultsNewCodeAndDependenciesButProtectsExistingCodeWiringAndManualItemsAndCancelDoesNotWrite() throws Exception {
        Path root = Files.createTempDirectory("studio-source-wizard");
        Path original = root.resolve("original"); Path destination = root.resolve("studio");
        Files.createDirectories(original); Files.createDirectories(destination);
        String bytes = Base64.getEncoder().encodeToString("class Bespoke {}".getBytes(StandardCharsets.UTF_8));
        Dependency dependency = new Dependency(); dependency.setGroupId("customer"); dependency.setArtifactId("client"); dependency.setVersion("1");
        Dependency local = dependency.clone(); local.setArtifactId("local"); local.setScope("system"); local.setSystemPath("/original/local.jar");
        Analysis analysis = new SourceModuleImport.Analysis(original, destination, List.of(
                new SourceModuleImport.FileChoice("src/main/java/Bespoke.java", "user/src/main/java/Bespoke.java", bytes, null, true, false, "Matched"),
                new SourceModuleImport.FileChoice("src/main/java/Config.java", "user/src/main/java/Config.java", bytes, null, false, true, "Review wiring"),
                new SourceModuleImport.FileChoice("src/main/java/Existing.java", "user/src/main/java/Existing.java", bytes, bytes, true, false, "Existing")),
                List.of(), List.of(), List.of(new SourceModuleImport.DependencyChoice("customer:client:jar:", dependency, true, "Original declaration"),
                        new SourceModuleImport.DependencyChoice("customer:local:jar:", local, false, "Non-portable system path")),
                List.of(), bytes, Map.of(), List.of(), Map.of(), identity(original, destination, "Example", "Example"));
        ImportSourceModuleDialog dialog = new ImportSourceModuleDialog(getProject());
        try {
            dialog.acceptAnalysis(analysis, original);
            JTable table = (JTable) field(dialog, "table"); TableModel model = table.getModel();
            ((AbstractTableModel) model).fireTableDataChanged();
            assertEquals(5, model.getRowCount());
            assertEquals(Boolean.FALSE, model.getValueAt(0, 0));
            assertEquals(Boolean.FALSE, model.getValueAt(1, 0));
            assertEquals(Boolean.FALSE, model.getValueAt(2, 0));
            assertEquals(Boolean.TRUE, model.getValueAt(3, 0));
            assertEquals(Boolean.FALSE, model.getValueAt(4, 0));
            assertEquals(StudioBundle.message("sourceImport.dependency.manual"), model.getValueAt(4, 2));
            assertTrue(model.isCellEditable(4, 0));
            int manualRow = table.convertRowIndexToView(4);
            Component checkbox = table.getCellRenderer(manualRow, 1).getTableCellRendererComponent(table, Boolean.FALSE, false, false, manualRow, 1);
            assertTrue(checkbox.isEnabled());
            assertEquals(StudioBundle.message("sourceImport.copyAnyway"), ((JButton) checkbox).getText());
            model.setValueAt(Boolean.TRUE, 0, 0);
            assertEquals(Boolean.TRUE, model.getValueAt(0, 0));
            Method validate = dialog.getClass().getDeclaredMethod("doValidate"); validate.setAccessible(true);
            assertNull(validate.invoke(dialog));
            ((JTextField) field(dialog, "source")).setText(root.resolve("different").toString());
            assertNotNull(validate.invoke(dialog));
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
            assertFalse(Files.exists(destination.resolve("user")));
        } finally {
            if (!dialog.isDisposed()) dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
            Files.deleteIfExists(destination); Files.deleteIfExists(original); Files.deleteIfExists(root);
        }
    }
    public void testOriginalColumnsAndSortedComparisonsOfferEditableSupport() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            JTable table = (JTable) field(dialog, "table");
            assertEquals(StudioBundle.message("sourceImport.evidence"), table.getColumnName(0));
            assertEquals("user/B.java", table.getModel().getValueAt(0, 2));
            table.getRowSorter().toggleSortOrder(1);
            table.setRowSelectionInterval(0, 0);
            assertDiff(dialog.comparison(table), "original A", "destination A");
            JTable support = (JTable) field(dialog, "supportTable");
            assertEquals(1, support.getRowCount());
            assertFalse(support.isCellEditable(0, 0)); assertTrue(support.isCellEditable(0, 1));
            support.setRowSelectionInterval(0, 0);
            assertDiff(dialog.comparison(support), "original support", "destination support");
            assertTrue(((JTextArea) field(dialog, "supportNotice")).isVisible());
            assertEquals(2, ((JTabbedPane) field(dialog, "reviewTabs")).getTabCount());
            assertEquals(StudioBundle.message("sourceImport.support.title"), ((JTabbedPane) field(dialog, "reviewTabs")).getTitleAt(1));
            assertEquals(2, table.getRowCount());
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testDoubleClickAndEnterOpenDiffsWithoutChangingImportSelections() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        ArrayList<SimpleDiffRequest> previews = new ArrayList<>();
        try (MockedStatic<DiffManager> service = Mockito.mockStatic(DiffManager.class);
             MockedConstruction<SourceComparisonDialog> dialogs = Mockito.mockConstruction(SourceComparisonDialog.class,
                     (mock, context) -> previews.add((SimpleDiffRequest) context.arguments().get(2)))) {
            DiffManager manager = Mockito.mock(DiffManager.class);
            service.when(DiffManager::getInstance).thenReturn(manager);
            JTable table = (JTable) field(dialog, "table"); table.setSize(800, 200); table.doLayout();
            table.getRowSorter().toggleSortOrder(1);
            doubleClick(table, 1);
            Mockito.verifyNoInteractions(manager);
            doubleClick(table, 0);
            table.getActionMap().get("studio.compareSource").actionPerformed(new ActionEvent(table, 0, "compare"));
            JTable support = (JTable) field(dialog, "supportTable"); support.setSize(800, 200); support.doLayout();
            doubleClick(support, 0);
            ArgumentCaptor<DiffRequest> requests = ArgumentCaptor.forClass(DiffRequest.class);
            Mockito.verify(manager, Mockito.never()).showDiff(Mockito.eq(getProject()), requests.capture());
            assertEquals(3, dialogs.constructed().size());
            assertEquals(3, previews.size());
            assertDiff(previews.get(0), "original A", "destination A");
            assertDiff(previews.get(2), "original support", "destination support");
            assertTrue(((Set<?>) field(dialog, "selectedFiles")).isEmpty());
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testComparisonSaveCommitsPreviewAndCancelDiscardsIt() throws Exception {
        ImportSourceModuleDialog parent = previewDialog();
        try {
            JTable table = (JTable) field(parent, "table"); table.setRowSelectionInterval(0, 0);
            SimpleDiffRequest request = requiredComparison(parent.comparison(table));
            Document destination = ((DocumentContent) request.getContents().get(1)).getDocument();
            SourceComparisonDialog cancelled = new SourceComparisonDialog(getProject(), parent.getContentPane(), request);
            Document cancelledPreview = ((DocumentContent) field(cancelled, "preview")).getDocument();
            WriteAction.run(() -> cancelledPreview.setText("discard me"));
            cancelled.close(DialogWrapper.CANCEL_EXIT_CODE);
            assertEquals("destination B", destination.getText());
            assertTrue(((Set<?>) field(parent, "selectedFiles")).isEmpty());
            SourceComparisonDialog saved = new SourceComparisonDialog(getProject(), parent.getContentPane(), request);
            Document savedPreview = ((DocumentContent) field(saved, "preview")).getDocument();
            WriteAction.run(() -> savedPreview.setText("keep me"));
            saved.doOKAction();
            assertEquals("keep me", destination.getText());
            assertTrue(((Set<?>) field(parent, "selectedFiles")).contains("src/B.java"));
        } finally { parent.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testSupportCopiesAndPartialEditsCanBeReverted() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            JTable support = (JTable) field(dialog, "supportTable");
            support.setRowSelectionInterval(0, 0);
            Document right = ((DocumentContent) requiredComparison(dialog.comparison(support)).getContents().get(1)).getDocument();
            assertTrue(right.isWritable());
            support.getModel().setValueAt(Boolean.TRUE, 0, 1);
            assertEquals("original support", right.getText());
            assertEquals(Boolean.TRUE, support.getValueAt(0, 1));
            support.getModel().setValueAt(Boolean.FALSE, 0, 1);
            assertEquals("destination support", right.getText());
            WriteAction.run(() -> right.setText("destination support with debug note"));
            assertEquals(Boolean.TRUE, support.getValueAt(0, 1));
            Method validation = dialog.getClass().getDeclaredMethod("doValidate"); validation.setAccessible(true);
            assertNull(validation.invoke(dialog));
            support.getModel().setValueAt(Boolean.FALSE, 0, 1);
            assertEquals("destination support", right.getText());
            assertTrue(((Set<?>) field(dialog, "selectedFiles")).isEmpty());
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testGenerationPreservesExplicitlyCustomisedSupportFiles() throws Exception {
        Path root = Files.createTempDirectory("studio-custom-support-generation");
        String debug = "user/src/main/java/org/ikasan/studio/component/DebugTransitionComponent.java";
        String copy = "user/src/main/java/org/ikasan/studio/component/utils/DeepCopyUtil.java";
        Files.createDirectories(root.resolve(debug).getParent()); Files.writeString(root.resolve(debug), "custom debug");
        Files.createDirectories(root.resolve(copy).getParent()); Files.writeString(root.resolve(copy), "custom copy");
        Path marker = root.resolve(SourceModuleImport.SUPPORT_CUSTOMISATIONS);
        Files.createDirectories(marker.getParent()); Files.writeString(marker, debug + "\n" + copy + "\n");
        Project project = Mockito.mock(Project.class);
        Mockito.when(project.getBasePath()).thenReturn(root.toString());
        try (MockedStatic<StudioProjectFiles> files = Mockito.mockStatic(StudioProjectFiles.class)) {
            files.when(() -> StudioProjectFiles.getApplicationBasePath(project)).thenReturn(root.toString());
            GeneratedProjectSynchronizer synchronizer = new GeneratedProjectSynchronizer(project);
            Method generate = synchronizer.getClass().getDeclaredMethod("saveDebugSupportClasses", Project.class,
                    Module.class);
            generate.setAccessible(true); generate.invoke(synchronizer, project, null);
            files.verify(() -> StudioProjectFiles.getApplicationBasePath(project), Mockito.times(2));
            files.verify(() -> StudioProjectFiles.layout(project), Mockito.times(2));
            files.verifyNoMoreInteractions();
            assertEquals("custom debug", Files.readString(root.resolve(debug)));
            assertEquals("custom copy", Files.readString(root.resolve(copy)));
        }
    }

    public void testSupportActionsAppearWithTheSelectedRowAndUpdateAfterCopyAndRevert() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            JTextArea details = (JTextArea) field(dialog, "supportDetails");
            JScrollPane pane = (JScrollPane) field(dialog, "supportDetailsPane");
            JTable support = (JTable) field(dialog, "supportTable");
            support.setRowSelectionInterval(0, 0);
            String comparison = StudioBundle.message("sourceImport.reviewAction.SUPPORT_COMPARE", "user/src/main/java/org/ikasan/studio/component/DebugTransitionComponent.java");
            PlatformTestUtil.waitWithEventsDispatching("Support action missing", () -> details.getText().contains(comparison), 10);
            assertTrue(pane.isVisible());
            assertEquals(2, ((JTabbedPane) field(dialog, "reviewTabs")).getTabCount());
            support.getModel().setValueAt(Boolean.TRUE, 0, 1);
            PlatformTestUtil.waitWithEventsDispatching("Completed action not removed", () -> !pane.isVisible(), 10);
            assertEquals(0, support.getSelectedRow());
            support.getModel().setValueAt(Boolean.FALSE, 0, 1);
            PlatformTestUtil.waitWithEventsDispatching("Reverted action not restored", () -> details.getText().contains(comparison), 10);
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testBeanConfirmationsAreHiddenButWiringDecisionsAndScanProblemsRemainVisible() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            Analysis original = (SourceModuleImport.Analysis) field(dialog, "analysis");
            FileChoice wiring = original.files().get(1);
            List<FileChoice> files = List.of(original.files().get(0), new SourceModuleImport.FileChoice(wiring.source(), wiring.destination(),
                    wiring.bytes(), wiring.previous(), false, true, "Review selected configuration"));
            Analysis analysis = new SourceModuleImport.Analysis(original.sourceRoot(), original.destinationRoot(), files,
                    List.of(new SourceModuleImport.BeanRequirement("aBean", "A", "generated/Factory.java", 12, List.of("src/A.java:3 — @Bean makeA returns A")),
                            new SourceModuleImport.BeanRequirement("libraryBean", "example.LibraryType", "generated/Factory.java", 20, List.of())),
                    original.properties(), original.dependencies(), List.of("Cannot parse source; review manually: src/Broken.java"),
                    original.originalPom(), original.generatedInputs(), original.managedFiles(), original.supportInputs(), original.identity());
            dialog.acceptAnalysis(analysis, original.sourceRoot());
            JTable table = (JTable) field(dialog, "table");
            PlatformTestUtil.waitWithEventsDispatching("Unmatched scan issue missing", () -> table.getRowCount() == 3, 10);
            table.getRowSorter().toggleSortOrder(1);
            int fileRow = table.convertRowIndexToView(1);
            assertFalse(String.valueOf(table.getModel().getValueAt(1, 2)).contains(StudioBundle.message("sourceImport.inline.attention")));
            table.setRowSelectionInterval(fileRow, fileRow);
            JTextArea details = (JTextArea) field(dialog, "fileDetails");
            assertFalse(details.getText().contains("aBean"));
            table.getModel().setValueAt(Boolean.TRUE, 1, 0);
            String wiringMessage = StudioBundle.message("sourceImport.reviewAction.WIRING", wiring.destination());
            PlatformTestUtil.waitWithEventsDispatching("Selected wiring decision hidden", () -> details.getText().contains(wiringMessage), 10);
            int issueRow = table.convertRowIndexToView(2);
            table.setRowSelectionInterval(issueRow, issueRow);
            assertFalse(table.isCellEditable(issueRow, 1));
            assertNull(dialog.comparison(table));
            assertTrue(details.getText().contains("src/Broken.java"));
            ((JTextField) field(dialog, "source")).setText("/different");
            assertEquals(0, table.getRowCount());
            assertFalse(((JScrollPane) field(dialog, "fileDetailsPane")).isVisible());
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testCopyAllAndRevertRestoreTheDestinationPreview() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            JTable table = (JTable) field(dialog, "table");
            table.setRowSelectionInterval(0, 0);
            SimpleDiffRequest request = requiredComparison(dialog.comparison(table));
            Document right = ((DocumentContent) request.getContents().get(1)).getDocument();
            assertEquals("destination B", right.getText());
            table.getModel().setValueAt(Boolean.TRUE, 0, 0);
            assertEquals("original B", right.getText());
            assertEquals(Boolean.TRUE, table.getModel().getValueAt(0, 0));
            Method validation = dialog.getClass().getDeclaredMethod("doValidate"); validation.setAccessible(true);
            assertNull(validation.invoke(dialog));
            table.getModel().setValueAt(Boolean.FALSE, 0, 0);
            assertEquals("destination B", right.getText());
            assertEquals(Boolean.FALSE, table.getModel().getValueAt(0, 0));
            WriteAction.run(() -> right.setText("partial B"));
            assertEquals(Boolean.TRUE, table.getModel().getValueAt(0, 0));
            table.getModel().setValueAt(Boolean.FALSE, 0, 0);
            assertEquals("destination B", right.getText());
            assertTrue(((Map<?, ?>) field(dialog, "stagedJava")).isEmpty());
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testPartialEditsAreStagedShareTheSamePreviewAndAreDiscardedOnCheckoutChange() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            JTable table = (JTable) field(dialog, "table"); table.setRowSelectionInterval(1, 1);
            SimpleDiffRequest request = requiredComparison(dialog.comparison(table));
            DocumentContent right = (DocumentContent) request.getContents().get(1);
            assertTrue(right.getDocument().isWritable());
            ApplicationManager.getApplication().runWriteAction(() -> right.getDocument().setText("destination A\noriginal A"));
            assertEquals("destination A\noriginal A", ((Map<?, ?>) field(dialog, "stagedJava")).get("src/A.java"));
            assertTrue(((Set<?>) field(dialog, "selectedFiles")).contains("src/A.java"));
            table.setRowSelectionInterval(1, 1);
            assertSame(right, requiredComparison(dialog.comparison(table)).getContents().get(1));
            ApplicationManager.getApplication().runWriteAction(() -> right.getDocument().setText("destination A"));
            assertTrue(((Map<?, ?>) field(dialog, "stagedJava")).isEmpty());
            assertFalse(((Set<?>) field(dialog, "selectedFiles")).contains("src/A.java"));
            ApplicationManager.getApplication().runWriteAction(() -> right.getDocument().setText("chosen merge"));
            ((JTextField) field(dialog, "source")).setText("/different-checkout");
            assertFalse(right.getDocument().isWritable());
            assertTrue(((Map<?, ?>) field(dialog, "stagedJava")).isEmpty());
            assertNull(field(dialog, "analysis")); assertFalse(dialog.isOKActionEnabled());
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testEnteringAPathAnalysesAutomaticallyAndWrongPathsRemainAnInlineRecoverableState() throws Exception {
        Path original = Files.createTempDirectory("studio-auto-identity");
        Path destination = Path.of(Objects.requireNonNull(getProject().getBasePath()));
        Path model = destination.resolve("generated/src/main/model/model.json");
        Path factory = destination.resolve("generated/src/main/java/studio/Factory.java");
        Path pom = destination.resolve("pom.xml");
        Files.createDirectories(model.getParent()); Files.createDirectories(factory.getParent());
        Files.writeString(model, "{\"name\":\"Orders\"}");
        Files.writeString(factory, "package studio; class Factory { @javax.annotation.Resource org.customer.Custom custom; }");
        String pomText = "<project><modelVersion>4.0.0</modelVersion><groupId>example</groupId><artifactId>different-artifact</artifactId><version>1</version></project>";
        Files.writeString(pom, pomText);
        Files.createDirectories(original.resolve("src/main/java/org/customer"));
        Files.createDirectories(original.resolve("src/main/resources"));
        Files.writeString(original.resolve("pom.xml"), pomText);
        Files.writeString(original.resolve("src/main/java/org/customer/Custom.java"), "package org.customer; public class Custom {} ");
        Files.writeString(original.resolve("src/main/resources/application.properties"), "module.name=Orders\n");
        ImportSourceModuleDialog dialog = new ImportSourceModuleDialog(getProject());
        try {
            JTextField input = (JTextField) field(dialog, "source");
            input.setText(original.toString()); input.postActionEvent();
            Analysis analysis = (SourceModuleImport.Analysis) field(dialog, "analysis");
            assertNotNull(analysis);
            assertFalse(((JTextArea) field(dialog, "identitySummary")).isVisible());
            assertEquals(Status.MATCH, analysis.identity().status());
            PlatformTestUtil.waitWithEventsDispatching("Local review did not finish", dialog::isOKActionEnabled, 10);
            assertTrue(((Set<?>) field(dialog, "selectedFiles")).isEmpty());
            input.setText(original.resolve("missing").toString()); input.postActionEvent();
            assertNull(field(dialog, "analysis")); assertFalse(dialog.isOKActionEnabled());
            assertTrue(((JTextArea) field(dialog, "identitySummary")).isVisible());
            assertFalse(((JTextArea) field(dialog, "identitySummary")).getText().isBlank());
        } finally {
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
            Files.deleteIfExists(model); Files.deleteIfExists(factory); Files.deleteIfExists(pom);
            FileUtil.delete(original.toFile());
        }
    }

    public void testStagedEditsRetainDestinationLineEndings() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            Analysis original = (SourceModuleImport.Analysis) field(dialog, "analysis");
            Analysis analysis = new SourceModuleImport.Analysis(original.sourceRoot(), original.destinationRoot(), List.of(
                    new SourceModuleImport.FileChoice("src/A.java", "user/A.java", encoded("old source\r\n"),
                            encoded("keep destination\r\n"), false, false, "Existing")), List.of(), List.of(), List.of(), List.of(), "",
                    Map.of(), List.of(), Map.of(), original.identity());
            dialog.acceptAnalysis(analysis, original.sourceRoot());
            JTable table = (JTable) field(dialog, "table"); table.setRowSelectionInterval(0, 0);
            DocumentContent content = (DocumentContent) requiredComparison(dialog.comparison(table)).getContents().get(1);
            ApplicationManager.getApplication().runWriteAction(() -> content.getDocument().setText("keep destination\nselected debug\n"));
            assertEquals("keep destination\r\nselected debug\r\n", ((Map<?, ?>) field(dialog, "stagedJava")).get("src/A.java"));
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testReactorChooserReturnsOnlyTheExplicitlySelectedCandidate() {
        Candidate one = new Candidate("one", "artifact-one", List.of("one"), List.of(), false);
        Candidate two = new Candidate("two", "artifact-two", List.of("two"), List.of(), false);
        Inspection inspection = new Inspection(Path.of("/source"),
                Path.of("/destination"), "Expected", List.of(one, two), List.of("one", "two"), List.of(), List.of());
        assertNull(inspection.automaticCandidate());
        SourceModuleSelectionDialog chooser = new SourceModuleSelectionDialog(getProject(), null, inspection);
        try {
            JComponent candidates = chooser.getPreferredFocusedComponent();
            assertNotNull(candidates);
            ((JComboBox<?>) candidates).setSelectedIndex(1);
            assertEquals("two", chooser.selectedDirectory());
        } finally { chooser.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testIdenticalSupportIsHiddenButCommentsAndSortedComparisonsRemainAvailable() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            Analysis base = (SourceModuleImport.Analysis) field(dialog, "analysis");
            String copy = "user/src/main/java/org/ikasan/studio/component/utils/DeepCopyUtil.java";
            String debug = "user/src/main/java/org/ikasan/studio/component/DebugTransitionComponent.java";
            List<ManagedFile> support = List.of(
                    new SourceModuleImport.ManagedFile("src/A.java", copy, encoded("class A {}"), encoded("class A {}"), SourceModuleImport.SupportStatus.DESTINATION_DIFFERS),
                    new SourceModuleImport.ManagedFile("src/Z.java", debug, encoded("// useful debug note\nclass Z {}"), encoded("class Z {}"), SourceModuleImport.SupportStatus.SUPPLIED));
            dialog.acceptAnalysis(withSupport(base, support), base.sourceRoot());
            JTable table = (JTable) field(dialog, "supportTable");
            JCheckBox show = (JCheckBox) field(dialog, "showIdenticalSupport");
            assertFalse(show.isSelected()); assertEquals(1, table.getRowCount());
            table.getRowSorter().toggleSortOrder(0);
            table.setRowSelectionInterval(0, 0);
            assertDiff(dialog.comparison(table), "// useful debug note\nclass Z {}", "class Z {}");
            show.doClick(); assertEquals(2, table.getRowCount());
            assertEquals(1, table.convertRowIndexToModel(table.getSelectedRow()));
            show.doClick(); assertEquals(1, table.getRowCount());
            assertEquals(1, table.convertRowIndexToModel(table.getSelectedRow()));
            assertDiff(dialog.comparison(table), "// useful debug note\nclass Z {}", "class Z {}");
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testSupportVerificationProblemsAndMissingDestinationsAreNeverHidden() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            Analysis base = (SourceModuleImport.Analysis) field(dialog, "analysis");
            String destination = "user/src/main/java/org/ikasan/studio/component/DebugTransitionComponent.java";
            for (SupportStatus status : List.of(SourceModuleImport.SupportStatus.UNVERIFIED, SourceModuleImport.SupportStatus.DESTINATION_MISSING)) {
                ManagedFile support = new SourceModuleImport.ManagedFile("src/Debug.java", destination, encoded("class Debug {}"),
                        status == SourceModuleImport.SupportStatus.DESTINATION_MISSING ? null : encoded("class Debug {}"), status);
                dialog.acceptAnalysis(withSupport(base, List.of(support)), base.sourceRoot());
                assertEquals(1, ((JTable) field(dialog, "supportTable")).getRowCount());
            }
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testAllIdenticalSupportHasAnEmptyStateAndStagedEditsRemainVisibleUntilReverted() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            Analysis base = (SourceModuleImport.Analysis) field(dialog, "analysis");
            ManagedFile support = new SourceModuleImport.ManagedFile("src/Debug.java", "user/src/main/java/org/ikasan/studio/component/DebugTransitionComponent.java",
                    encoded("class Debug {}"), encoded("class Debug {}"), SourceModuleImport.SupportStatus.SUPPLIED);
            dialog.acceptAnalysis(withSupport(base, List.of(support)), base.sourceRoot());
            JBTable table = (JBTable) field(dialog, "supportTable");
            JCheckBox show = (JCheckBox) field(dialog, "showIdenticalSupport");
            assertEquals(0, table.getRowCount());
            assertEquals(StudioBundle.message("sourceImport.support.allIdentical"), table.getEmptyText().getText());
            assertEquals(2, ((JTabbedPane) field(dialog, "reviewTabs")).getTabCount());
            show.doClick(); assertEquals(1, table.getRowCount());
            table.setRowSelectionInterval(0, 0);
            Document right = ((DocumentContent) requiredComparison(dialog.comparison(table)).getContents().get(1)).getDocument();
            WriteAction.run(() -> right.setText("// copied debug note\nclass Debug {}"));
            show.doClick(); assertEquals(1, table.getRowCount());
            assertEquals(Boolean.TRUE, table.getValueAt(0, 1));
            assertTrue(table.editCellAt(0, 1));
            ((JButton) table.getEditorComponent()).doClick();
            assertEquals(0, table.getRowCount());
            assertFalse(table.isEditing());
            assertTrue(((Set<?>) field(dialog, "selectedFiles")).isEmpty());
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testIdenticalClassesAreHiddenWhileDependenciesAndStagedEditsRemainVisible() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            Analysis base = (SourceModuleImport.Analysis) field(dialog, "analysis");
            Dependency dependency = new Dependency(); dependency.setGroupId("customer"); dependency.setArtifactId("client");
            List<FileChoice> files = List.of(
                    new SourceModuleImport.FileChoice("src/A.java", "user/A.java", encoded("class A {}"), encoded("class A {}"), false, false, ""),
                    new SourceModuleImport.FileChoice("src/B.java", "user/B.java", encoded("// debug\nclass B {}"), encoded("class B {}"), false, false, ""));
            Analysis analysis = new SourceModuleImport.Analysis(base.sourceRoot(), base.destinationRoot(), files, List.of(), List.of(),
                    List.of(new SourceModuleImport.DependencyChoice("customer:client:jar:", dependency, true, "Original declaration")),
                    List.of(), base.originalPom(), base.generatedInputs(), List.of(), base.supportInputs(), base.identity());
            dialog.acceptAnalysis(analysis, base.sourceRoot());
            JBTable table = (JBTable) field(dialog, "table");
            JCheckBox show = (JCheckBox) field(dialog, "showIdenticalFiles");
            assertFalse(show.isSelected()); assertEquals(2, table.getRowCount());
            table.getRowSorter().toggleSortOrder(1);
            int changed = table.convertRowIndexToView(1); table.setRowSelectionInterval(changed, changed);
            assertDiff(dialog.comparison(table), "// debug\nclass B {}", "class B {}");
            show.doClick(); assertEquals(3, table.getRowCount());
            int identical = table.convertRowIndexToView(0); table.setRowSelectionInterval(identical, identical);
            Document right = ((DocumentContent) requiredComparison(dialog.comparison(table)).getContents().get(1)).getDocument();
            WriteAction.run(() -> right.setText("// staged\nclass A {}"));
            show.doClick(); assertEquals(3, table.getRowCount());
            identical = table.convertRowIndexToView(0);
            assertTrue(table.editCellAt(identical, 1)); ((JButton) table.getEditorComponent()).doClick();
            assertEquals(2, table.getRowCount()); assertEquals(-1, table.convertRowIndexToView(0));
            assertFalse(table.isEditing());
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testBeanConfirmationDoesNotCreateAnExtraRowForAnIdenticalClass() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            Analysis base = (SourceModuleImport.Analysis) field(dialog, "analysis");
            FileChoice file = new SourceModuleImport.FileChoice("src/A.java", "user/src/main/java/A.java", encoded("class A {}"), encoded("class A {}"), false, false, "");
            Analysis analysis = new SourceModuleImport.Analysis(base.sourceRoot(), base.destinationRoot(), List.of(file),
                    List.of(new SourceModuleImport.BeanRequirement("aBean", "A", "generated/Factory.java", 1, List.of())),
                    List.of(), List.of(), List.of(), base.originalPom(), base.generatedInputs(), List.of(), base.supportInputs(), base.identity());
            dialog.acceptAnalysis(analysis, base.sourceRoot());
            JTable table = (JTable) field(dialog, "table");
            Method attach = dialog.getClass().getDeclaredMethod("attachActions", List.class);
            attach.setAccessible(true);
            List<ReviewAction> actions = SourceModuleImport.reviewActions(analysis, Set.of(), Set.of());
            assertTrue(actions.stream().anyMatch(action -> action.kind() == SourceModuleImport.ReviewKind.BEAN));
            attach.invoke(dialog, actions);
            assertEquals(0, table.getRowCount());
            ((JCheckBox) field(dialog, "showIdenticalFiles")).doClick();
            assertEquals(1, table.getRowCount());
            table.setRowSelectionInterval(0, 0);
            assertFalse(((JTextArea) field(dialog, "fileDetails")).getText().contains("aBean"));
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    private SourceModuleImport.Analysis withSupport(SourceModuleImport.Analysis base, List<SourceModuleImport.ManagedFile> support) {
        return new SourceModuleImport.Analysis(base.sourceRoot(), base.destinationRoot(), base.files(), base.beans(), base.properties(),
                base.dependencies(), base.notes(), base.originalPom(), base.generatedInputs(), support, base.supportInputs(), base.identity());
    }

    @SuppressWarnings("unchecked")
    public void testSpringRegistrationIsOfferedAfterCopyAndCanBeStagedAndReverted() throws Exception {
        Path destination = Files.createTempDirectory("studio-registration-preview");
        ImportSourceModuleDialog dialog = new ImportSourceModuleDialog(getProject());
        String source = "src/main/java/org/original/Copied.java";
        Analysis analysis = new SourceModuleImport.Analysis(Path.of("/original"), destination,
                List.of(new SourceModuleImport.FileChoice(source, "user/src/main/java/org/original/Copied.java",
                        encoded("package org.original; @org.springframework.stereotype.Component public class Copied {}"),
                        null, true, false, "Referenced component")),
                List.of(new SourceModuleImport.BeanRequirement("copied", "org.original.Copied", "generated/Factory.java", 1, List.of())),
                List.of(), List.of(), List.of(), "", Map.of("generated/Application.java", encoded(
                        "package org.ikasan.studio.boot; @org.springframework.context.annotation.ComponentScan(\"org.ikasan.studio.boot\") class Application {}")),
                List.of(), Map.of(), identity(Path.of("/original"), destination, "Example", "Example"));
        try {
            dialog.acceptAnalysis(analysis, analysis.sourceRoot());
            JPanel panel = (JPanel) field(dialog, "registrationPanel");
            assertFalse(panel.isVisible());
            ((Set<String>) field(dialog, "selectedFiles")).add(source);
            Method refresh = dialog.getClass().getDeclaredMethod("refreshReview"); refresh.setAccessible(true); refresh.invoke(dialog);
            assertEquals(Boolean.TRUE, field(dialog, "springReviewPending"));
            dialog.doOKAction();
            assertFalse(dialog.isDisposed());
            PlatformTestUtil.waitWithEventsDispatching("Spring registration was not offered", panel::isVisible, 10);
            assertEquals(Boolean.FALSE, field(dialog, "springReviewPending"));
            SpringRegistration candidate = (SourceModuleImport.SpringRegistration) field(dialog, "registrationCandidate");
            JButton reviewButton = (JButton) field(dialog, "registrationButton");
            assertNotNull(reviewButton.getClientProperty("ikasan.studio.attentionPulseTimer"));
            assertEquals(List.of("org.original.Copied"), candidate.components());
            assertFalse(Files.exists(destination.resolve(candidate.destination())));
            Field approved = dialog.getClass().getDeclaredField("approvedRegistration"); approved.setAccessible(true); approved.set(dialog, candidate);
            refresh.invoke(dialog);
            JButton button = (JButton) field(dialog, "registrationButton");
            PlatformTestUtil.waitWithEventsDispatching("Staged registration was not shown",
                    () -> button.getText().equals(StudioBundle.message("sourceImport.registration.revert")), 10);
            assertTrue(((List<SourceModuleImport.ReviewAction>) field(dialog, "standaloneIssues")).isEmpty());
            assertNull(button.getClientProperty("ikasan.studio.attentionPulseTimer"));
            button.doClick();
            PlatformTestUtil.waitWithEventsDispatching("Registration revert did not restore the scan decision",
                    () -> fieldValue(dialog, "approvedRegistration") == null
                            && !((List<?>) fieldValue(dialog, "standaloneIssues")).isEmpty(), 10);
            assertNotNull(button.getClientProperty("ikasan.studio.attentionPulseTimer"));
            assertFalse(Files.exists(destination.resolve(candidate.destination())));
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
        assertNull(((JButton) field(dialog, "registrationButton")).getClientProperty("ikasan.studio.attentionPulseTimer"));
    }

    @SuppressWarnings("unchecked") // The reflected fields have these generic types in ImportSourceModuleDialog.
    public void testCopyAllNewStagesOnlyMissingFilesAndPreservesExistingSelectionsAndEdits() throws Exception {
        ImportSourceModuleDialog dialog = new ImportSourceModuleDialog(getProject());
        Path original = Path.of("/original");
        Path destination = Files.createTempDirectory("studio-copy-all-new");
        List<FileChoice> files = List.of(
                new SourceModuleImport.FileChoice("src/Z.java", "user/Z.java", encoded("class Z {}"), null, false, false, ""),
                new SourceModuleImport.FileChoice("src/A.java", "user/A.java", encoded("class A {}"), null, false, false, ""),
                new SourceModuleImport.FileChoice("src/C.java", "user/C.java", encoded("class C {}"), encoded("class C { int existing; }"), false, false, ""),
                new SourceModuleImport.FileChoice("src/new.properties", "user/new.properties", encoded("key=value"), null, false, false, ""));
        Analysis analysis = new SourceModuleImport.Analysis(original, destination, files, List.of(), List.of(), List.of(), List.of(), "",
                Map.of(), List.of(), Map.of(), identity(original, destination, "Example", "Example"));
        try {
            dialog.acceptAnalysis(analysis, original);
            Set<String> selected = (Set<String>) field(dialog, "selectedFiles"); selected.add("src/A.java");
            Map<String,String> edits = (Map<String, String>) field(dialog, "stagedJava"); edits.put("src/A.java", "class A { int reviewed; }");
            Set<String> dependencies = (Set<String>) field(dialog, "selectedDependencies"); dependencies.add("already-selected");
            JTable table = (JTable) field(dialog, "table"); table.getRowSorter().toggleSortOrder(1);
            JButton button = (JButton) field(dialog, "copyAllNewButton"); assertTrue(button.isEnabled()); button.doClick();
            assertEquals(Set.of("src/Z.java", "src/A.java", "src/new.properties"), selected);
            assertEquals("class A { int reviewed; }", edits.get("src/A.java"));
            assertEquals(Set.of("already-selected"), dependencies);
            assertFalse(button.isEnabled());
            assertFalse(Files.exists(destination.resolve("user")));
            // The individual row action can still revert one file, re-enabling the bulk action.
            table.getModel().setValueAt(false, 0, 0);
            assertTrue(button.isEnabled());
            dialog.acceptAnalysis(new SourceModuleImport.Analysis(original, destination, files, List.of(), List.of(), List.of(), List.of(), "",
                    Map.of(), List.of(), Map.of(), identity(original, destination, "Example", "Other")), original);
            assertFalse(button.isEnabled());
            Method bulk = dialog.getClass().getDeclaredMethod("copyAllNewFiles"); bulk.setAccessible(true); bulk.invoke(dialog);
            assertTrue(((Set<?>) field(dialog, "selectedFiles")).isEmpty());
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    private Object fieldValue(Object target, String name) {
        try { return field(target, name); } catch (Exception failure) { throw new RuntimeException(failure); }
    }

    private ImportSourceModuleDialog previewDialog() {
        ImportSourceModuleDialog dialog = new ImportSourceModuleDialog(getProject());
        Analysis analysis = new SourceModuleImport.Analysis(Path.of("/original"), Path.of("/destination"), List.of(
                new SourceModuleImport.FileChoice("src/B.java", "user/B.java", encoded("original B"), encoded("destination B"), false, false, "Review"),
                new SourceModuleImport.FileChoice("src/A.java", "user/A.java", encoded("original A"), encoded("destination A"), false, false, "Review")),
                List.of(), List.of(), List.of(), List.of(), "", Map.of(),
                List.of(new SourceModuleImport.ManagedFile("src/DebugTransitionComponent.java", "user/src/main/java/org/ikasan/studio/component/DebugTransitionComponent.java",
                        encoded("original support"), encoded("destination support"), SourceModuleImport.SupportStatus.ORIGINAL_DIFFERS)), Map.of(),
                identity(Path.of("/original"), Path.of("/destination"), "Example", "Example"));
        dialog.acceptAnalysis(analysis, analysis.sourceRoot());
        return dialog;
    }
    private String encoded(String text) { return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)); }
    private void assertDiff(SimpleDiffRequest request, String original, String destination) {
        assertNotNull(request);
        assertEquals(original, ((DocumentContent) request.getContents().get(0)).getDocument().getText());
        assertEquals(destination, ((DocumentContent) request.getContents().get(1)).getDocument().getText());
        assertFalse(((DocumentContent) request.getContents().get(0)).getDocument().isWritable());
        if (Boolean.TRUE.equals(request.getUserData(DiffUserDataKeys.FORCE_READ_ONLY)))
            assertFalse(((DocumentContent) request.getContents().get(1)).getDocument().isWritable());
    }
    private void doubleClick(JTable table, int column) {
        Rectangle bounds = table.getCellRect(0, column, true);
        MouseEvent event = new MouseEvent(table, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(),
                0, bounds.x + bounds.width / 2, bounds.y + bounds.height / 2, 2, false, MouseEvent.BUTTON1);
        for (MouseListener listener : table.getMouseListeners())
            if (listener.getClass().getEnclosingClass() == ImportSourceModuleDialog.class) listener.mouseClicked(event);
    }

    private Check identity(Path source,
            Path destination, String expected, String actual) {
        Candidate candidate = new Candidate("", "artifact-hint", List.of(""),
                actual.isEmpty() ? List.of() : List.of(new Declaration("application.properties", actual)), false);
        Inspection inspection = new Inspection(source, destination, expected,
                List.of(candidate), List.of(""), List.of(), List.of());
        return new Check(inspection, candidate, List.of());
    }

    public void testMismatchAndUnverifiedCheckoutRequireApprovalBeforeDefaultSelectionAndImport() throws Exception {
        ImportSourceModuleDialog dialog = previewDialog();
        try {
            Analysis original = (SourceModuleImport.Analysis) field(dialog, "analysis");
            for (String actual : List.of("WrongModule", "")) {
                Check check = identity(original.sourceRoot(), original.destinationRoot(), "ExpectedModule", actual);
                Analysis analysis = new SourceModuleImport.Analysis(original.sourceRoot(), original.destinationRoot(), List.of(
                        new SourceModuleImport.FileChoice("src/New.java", "user/New.java", encoded("source"), null, true, false, "New")),
                        List.of(), List.of(), List.of(), List.of(), "", Map.of(), List.of(), Map.of(), check);
                dialog.acceptAnalysis(analysis, original.sourceRoot());
                JCheckBox approval = (JCheckBox) field(dialog, "acceptIdentity");
                JTable table = (JTable) field(dialog, "table");
                assertTrue(approval.isVisible()); assertFalse(approval.isSelected());
                assertFalse(dialog.isOKActionEnabled());
                assertFalse(table.isCellEditable(0, 1)); assertEquals(Boolean.FALSE, table.getValueAt(0, 1));
                Method validate = dialog.getClass().getDeclaredMethod("doValidate"); validate.setAccessible(true);
                assertNotNull(validate.invoke(dialog));
                assertTrue(((JTextArea) field(dialog, "identitySummary")).getText().contains("ExpectedModule"));
                approval.doClick();
                PlatformTestUtil.waitWithEventsDispatching("Local review did not finish", dialog::isOKActionEnabled, 10);
                assertTrue(table.isCellEditable(0, 1));
                assertEquals(Boolean.FALSE, table.getValueAt(0, 1)); assertNull(validate.invoke(dialog));
                approval.doClick();
                assertFalse(dialog.isOKActionEnabled()); assertEquals(Boolean.FALSE, table.getValueAt(0, 1));
            }
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    private SimpleDiffRequest requiredComparison(
            SimpleDiffRequest request) {
        assertNotNull(request);
        return Objects.requireNonNull(request);
    }

    private Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(owner);
    }

}
