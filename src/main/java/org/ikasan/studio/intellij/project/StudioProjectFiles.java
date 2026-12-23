package org.ikasan.studio.intellij.project;

import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.project.ApplicationLayout;
import org.ikasan.studio.core.project.ProjectConfigurationRecovery;
import org.ikasan.studio.core.project.FlowOwnership;
import com.intellij.ide.highlighter.JavaFileType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.command.undo.UndoUtil;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileChooser.*;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.IndexNotReadyException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.*;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.*;
import com.intellij.psi.codeStyle.CodeStyleManager;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import com.intellij.psi.impl.file.PsiDirectoryFactory;
import com.intellij.util.Consumer;
import com.intellij.util.IncorrectOperationException;
import com.intellij.util.concurrency.AppExecutorUtil;
import java.awt.*;
import java.io.*;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map.Entry;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.codehaus.plexus.util.xml.pull.XmlPullParserException;
import org.ikasan.studio.StudioRuntimeException;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.diagnostics.StudioDiagnosticEvent;
import org.ikasan.studio.core.generation.GenerationRequest;
import org.ikasan.studio.core.generator.AiProjectContractGenerator;
import org.ikasan.studio.core.generator.LocalTestEnvironmentTemplate;
import org.ikasan.studio.core.generator.StudioAiSkillTemplates;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.maven.IkasanPomModel;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.model.command.UserClassReference;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.FlowRoute;
import org.ikasan.studio.core.model.ikasan.instance.IkasanComponent;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.persistence.json.ProtectedModelFileWriter;
import org.ikasan.studio.intellij.navigation.NavigationTarget;
import org.ikasan.studio.ui.StudioUIUtils;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.component.canvas.DesignerCanvas;
import org.ikasan.studio.ui.viewmodel.AbstractViewHandlerIntellij;
import org.ikasan.studio.ui.viewmodel.ViewHandlerCache;
import org.jetbrains.idea.maven.project.MavenProjectsManager;

import static org.ikasan.studio.core.metapack.model.ComponentPropertyMeta.APPLICATION_PACKAGE_NAME;
import static org.ikasan.studio.intellij.project.GeneratedProjectSynchronizer.MODULE_PROPERTIES_FILENAME_WITH_EXTENSION;
import org.ikasan.studio.core.project.StudioProjectLayout;

public class StudioProjectFiles {
    private static final Logger LOG = Logger.getInstance("#StudioProjectFiles");
    public static final String GENERATED_CONTENT_ROOT = "/generated";
    public static final String USER_CONTENT_ROOT = "/user";
    public static final String MAIN_JAVA = "main/java";
    public static final String SRC_MAIN_JAVA_CODE = "src/" + MAIN_JAVA;
    public static final String MAIN_RESOURCES = "main/resources";
    public static final String SRC_MAIN_RESOURCES = "src/" + MAIN_RESOURCES;

    public static final String SRC_MAIN = "src/main";
    public static final String JSON_MODEL_SUB_DIR = "model";
    public static final String SRC_MAIN_MODEL = SRC_MAIN + "/" + JSON_MODEL_SUB_DIR;
    public static final String MODEL_JSON = "model.json";
    public static final String POM_XML = "pom.xml";
    public static final String JSON_MODEL_FULL_PATH = SRC_MAIN_MODEL + "/" + MODEL_JSON;

    // Enforce utility nature upon class
    private StudioProjectFiles() {}

    /**
     * Load the content of the major pom
     * @param project the Intellij project instance project.getIName(), we NEVER pass project because the IDE can refresh at any time.
     * @return the studio representation of the POM
     */
    public static IkasanPomModel pomLoadFromVirtualDisk(Project project) {
        IkasanPomModel ikasanPomModel = null;
        Model model;
        UiContext uiContext = project.getService(UiContext.class);
        PsiFile pomPsiFile = pomGetTopLevel(project, project.getName());
        if (pomPsiFile != null) {
            String pomText = ReadAction.nonBlocking(pomPsiFile::getText).expireWith(project.getService(StudioProjectInitialisationService.class)).executeSynchronously();
            try (Reader reader = new StringReader(pomText)) {
                MavenXpp3Reader xpp3Reader = new MavenXpp3Reader();
                model = xpp3Reader.read(reader);
                ikasanPomModel = new IkasanPomModel(model);
                uiContext.setIkasanPomModel(ikasanPomModel);
            } catch (IOException | XmlPullParserException ex) {
                LOG.warn("STUDIO: Unable to load project ikasanPomModel", ex);
            }
        }
        return ikasanPomModel;
    }

    /**
     * Get the PsiFile that refers to the model.json for this project
     * @param project is the Intellij project instance
     * @return a PsiFile reference to the model.json
     */
    public static PsiFile getModelJsonPsiFile(final Project project) {
        AtomicReference<PsiFile> jsonModel = new AtomicReference<>();
        VirtualFile selectedContentRoot = getSpecificContentRootFromCache(project);
        if (selectedContentRoot != null) {
            VirtualFile virtualModelJson = selectedContentRoot.findFileByRelativePath(JSON_MODEL_FULL_PATH);
            if (virtualModelJson != null) {
                ApplicationManager.getApplication().runReadAction(() -> jsonModel.set(PsiManager.getInstance(project).findFile(virtualModelJson)));
            } else {
                LOG.warn("STUDIO: Could not get virtual model.json from path " + JSON_MODEL_FULL_PATH);
            }
            if (jsonModel.get() == null) {
                LOG.warn("STUDIO: Could not get psi file from path " + JSON_MODEL_FULL_PATH);
            }
        }
        return jsonModel.get();
    }

    /**
     * Recreate the in-memory Module from the persisted model.json.
     * WARNING: You MUST not call this from Event Dispatcher Thread, instead call from background e.g.
     *         ApplicationManager.getApplication().executeOnPooledThread(() -> {
     *             synchGenerateModelInstanceFromJSON(project);
     *             ... any other actions relying on above action completion
     *         });
     * @param project is the Intellij project instance
     */
    public static void synchGenerateModelInstanceFromJSON(Project project) {
        PsiFile jsonModelPsiFile = StudioProjectFiles.getModelJsonPsiFile(project);
        if (jsonModelPsiFile != null) {
            UiContext uiContext = project.getService(UiContext.class);
            String json = ApplicationManager.getApplication().runReadAction((Computable<String>) jsonModelPsiFile::getText);
            Module newModule;
            try {
                newModule = ComponentIO.validatePersistedModuleJson(json, JSON_MODEL_FULL_PATH, true);
            } catch (StudioBuildException se) {
                String reason = "model.json could not be loaded safely: " + se.getMessage();
                LOG.warn(StudioDiagnosticEvent.format(StudioDiagnosticEvent.Event.CONFIGURATION_INVALID, se, null, null, null));
                uiContext.blockModelPersistence(reason);
                StudioUIUtils.displayIdeaErrorMessage(project, reason +
                        " The file has been preserved and all model saves are disabled. Correct or restore it, then click Reload from Disk.");
                if (uiContext.getIkasanModule() == null) {
                    uiContext.setIkasanModule(Module.getDumbModuleVersion());
                }
                return;
            }
            uiContext.allowModelPersistence();

            // When the project is initialised, capture the package option and set in cache for later use in module initilisation.
            String applicationPackageName = StudioProjectFiles.getJsonAttribute(json, APPLICATION_PACKAGE_NAME);
            if (applicationPackageName != null) {
                uiContext.getOptions().setPackageName(applicationPackageName);
            }
            uiContext.setIkasanModule(newModule);
        } else {
            LOG.info("STUDIO: Could not read the " + JSON_MODEL_FULL_PATH + ", this is probably a new project");
        }
    }

    /**
     * Add the new dependencies IF they are not already in the pom
     * @param project is the Intellij project instance
     * @param newDependencies to be added, a map of Dependency.getManagementKey() -> Dependency
     * @param metaVersion of the module (e.g. "V3.3.9", "V4.1.6"), used to pick the matching JDK level
     */
    public static void checkForDependencyChangesAndSaveIfChanged(Project project, Set<Dependency> newDependencies, String metaVersion) {
        IkasanPomModel ikasanPomModel;
        if (newDependencies != null) {
            ikasanPomModel = pomLoadFromVirtualDisk(project); // Have to load each time because might have been independently updated.

            if (ikasanPomModel != null) {
                for (Dependency newDependency : newDependencies) {
                    Dependency generatedDependency = newDependency.clone();
                    if ("org.ikasan".equals(generatedDependency.getGroupId())) {
                        generatedDependency.setVersion(null);
                    }
                    ikasanPomModel.checkIfDependancyAlreadyExists(generatedDependency);
                }
                applyMetaPackBuildContract(ikasanPomModel, metaVersion);
                if (ikasanPomModel.isDirty()) {
                    createPomFile(project, "", "", ikasanPomModel.getModelAsString());
                    if (!GenerationTransactionManager.isActive()) {
                        MavenProjectsManager mavenProjectsManager = MavenProjectsManager.getInstance(project);
                        if (mavenProjectsManager != null) {
                            mavenProjectsManager.forceUpdateAllProjectsOrFindAllAvailablePomFiles();
                        }
                    }
                }
            } else {
                LOG.warn("STUDIO: WARN: checkForDependencyChangesAndSaveIfChanged invoked but ikasanPomModel was null project [" + project +"] newDependencies [" + newDependencies + "]");
            }
        }
    }

    /**
     * Add in the standard properties for the ikasanPomModel, based on project level config e.g. JDK
     * @param pom is the root level ikasanPomModel to be updated
     * @param metaVersion of the module, used to pick the matching JDK level
     */
    private static void applyMetaPackBuildContract(IkasanPomModel pom, String metaVersion) {
        try {
            MetaPackManifest manifest = ComponentLibrary.getMetaPackManifest(metaVersion);
            pom.applyBuildContract(manifest);
        } catch (StudioBuildException e) {
            throw new StudioRuntimeException("Cannot update pom.xml because meta-pack " + metaVersion
                    + " failed its build contract", e);
        }
    }

    /**
     * Attempt to get the top level pom for the project
     * @param project is the Intellij project instance
     * @return A PsiFile handle to the pom or null
     */
    public static PsiFile pomGetTopLevel(Project project, String containingDirectory) {
        VirtualFile virtualProjectRoot = getProjectBaseDir(project);
        if (virtualProjectRoot == null) {
            Thread thread = Thread.currentThread();
            LOG.warn("STUDIO: Serious: createSourceFile cant find basePath for project " + project + " trace:" + Arrays.toString(thread.getStackTrace()));
        } else {
            VirtualFile virtualFile = VirtualFileManager.getInstance().findFileByUrl("file://" + virtualProjectRoot.getPath() + "/" + StudioProjectLayout.resolveApplicationFile(POM_XML, common(virtualProjectRoot)));
            if (virtualFile != null) {
                PsiFile returnFile = null;
                try {
                    returnFile = ReadAction.nonBlocking(() -> PsiManager.getInstance(project).findFile(virtualFile))
                            .expireWith(project.getService(StudioProjectInitialisationService.class)).executeSynchronously();
                } catch (ProcessCanceledException cancelled) {
                    throw cancelled;
                } catch (Exception ee) {
                    // Cancellation is control flow; only report unexpected lookup failures.
                    LOG.warn("STUDIO: WARN: The read action of pomGetTopLevel for params " +
                    " project [" + project + "] containingDirectory [" + containingDirectory + "] " +
                    " threw an exception, message " + ee.getMessage() + " Trace [" + Arrays.asList(ee.getStackTrace()));
                }
                return returnFile;
            }
        }
        LOG.warn("STUDIO: WARNING: Could not find any " + POM_XML + " " + project.getName() + " project root " + (virtualProjectRoot == null ? "null" : virtualProjectRoot.getPath()));
        return null;
    }

    /**
     * Create and save a java source file
     * @param project is the Intellij project instance
     * @param contentRoot for the file, typically generated or user
     * @param subDir under the sourceRoodDir, this can be dot delimited a.b.c
     * @param content of the file that is to be created / updated
     */
    public static void createPomFile(final Project project, final String contentRoot, final String subDir, final String content) {
        if (project == null || content == null) {
            LOG.warn("STUDIO: SERIOUS: Invalid calll to createJavaSourceFile project [" + project + "] contentRoot [" + contentRoot +
                    "] subDir [" + subDir + "]");
        }
        String relativeFilePath =
                (!isBlank(contentRoot) ? contentRoot : "") +
                        (!isBlank(subDir) ? "/" + subDir : "") +
                        "/" + POM_XML;

        createFileWithDirectories(project,
                relativeFilePath,
                content,
                null);
    }

    public static void afterGenerationCommit(Runnable action) {
        GenerationTransactionManager.afterCommit(action);
    }

    public static void authoriseUserJavaReplacement(String packageName, String className) {
        String relativePath = USER_CONTENT_ROOT.substring(1) + "/" + SRC_MAIN_JAVA_CODE + "/"
                + packageName.replace(".", "/") + "/" + className + ".java";
        GenerationTransactionManager.authoriseUserReplacement(relativePath);
    }

    /**
     * Create and save a java source file
     * @param project is the Intellij project instance
     * @param contentRoot for the file, typically generated or user
     * @param sourceRootDir for this file  e.g. src/main, src/test
     * @param subDir under the sourceRoodDir, this can be dot delimited a.b.c
     * @param clazzName for the java file
     * @param content of the file that is to be created / updated
     * @param componentViewHandler to sue for this component
     */
    public static void createJavaSourceFile(final Project project, final String contentRoot, final String sourceRootDir, final String subDir,
                                            final  String clazzName, final String content, AbstractViewHandlerIntellij componentViewHandler) {
        if (project == null || content == null || sourceRootDir == null || subDir == null || clazzName == null) {
            LOG.warn("STUDIO: SERIOUS: Invalid calll to createJavaSourceFile project [" + project + "] contentRoot [" + contentRoot +
                    "] sourceRootDir [" + sourceRootDir + "] subDir [" + subDir + "] clazzName [" + clazzName + "]");
        }
        String relativeFilePath =
                (!isBlank(contentRoot) ? contentRoot : "") +
                (!isBlank(sourceRootDir) ? "/" + sourceRootDir : "")  +
                (!isBlank(subDir) ? "/" + subDir.replace(".", "/") : "") +
                "/" + clazzName+".java";
        createFileWithDirectories(project,
                relativeFilePath,
                content,
                componentViewHandler);
    }

    /**
     * Conveniance method to create a model.json for the supplied content. The location of the
     * model.json is standard so does not need to be supplied
     * @param project is the Intellij project instance
     * @param content of the file that is to be created / updated
     */
    public static void createPropertiesFile(final Project project, String content) {
        ApplicationLayout application = layout(project);
        if (application != null) content = application.properties(content);
        LOG.info("STUDIO: INFO: Saving properties, project [" + project + "] content size " + content.length() + " bytes");

        createFileWithDirectories(project,
                GENERATED_CONTENT_ROOT + "/" + SRC_MAIN_RESOURCES + "/" + MODULE_PROPERTIES_FILENAME_WITH_EXTENSION,
                content, null);
    }

    /**
     * Conveniance method to create a model.json for the supplied content. The location of the
     * model.json is standard so does not need to be supplied
     * @param project is the Intellij project instance
     * @param content of the file that is to be created / updated
     */
    public static void createJsonModelFile(final Project project, final String content) {
        LOG.info("STUDIO: INFO: Saving Json Model, project [" + project + "] content size " + content.length() + " bytes");

        createFileWithDirectories(project,
                GENERATED_CONTENT_ROOT + "/" + SRC_MAIN + "/" + JSON_MODEL_SUB_DIR + "/" + MODEL_JSON,
                content, null);
    }

    /** Persists the source-of-truth model through validation, rotating backups and atomic replacement. */
    public static void replaceJsonModelFileSafely(final Project project, final String content) {
        VirtualFile baseDir = getProjectBaseDir(project);
        if (baseDir == null) {
            throw new StudioRuntimeException("Project base directory is unavailable. The existing model.json has not been changed.");
        }

        Path target = baseDir.toNioPath().resolve(GENERATED_CONTENT_ROOT.substring(1))
                .resolve(SRC_MAIN).resolve(JSON_MODEL_SUB_DIR).resolve(MODEL_JSON);
        VirtualFile existing = LocalFileSystem.getInstance().findFileByNioFile(target);
        if (existing != null) {
            Document document = FileDocumentManager.getInstance().getDocument(existing);
            if (document != null) {
                FileDocumentManager.getInstance().saveDocument(document);
            }
        }

        try {
            // allowEmptyBootstrap=true: this validator also gates the *existing* on-disk file (and backups -
            // see getValidModelBackupIndexes/restoreModelBackup below) before ProtectedModelFileWriter is
            // willing to touch it, not just the new candidate. A freshly scaffolded project (e.g. from an
            // archetype) can legitimately still be in the not-yet-configured bootstrap shape the first time a
            // save happens here - that's not corruption, so it must not block the save. The candidate itself
            // stays effectively strict regardless: ModelTemplate.create()/toValidatedModuleJson() already
            // validates it with allowEmptyBootstrap=false before it ever reaches this method.
            ProtectedModelFileWriter.write(target, content,
                    json -> ComponentIO.validatePersistedModuleJson(json, target.toString(), true));
            LocalFileSystem.getInstance().refreshAndFindFileByNioFile(target);
            LOG.info("STUDIO: Safely saved Json Model with rotating backups, project [" + project +
                    "] content size " + content.length() + " bytes");
        } catch (IOException e) {
            throw new StudioRuntimeException(e.getMessage() + ". The existing model.json has not been changed.", e);
        }
    }

    public static List<Integer> getValidModelBackupIndexes(Project project) {
        Path target = getModelJsonPath(project);
        if (target == null) return List.of();
        // allowEmptyBootstrap=true, consistent with replaceJsonModelFileSafely above: a rotated backup can
        // legitimately be a not-yet-configured bootstrap snapshot rather than corrupted data.
        return ProtectedModelFileWriter.validBackupIndexes(target,
                json -> ComponentIO.validatePersistedModuleJson(json, target.toString(), true));
    }

    public static Path restoreModelBackup(Project project, int index) {
        Path target = getModelJsonPath(project);
        if (target == null) {
            throw new StudioRuntimeException("Project base directory is unavailable; no recovery file was changed.");
        }
        VirtualFile existing = LocalFileSystem.getInstance().findFileByNioFile(target);
        Document openDocument = existing == null ? null : FileDocumentManager.getInstance().getDocument(existing);
        if (openDocument != null) {
            ApplicationManager.getApplication().invokeAndWait(() ->
                    ApplicationManager.getApplication().runWriteAction(() ->
                            FileDocumentManager.getInstance().saveDocument(openDocument)));
        }
        try {
            Path rejected = ProtectedModelFileWriter.restoreBackup(target, index,
                    json -> ComponentIO.validatePersistedModuleJson(json, target.toString(), true));
            LocalFileSystem.getInstance().refreshAndFindFileByNioFile(target);
            if (openDocument != null) {
                ApplicationManager.getApplication().invokeAndWait(() ->
                        ApplicationManager.getApplication().runWriteAction(() ->
                                FileDocumentManager.getInstance().reloadFromDisk(openDocument)));
            }
            return rejected;
        } catch (IOException e) {
            throw new StudioRuntimeException("The backup could not be restored: " + e.getMessage(), e);
        }
    }

    public static Path getModelJsonPath(Project project) {
        VirtualFile baseDir = getProjectBaseDir(project);
        return baseDir == null ? null : baseDir.toNioPath().resolve(GENERATED_CONTENT_ROOT.substring(1))
                .resolve(SRC_MAIN).resolve(JSON_MODEL_SUB_DIR).resolve(MODEL_JSON);
    }

    public static void refreshCodeFromModelAndCauseRedraw(Project project) {
        // @TODO MODEL
        refreshCodeFromModel(project);
        causeRedraw(project);
    }

    public static void refreshCodeFromModel(Project project) {
        refreshCodeFromModel(project, GenerationRequest.full());
    }

    public static CompletableFuture<Void> refreshCodeFromModel(Project project, GenerationRequest generationRequest) {
        return refreshCodeFromModel(project, generationRequest, true);
    }

    public static CompletableFuture<Void> refreshCodeFromModel(Project project, GenerationRequest generationRequest,
                                                               boolean reloadMavenAfterGeneration) {
        GeneratedProjectSynchronizer pipsiIkasanModel = project.getService(UiContext.class).getPipsiIkasanModel();
        pipsiIkasanModel.saveModelJsonToDisk();
        return reloadMavenAfterGeneration
                ? pipsiIkasanModel.asynchGenerateSourceFromModelJsonInstanceAndSaveToDisk(generationRequest)
                : pipsiIkasanModel.asynchGenerateSourceFromModelJsonInstanceAndSaveToDisk(generationRequest, false);
    }

    public static void refreshCodeFromModelAndCauseRedraw(Project project, GenerationRequest generationRequest) {
        refreshCodeFromModel(project, generationRequest);
        causeRedraw(project);
    }

    public static void causeRedraw(Project project) {
        Runnable redraw = () -> {
            if (project.isDisposed()) return;
            DesignerCanvas canvas = project.getService(UiContext.class).getDesignerCanvas();
            if (canvas == null || canvas.isDisposed()) return;
            canvas.setInitialiseAllDimensions(true);
            canvas.repaint();
        };
        if (ApplicationManager.getApplication().isDispatchThread()) {
            redraw.run();
        } else {
            ApplicationManager.getApplication().invokeLater(redraw);
        }
    }

    private static final Key<FlowOwnership> OWNERSHIP = Key.create("ikasan.flow.ownership");
    private static final Key<ApplicationLayout> LAYOUT = Key.create("ikasan.application.layout");

    /** Called during background initialisation, before showing the project editor. */
    public static void loadLayout(Project project, Path workspace) throws IOException {
        ApplicationLayout layout = ApplicationLayout.readIfPresent(workspace);
        FlowOwnership owners = FlowOwnership.read(workspace, layout);
        project.putUserData(LAYOUT, layout);
        project.putUserData(OWNERSHIP, owners);
    }

    /** Project-scoped snapshot loaded with the model. Safe during painting and drag feedback. */
    public static FlowOwnership.Original originalBuilder(Project project, IkasanComponent element) {
        FlowOwnership owners = project == null ? null : project.getUserData(OWNERSHIP);
        if (owners == null || owners.original().isEmpty()) return null;
        Flow flow = element instanceof Flow owner ? owner
                : element instanceof FlowRoute route ? route.getFlow()
                : element instanceof FlowElement component ? component.getContainingFlow() : null;
        String name = flow == null ? null : flow.getIdentity();
        return name == null ? null : owners.original().get(name);
    }

    public static boolean isJavaManaged(Project project, IkasanComponent element) {
        return originalBuilder(project, element) != null;
    }

    static void validateOwnership(Project project, Module module) {
        FlowOwnership owners = project.getUserData(OWNERSHIP);
        if (owners == null) return;
        try {
            owners.validate(module);
        } catch (IOException invalid) {
            throw new StudioRuntimeException(invalid.getMessage(), invalid);
        }
    }

    public static ApplicationLayout layout(Project project) {
        return project.getUserData(LAYOUT);
    }

    static void recreateConfiguration(Path workspace, ApplicationLayout reviewed) throws IOException {
        Path file = ProjectConfigurationRecovery.create(workspace, reviewed);
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file);
    }

    public static boolean common(VirtualFile base) {
        return base != null && (base.findChild(StudioProjectLayout.COMMON) != null
                || base.findFileByRelativePath(StudioProjectLayout.LEGACY_COMMON) != null);
    }

    public static String developerProperties(Project project) {
        ApplicationLayout layout = layout(project);
        return layout == null ? EnvironmentProperties.USER_CONFIGURATION : layout.defaults();
    }

    public static VirtualFile getProjectBaseDir(Project project) {
        VirtualFile workspace = getWorkspaceBaseDir(project);
        if (workspace == null || common(workspace)) return workspace;
        if (workspace.findFileByRelativePath("generated/pom.xml") != null
                && workspace.findFileByRelativePath("user/pom.xml") != null) return workspace;
        VirtualFile jar = workspace.findChild("jar");
        return jar != null && (jar.findChild(".ikasan-studio-application") != null
                || (jar.findFileByRelativePath("generated/pom.xml") != null
                && jar.findFileByRelativePath("user/pom.xml") != null)) ? jar : workspace;
    }

    public static String getApplicationBasePath(Project project) {
        String basePath = project.getBasePath();
        if (basePath == null || basePath.isBlank()) return basePath;
        VirtualFile application = getProjectBaseDir(project);
        return application == null ? basePath : application.getPath();
    }

    /** The directory opened in IntelliJ, including bin/ and distribution/ in new projects. */
    public static VirtualFile getWorkspaceBaseDir(Project project) {
        String basePath = project.getBasePath();
        // The VFS is unavailable before the IDE application starts (including standalone
        // service tests). Callers that only need a filesystem path use the base-path fallback.
        if (basePath == null || ApplicationManager.getApplication() == null) return null;
        return LocalFileSystem.getInstance().findFileByPath(basePath);
    }

    /**
     * Shows IntelliJ's native "Save As" file dialog and returns the chosen destination as a plain {@code File},
     * never exposing {@code VirtualFileWrapper} to the caller (see
     * ArchUnitBoundaryTest#platformHeavyApisRemainBehindKnownAdapters).
     * @param title of the save dialog
     * @param description shown in the save dialog
     * @param extensions offered/enforced by the dialog, e.g. {"png", "jpg"}
     * @param suggestedFileName pre-filled into the dialog
     * @return the chosen file, or null if the user cancelled
     */
    public static File chooseSaveFile(Project project, String title, String description, String[] extensions, String suggestedFileName) {
        FileSaverDescriptor fileSaverDescriptor = new FileSaverDescriptor(title, description, extensions);
        FileSaverDialog dialog = FileChooserFactory.getInstance().createSaveFileDialog(fileSaverDescriptor, project);
        String basePath = project.getBasePath();
        VirtualFileWrapper virtualFileWrapper = dialog.save(basePath != null ? Path.of(basePath) : null, suggestedFileName);
        return virtualFileWrapper != null ? virtualFileWrapper.getFile() : null;
    }

    /**
     * Creates a file and all necessary directories in the IntelliJ VFS.
     *
     * @param project is the Intellij project instance
     * @param relativePath The relative path (including the file name) from the project's base directory.
     * @param fileContent The content to write into the file (optional).
     */
    public static void createFileWithDirectories(final Project project, final String relativePath,
                                                 final String fileContent, final AbstractViewHandlerIntellij componentViewHandler) {
        if (GenerationTransactionManager.stage(relativePath, fileContent, componentViewHandler)) {
            return;
        }
        String path = relativePath.startsWith("/") ? relativePath.substring(1) : relativePath;
        createFileAtBase(project, StudioProjectLayout.resolveApplicationFile(path, common(getProjectBaseDir(project))),
                fileContent, componentViewHandler, false);
    }

    static void createWorkspaceFile(Project project, String relativePath, String fileContent,
                                    AbstractViewHandlerIntellij componentViewHandler) {
        createFileAtBase(project, relativePath, fileContent, componentViewHandler, true);
    }

    private static void createFileAtBase(Project project, String relativePath, String fileContent,
                                         AbstractViewHandlerIntellij componentViewHandler, boolean workspace) {
        // Separate the path and file name
        int lastSeparatorIndex = relativePath.lastIndexOf('/');
        String directoryPath = lastSeparatorIndex == -1 ? "" : relativePath.substring(0, lastSeparatorIndex);
        String fileName = relativePath.substring(lastSeparatorIndex + 1);

        LOG.info("STUDIO: INFO: createFileWithDirectories " +
                "relativePath [" + relativePath + "]" +
                "] directoryPath [" + directoryPath + "]" +
                "] fileName [" + fileName + "]"
        );

        WriteCommandAction.runWriteCommandAction(project, () -> {
            try {
                // Get the base directory of the project
                VirtualFile baseDir = workspace ? getWorkspaceBaseDir(project) : getProjectBaseDir(project);
                if (baseDir == null) {
                    throw new IllegalStateException("Project base directory is null");
                }
                // Create or locate the directories
                VirtualFile targetDir = createDirectories(baseDir, directoryPath);

                // Handle the file
                if (targetDir != null) {
                    VirtualFile file = targetDir.findChild(fileName);
                    if (file == null) {
                        // File does not exist; create it
                        file = targetDir.createChildData(StudioProjectFiles.class, fileName);
                        file.setCharset(StandardCharsets.UTF_8);
                    }
                    writeContentAndFormat(project, file, fileContent, componentViewHandler);
                }
            } catch (IOException e) {
                LOG.warn(StudioDiagnosticEvent.format(StudioDiagnosticEvent.Event.FILE_WRITE_FAILED, e, null, null, null));
                throw new StudioRuntimeException("Failed to create file or directories", e);
            }
        });
    }

    /** Seed create-only guidance off the EDT, independently of the generated-code transaction. */
    public static CompletableFuture<Void> createStartupGuidanceIfMissing(Project project) {
        String basePath = project.getBasePath();
        if (basePath == null || project.isDisposed()) return CompletableFuture.completedFuture(null);
        return CompletableFuture.runAsync(() -> {
            if (project.isDisposed()) return;
            // Plain developer-owned Markdown needs no PSI formatting. NIO avoids cold VFS traversal
            // on the EDT; CREATE_NEW also prevents a concurrent editor/agent's file being overwritten.
            if (ApplicationManager.getApplication().isDispatchThread()) {
                throw new IllegalStateException("Startup guidance must be written off the EDT");
            }
            try {
                Map<String, String> files = new LinkedHashMap<>();
                files.put(LocalTestEnvironmentTemplate.FILE_NAME,
                        LocalTestEnvironmentTemplate.content());
                files.put("AGENTS.md", AiProjectContractGenerator.agentsGuide(StudioProjectLayout.isNested(Path.of(basePath))));
                files.putAll(StudioAiSkillTemplates.files(StudioProjectLayout.isNested(Path.of(basePath))));
                if (StudioProjectLayout.common(Path.of(basePath))) files.replaceAll((path, text) -> StudioProjectLayout.guidance(text));
                files.putAll(AiProjectContractGenerator.bootstrapFiles());
                Path root = Path.of(basePath);
                for (Entry<String,String> entry : files.entrySet()) {
                    if (project.isDisposed()) return;
                    Path target = root.resolve(entry.getKey());
                    if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) continue;
                    Path targetParent = target.getParent();
                    if (targetParent == null) {
                        throw new IOException("Startup guidance target has no parent directory: " + target);
                    }
                    boolean linkedParent = false;
                    for (Path parent = targetParent; parent != null && !parent.equals(root); parent = parent.getParent()) {
                        if (Files.isSymbolicLink(parent)) { linkedParent = true; break; }
                    }
                    if (linkedParent) continue; // Never seed guidance outside the workspace.
                    Files.createDirectories(targetParent);
                    try {
                        Files.writeString(target, entry.getValue(), StandardCharsets.UTF_8,
                                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                    } catch (FileAlreadyExistsException existing) {
                        // Preserve developer content, including files with unsaved editor changes.
                    }
                }
                if (!project.isDisposed()) LocalFileSystem.getInstance()
                        .refreshIoFiles(List.of(root.toFile()), true, true, null);
            } catch (IOException | RuntimeException failure) {
                LOG.warn("STUDIO: Could not create project AI guidance; generation will retry", failure);
                throw new CompletionException(failure);
            }
        }, AppExecutorUtil.getAppExecutorService());
    }

    /** Creates a project file only when it does not already exist, preserving developer-owned guidance. */
    public static void createFileWithDirectoriesIfMissing(final Project project, final String relativePath,
                                                           final String fileContent) {
        VirtualFile baseDir = getProjectBaseDir(project);
        String normalised = relativePath.startsWith("/") ? relativePath.substring(1) : relativePath;
        if (baseDir != null && baseDir.findFileByRelativePath(normalised) == null) {
            createFileWithDirectories(project, relativePath, fileContent, null);
        }
    }

    private record GeneratedContentFingerprint(String rendered, String persisted) { }
    private static final Key<GeneratedContentFingerprint> GENERATED_CONTENT =
            Key.create("ikasan.studio.generatedContent");

    private static String contentHash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    /**
     * Reads raw bytes without IntelliJ charset/BOM detection. Hashing and Base64 callers preserve the bytes;
     * text callers explicitly decode UTF-8. Model validation handles a leading BOM in decoded or pasted JSON.
     * File chooser reads run off the EDT and retain VirtualFile support for remote environments.
     */
    private static byte[] readBytes(VirtualFile file) throws IOException {
        try (InputStream in = file.getInputStream()) {
            return in.readAllBytes();
        }
    }

    /** Formatting changes generated text. Compare both the last template and current disk content before reusing it. */
    static boolean canReuseGeneratedContent(VirtualFile file, String rendered, byte[] persisted) {
        GeneratedContentFingerprint previous = file.getUserData(GENERATED_CONTENT);
        Document document = FileDocumentManager.getInstance().getCachedDocument(file);
        return previous != null && (document == null || !FileDocumentManager.getInstance().isDocumentUnsaved(document))
                && previous.rendered().equals(contentHash(rendered.getBytes(StandardCharsets.UTF_8)))
                && previous.persisted().equals(contentHash(persisted));
    }

    private static void writeContentAndFormat(Project project, VirtualFile file, String fileContent,
                                              final AbstractViewHandlerIntellij componentViewHandler) {
        try {
            if (fileContent != null) {
                FileDocumentManager documentManager = FileDocumentManager.getInstance();
                Document document = documentManager.getCachedDocument(file);
                // Resolve attributes from our previous save before making this document dirty again.
                if (document != null && !documentManager.isDocumentUnsaved(document)) file.refresh(false, false);
                byte[] persistedContent = readBytes(file);
                String existingContent = document != null
                        ? document.getText()
                        : new String(persistedContent, StandardCharsets.UTF_8);

                String documentContent = StringUtil.convertLineSeparators(fileContent);
                if ((document != null ? documentContent : fileContent).equals(existingContent)
                        || canReuseGeneratedContent(file, fileContent, persistedContent)) {
                    // Avoid manufacturing PSI/document changes for artifacts whose rendered output did
                    // not change. Besides saving indexing and formatting work, this keeps generated-file
                    // noise out of IntelliJ's undo infrastructure.
                    if (componentViewHandler != null) {
                        PsiFile existingPsiFile = PsiManager.getInstance(project).findFile(file);
                        if (existingPsiFile != null) {
                            setCodeNavigationTargetAsync(componentViewHandler, existingPsiFile);
                        }
                    }
                    return;
                }

                if (document != null) {
                    // File is open in the editor; update the document
                    // IntelliJ documents require LF; the VFS retains the on-disk separator convention.
                    if (fileContent.contains("\r\n")) file.setDetectedLineSeparator("\r\n");
                    runGeneratedDocumentWriteCommand(project, document, () -> document.setText(documentContent));

                    // Commit the document to sync it with the PSI, otherwise format below will error
                    PsiDocumentManager.getInstance(project).commitDocument(document);

                    // Save the document to persist changes to the VirtualFile
                    documentManager.saveDocument(document);
                } else {
                    // File is not open in the editor; update the VirtualFile directly. Java sources are
                    // formatted first via an in-memory PSI file - formatting the real file here would require
                    // creating its document/PSI through the workspace file index, which is a prohibited slow
                    // operation on the EDT (SlowOperations).
                    String vfsContent = fileContent;
                    if (file.getName().endsWith(".java")) {
                        String formatted = formatGeneratedJavaText(project, file.getName(), documentContent);
                        vfsContent = fileContent.contains("\r\n")
                                ? StringUtil.convertLineSeparators(formatted, "\r\n")
                                : formatted;
                    }
                    String contentToWrite = vfsContent;
                    WriteAction.run(() -> {
                        file.setBinaryContent(contentToWrite.getBytes(StandardCharsets.UTF_8));
                        file.refresh(false, false); // Refresh the file after modification
                    });
                }

                GeneratedContentFingerprint fingerprint = new GeneratedContentFingerprint(
                        contentHash(fileContent.getBytes(StandardCharsets.UTF_8)), contentHash(readBytes(file)));
                file.putUserData(GENERATED_CONTENT, fingerprint);
                // Resolve current PSI in the background, rather than retaining a file across indexing.
                // finishOnUiThread delivers the result without an intervening write action; expire obsolete
                // generations as well so a queued format never modifies a newer generated document.
                ReadAction.nonBlocking(() -> {
                    if (!file.isValid()) return null;
                    PsiFile current = PsiManager.getInstance(project).findFile(file);
                    return current != null && current.isValid() && current.isWritable() ? current : null;
                }).inSmartMode(project)
                        .expireWith(project.getService(StudioProjectInitialisationService.class))
                        .expireWhen(() -> file.getUserData(GENERATED_CONTENT) != fingerprint)
                        .finishOnUiThread(ModalityState.nonModal(), psiFile -> {
                            if (project.isDisposed() || !file.isValid() || psiFile == null
                                    || file.getUserData(GENERATED_CONTENT) != fingerprint) return;
                            try {
                                if (file.getName().endsWith(".java") && document != null) {
                                    formatGeneratedJavaFile(project, psiFile, document, documentManager);
                                }
                                updateGeneratedContentFingerprint(project, file, fingerprint);
                                if (componentViewHandler != null) {
                                    setCodeNavigationTargetAsync(componentViewHandler, psiFile);
                                }
                            } catch (ProcessCanceledException cancelled) {
                                throw cancelled;
                            } catch (RuntimeException failure) {
                                file.putUserData(GENERATED_CONTENT, null);
                                LOG.warn("STUDIO: Could not format generated file " + file.getPath(), failure);
                                StudioUIUtils.displayIdeaWarnMessage(project,
                                        "Could not finish formatting generated file " + file.getName() + ". " + failure.getMessage());
                            }
                        }).submit(AppExecutorUtil.getAppExecutorService());

            }
        } catch (IOException e) {
            LOG.warn(StudioDiagnosticEvent.format(StudioDiagnosticEvent.Event.FILE_WRITE_FAILED, e, null, null, null));
            throw new StudioRuntimeException("Failed to write or format the file", e);
        }
    }

    /**
     * Formats generated Java in-place using a document that is already cached (the file is open in an editor), so
     * no PSI/document creation through the workspace file index is needed and this is safe on the EDT.
     */
    private static void formatGeneratedJavaFile(Project project, PsiFile psiFile, Document document,
                                                FileDocumentManager documentManager) {
        runGeneratedDocumentWriteCommand(project, document, () -> {
            JavaCodeStyleManager.getInstance(project).shortenClassReferences(psiFile);
            CodeStyleManager.getInstance(project).reformat(psiFile);
        });
        // shortenClassReferences()/reformat() above mutate the in-memory Document (e.g. rewriting
        // fully-qualified names to short names + import statements), but that mutation was never itself
        // persisted - only the earlier raw setText()/saveDocument() was. Without this, the VirtualFile on disk
        // permanently disagrees with what IntelliJ holds in memory, surfacing later (whenever anything else next
        // touches the file) as a "File Cache Conflict" popup asking the user to reconcile changes Studio itself
        // made to both sides.
        ApplicationManager.getApplication().runWriteAction(() -> {
            PsiDocumentManager.getInstance(project).doPostponedOperationsAndUnblockDocument(document);
            documentManager.saveDocument(document);
        });
    }

    /**
     * Formats generated Java source without touching the workspace file index. The formatted text is produced
     * from an in-memory PSI file (PsiFileFactory), so a closed file's real document/PSI never has to be created
     * on the EDT - obtaining those goes through WorkspaceFileIndexDataImpl, which is a prohibited slow operation
     * there (SlowOperations). Non-Java content is returned unchanged.
     */
    private static String formatGeneratedJavaText(Project project, String fileName, String content) {
        if (!fileName.endsWith(".java")) {
            return content;
        }
        // Import can trigger indexing between successive artifact writes. Import shortening
        // resolves types even for an in-memory file; it must not abort a valid generation batch.
        if (DumbService.isDumb(project)) return content;
        try {
            PsiFile inMemoryFile = PsiFileFactory.getInstance(project)
                    .createFileFromText(fileName, JavaFileType.INSTANCE, content);
            return WriteAction.compute(() -> {
                JavaCodeStyleManager.getInstance(project).shortenClassReferences(inMemoryFile);
                CodeStyleManager.getInstance(project).reformat(inMemoryFile);
                return inMemoryFile.getText();
            });
        } catch (IndexNotReadyException indexing) {
            // Index access can also become unavailable before DumbService reports dumb mode.
            // Return the original, validated source, never partially shortened in-memory text.
            LOG.info("STUDIO: Preserving generated Java source while indexes are unavailable");
            return content;
        }
    }

    /**
     * Resolves a generated file's code-navigation target on a background read action. NavigationTarget.forFile
     * captures a smart file pointer; navigating later resolves the current Java declaration rather than
     * retaining PSI that regeneration or document commits can invalidate. Publish the target on the EDT, where the view handler is used, and expire pending
     * work with the project's initialization service.
     */
    private static void setCodeNavigationTargetAsync(AbstractViewHandlerIntellij componentViewHandler, PsiFile psiFile) {
        Project project = psiFile.getProject();
        UiContext context = project.getService(UiContext.class);
        CompletableFuture<Void> generation = context.getLatestGeneration();
        ViewHandlerCache owner = context.getViewHandlerFactory();
        ReadAction.nonBlocking(() -> psiFile.isValid() ? NavigationTarget.forFile(psiFile) : NavigationTarget.none())
                .inSmartMode(project)
                .expireWith(project.getService(StudioProjectInitialisationService.class))
                .finishOnUiThread(ModalityState.nonModal(), target -> {
                    if (context.getLatestGeneration() == generation && context.getViewHandlerFactory() == owner) {
                        componentViewHandler.setCodeNavigationTarget(target);
                    }
                })
                .submit(AppExecutorUtil.getAppExecutorService());
    }

    /** Refresh the post-format fingerprint without reading persisted bytes on the EDT. */
    private static void updateGeneratedContentFingerprint(Project project, VirtualFile file, GeneratedContentFingerprint fingerprint) {
        if (file.getUserData(GENERATED_CONTENT) != fingerprint) return;
        ReadAction.nonBlocking(() -> {
            try {
                String hash = contentHash(readBytes(file));
                return new SimpleImmutableEntry<>(file.getModificationStamp(), hash);
            } catch (IOException failure) {
                LOG.warn("STUDIO: Could not verify generated file " + file.getPath(), failure);
                return null;
            }
        }).expireWith(project.getService(StudioProjectInitialisationService.class))
                .expireWhen(() -> !file.isValid() || file.getUserData(GENERATED_CONTENT) != fingerprint)
                .finishOnUiThread(ModalityState.nonModal(), result -> {
                    if (!file.isValid() || file.getUserData(GENERATED_CONTENT) != fingerprint) return;
                    file.putUserData(GENERATED_CONTENT, result != null && file.getModificationStamp() == result.getKey()
                            ? new GeneratedContentFingerprint(fingerprint.rendered(), result.getValue()) : null);
                }).submit(AppExecutorUtil.getAppExecutorService());
    }

    /**
     * Runs a document/PSI mutation as a normal IntelliJ write command, while keeping generator-initiated
     * persistence out of the user's undo history. This is a transient scope, so subsequent manual edits to
     * generated files or protected user stubs retain normal editor undo. The suppression must surround the
     * mutation itself because IntelliJ observes document events regardless of the command's active-editor
     * association.
     */
    private static void runGeneratedDocumentWriteCommand(Project project, Document document, Runnable mutation) {
        Runnable command = () -> WriteCommandAction.writeCommandAction(project)
                .shouldRecordActionForActiveDocument(false)
                .run(mutation::run);
        if (document != null) {
            UndoUtil.disableUndoIn(document, command);
        } else {
            command.run();
        }
    }

    /**
     * Creates directories recursively in the IntelliJ VFS.
     *
     * @param baseDir     The starting directory (e.g., the project base directory).
     * @param relativePath The relative path to create.
     * @return The VirtualFile representing the final directory, or null if creation fails.
     * @throws IOException If an error occurs during directory creation.
     */
    private static VirtualFile createDirectories(VirtualFile baseDir, String relativePath) throws IOException {
        if (relativePath.isEmpty()) {
            return baseDir;
        }

        String[] parts = relativePath.split("/");
        VirtualFile currentDir = baseDir;

        for (String part : parts) {
            if (!part.isEmpty()) {
                VirtualFile child = currentDir.findChild(part);
                if (child == null) {
                    child = currentDir.createChildDirectory(StudioProjectFiles.class, part);
                }
                currentDir = child;
            }
        }

        // Refresh the directory after creation
        currentDir.refresh(true, true);
        return currentDir;
    }

    /**
     * Get the source root that contains the supplied string, possible to get java source, resources or test
     * @param project the intellij project
     * @param relativeRootDir to look for e.g. main/java, main/resources
     * @return the rood of the module / source directory that contains the supplied string.
     */
    public static VirtualFile getExistingSourceDirectoryForContentRoot(Project project, final String basePath, final String contentRoot, String relativeRootDir) {
        String targetDirectory = basePath + contentRoot + (relativeRootDir != null ? "/" + relativeRootDir : "");
        LOG.info("STUDIO: INFO: getExistingSourceDirectoryForContentRoot basePath = " + basePath + " contentRoot" + contentRoot +
        " relativeRootDir = " + relativeRootDir + " targetDirectory = " + targetDirectory);
        String targetDirectoryKey = project.getName() + "-" + targetDirectory;

        Map<String, VirtualFile> virtualRoots = new HashMap<>();
        VirtualFile sourceCodeRoot;
        // ProjectRoots are more likely to provide an exact match. The map is invocation-scoped: retaining
        // VirtualFiles statically leaked projects and stale roots across Maven re-imports.
        ProjectFileIndex fileIndex = ProjectFileIndex.getInstance(project);
        fileIndex.iterateContent(file -> {
            if (fileIndex.isInSource(file)) {
                if (file.isValid() && file.isDirectory()) {
                    virtualRoots.put(project.getName() + "-" + file.getPath(), file);
                }
            }
            return true; // Continue iterating
        });
        sourceCodeRoot = checkVirtualRoots(virtualRoots, targetDirectoryKey);
        if (sourceCodeRoot == null) {
            Thread thread = Thread.currentThread();
            LOG.warn("STUDIO: WARNING: Could not find any existing source roots for project [" + project + "] and contentRoot [" + contentRoot + "] and relativeRoot [" + relativeRootDir + "] trace:[" + Arrays.toString(thread.getStackTrace())+"]");
        }
        return sourceCodeRoot;
    }

    /**
     * Helper method to check the virtualRoots cache to see if the targetDirectory can be found from the cache
     * @param targetDirectoryKey to search
     * @return the VirtualFileRoot corresponding to the key.
     */
    private static VirtualFile checkVirtualRoots(Map<String, VirtualFile> virtualRoots, String targetDirectoryKey) {
        VirtualFile sourceCodeRoot = virtualRoots.get(targetDirectoryKey);
        if (sourceCodeRoot != null && !sourceCodeRoot.isValid() && !sourceCodeRoot.isDirectory()) {
            virtualRoots.remove(targetDirectoryKey);
            sourceCodeRoot = null;
        }
        return sourceCodeRoot;
    }

    public static boolean isBlank(String str) {
        return str == null || str.isBlank();
    }

    /**
     * Get the virtual file representing the relative (to the project root) of the supplied file.
     * Note virtual files will miss any unsaved changes currently in the editor and may become invalid if a project is refreshed
     * @param projecKey  essentially project.getIName(), we NEVER pass project because the IDE can refresh at any time.
     * @param relativeFilePath from the project root e.g. pom.xml, src/main/resources/application.properties
     * @return the virtual file reflecting the file path
     */
    public static VirtualFile getVirtualFile(Project projecKey, String relativeFilePath) {
        VirtualFile base = getProjectBaseDir(projecKey);
        String path = EnvironmentProperties.USER_CONFIGURATION.equals(relativeFilePath)
                ? developerProperties(projecKey) : StudioProjectLayout.resolveApplicationFile(relativeFilePath, common(base));
        return VfsUtil.findRelativeFile(path, base);
    }

    /**
     * Read the physical file from the file system and return as a String.
     * Note that the VFS is used to obtain the file so any unsaved edits will be missed.
     * @param projecKey  essentially project.getIName(), we NEVER pass project because the IDE can refresh at any time.
     * @param relativeFilePath from the project root e.g. pom.xml, src/main/resources/application.properties
     * @return the String contents of the file, or null if it does not exist
     */
    public static String readFileAsString(Project projecKey, String relativeFilePath) {
        VirtualFile virtualFilePathPath = getVirtualFile(projecKey, relativeFilePath);
        if (virtualFilePathPath != null && virtualFilePathPath.isValid()) {
            return readVirtualFileAsString(virtualFilePathPath);
        } else {
            return null;
        }
    }

    /** Prevent a second copy of a developer-owned class left in generated/ by older metadata. */
    public static void checkLegacyPropertyStubLocation(Project project, String packageName, String className) {
        String path = GENERATED_CONTENT_ROOT.substring(1) + "/" + SRC_MAIN_JAVA_CODE + "/"
                + packageName.replace('.', '/') + "/" + className + ".java";
        if (getVirtualFile(project, path) != null) {
            throw new StudioRuntimeException("An older Studio version placed the developer-owned provider at " + path
                    + ". Move it to the same package under user/src/main/java, preserving its implementation,"
                    + " then regenerate. No duplicate provider will be created.");
        }
    }

    /**
     * Locate the on-disk java file for a user implemented class (e.g. a Debug or Converter stub), if it
     * has been generated. Mirrors the relative path construction used to write the file in
     * {@code GeneratedProjectSynchronizer.generateAndSaveUserImplementClassStubsForFlow}.
     * @param project is the Intellij project instance
     * @param packageName of the user implemented class, see {@code GeneratorUtils.getUserImplementedClassesPackageName}
     * @param className of the user implemented class
     * @return the VirtualFile if it exists on disk, otherwise null
     */
    public static VirtualFile getUserImplementedClassFile(Project project, String packageName, String className) {
        if (project == null || isBlank(packageName) || isBlank(className)) {
            return null;
        }
        String relativeFilePath = USER_CONTENT_ROOT.substring(1) + "/" + SRC_MAIN_JAVA_CODE + "/" +
                packageName.replace(".", "/") + "/" + className + ".java";
        VirtualFile virtualFile = getVirtualFile(project, relativeFilePath);
        return (virtualFile != null && virtualFile.isValid()) ? virtualFile : null;
    }

    /**
     * Ensure the on-disk directory for a user implemented class's package exists (creating any missing
     * directories along the way), mirroring the relative path construction used by
     * {@link #getUserImplementedClassFile}/{@code GeneratedProjectSynchronizer.generateAndSaveUserImplementClassStubsForFlow}.
     * Used when physically relocating an existing hand-written class to a new flow's package - the
     * destination package may never have held a user-implemented class before.
     * @param project is the Intellij project instance
     * @param packageName of the user implemented class, see {@code GeneratorUtils.getUserImplementedClassesPackageName}
     * @return the directory's VirtualFile, or null if it could not be created (e.g. no project base dir)
     */
    public static VirtualFile ensureUserImplementedClassPackageDirectory(Project project, String packageName) {
        if (project == null || isBlank(packageName)) {
            return null;
        }
        VirtualFile baseDir = getProjectBaseDir(project);
        if (baseDir == null) {
            return null;
        }
        String relativePath = (common(baseDir) ? "jar/" : "user/") + SRC_MAIN_JAVA_CODE + "/" + packageName.replace(".", "/");
        VirtualFile[] result = new VirtualFile[1];
        WriteCommandAction.runWriteCommandAction(project, () -> {
            try {
                result[0] = createDirectories(baseDir, relativePath);
            } catch (IOException ee) {
                LOG.warn("STUDIO: WARN: Unable to create directory for user implemented class package [" + packageName + "] exception was " + ee.getMessage());
            }
        });
        return result[0];
    }

    private static final DateTimeFormatter BACKUP_TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    /**
     * Copy an existing file to a timestamped backup alongside it (e.g. Foo.java -&gt; Foo.java.backup20260821_153012)
     * before regeneration/overwrite, using the latest editor text even when it is unsaved or invalid Java.
     * Backup failure aborts the caller; existing timestamped backups are never replaced.
     * @param project is the Intellij project instance
     * @param fileToBackup the file to copy, ignored if null or already invalid - nothing to back up is not an error
     */
    public static void backupFile(Project project, VirtualFile fileToBackup) {
        if (fileToBackup == null || !fileToBackup.isValid()) {
            return;
        }
        WriteCommandAction.runWriteCommandAction(project, () -> {
            try {
                // PSI may be uncommitted or syntactically invalid. The editor document is still the
                // authoritative user text; copying only the VFS file would preserve the last disk save.
                Document document = FileDocumentManager.getInstance().getCachedDocument(fileToBackup);
                String editorText = document == null ? null : document.getText();
                String baseName = fileToBackup.getName() + ".backup" + LocalDateTime.now().format(BACKUP_TIMESTAMP_FORMAT);
                String backupName = baseName;
                int suffix = 2;
                while (fileToBackup.getParent().findChild(backupName) != null) {
                    backupName = baseName + "-" + suffix++;
                }
                VirtualFile backup = fileToBackup.copy(StudioProjectFiles.class, fileToBackup.getParent(), backupName);
                if (editorText != null) {
                    backup.setCharset(fileToBackup.getCharset());
                    VfsUtil.saveText(backup, editorText);
                }
            } catch (IOException failure) {
                // An explicitly requested backup is a precondition for overwriting handwritten code.
                throw new StudioRuntimeException("Could not back up " + fileToBackup.getPath(), failure);
            }
        });
    }

    /**
     * Delete a single file, e.g. a user implemented class that is no longer referenced by any component.
     * @param project is the Intellij project instance
     * @param fileToDelete the file to remove, ignored if null or already invalid
     */
    public static void deleteFile(Project project, VirtualFile fileToDelete) {
        if (fileToDelete == null || !fileToDelete.isValid()) {
            return;
        }
        WriteCommandAction.runWriteCommandAction(project, () -> {
            try {
                fileToDelete.delete(StudioProjectFiles.class);
            } catch (IOException ee) {
                LOG.warn("STUDIO: WARN: Unable to delete file " + fileToDelete.getPath() + " exception was " + ee.getMessage());
            }
        });
    }

    /**
     * Resolves a platform-neutral {@link UserClassReference} to its on-disk path, without exposing a
     * {@code VirtualFile} to the caller - lets a UI action (e.g. DeleteComponentAction) check whether a
     * generated user-implemented class exists, and build a confirmation message naming it, while staying
     * independent of IntelliJ's VFS API (see ArchUnitBoundaryTest#platformHeavyApisRemainBehindKnownAdapters).
     * @param project is the Intellij project instance
     * @param reference identifying the user-implemented class, or null
     * @return the file's path, or null if {@code reference} is null or no such file exists
     */
    public static String resolveUserImplementedClassPath(Project project, UserClassReference reference) {
        if (reference == null) {
            return null;
        }
        VirtualFile file = getUserImplementedClassFile(project, reference.packageName(), reference.className());
        return file != null ? file.getPath() : null;
    }

    /**
     * Deletes the on-disk file for a generated user-implemented class identified by a platform-neutral
     * {@link UserClassReference}, e.g. one no longer referenced by any component after a deletion. A no-op if
     * {@code reference} is null or no such file exists.
     * @param project is the Intellij project instance
     * @param reference identifying the user-implemented class to delete, or null
     */
    public static void deleteUserImplementedClassFile(Project project, UserClassReference reference) {
        if (reference == null) {
            return;
        }
        deleteFile(project, getUserImplementedClassFile(project, reference.packageName(), reference.className()));
    }

    /**
     * Backs up the on-disk file for a generated user-implemented class identified by a platform-neutral
     * {@link UserClassReference} (e.g. before it's about to be regenerated/overwritten). A no-op if
     * {@code reference} is null or no such file exists yet.
     * @param project is the Intellij project instance
     * @param reference identifying the user-implemented class to back up, or null
     */
    public static void backupUserImplementedClassFile(Project project, UserClassReference reference) {
        if (reference == null) {
            return;
        }
        backupFile(project, getUserImplementedClassFile(project, reference.packageName(), reference.className()));
    }

    /** A file chosen via {@link #chooseFileAndEncodeBase64}, reduced to plain values - no {@code VirtualFile}. */
    public record ChosenFileContent(String name, String base64Content) {}

    /**
     * Shows an async file-choose dialog (see FileChooser's own Consumer-callback overload - never invoked on
     * cancel) and hands back the chosen file's name and content, base64-encoded, without exposing
     * {@code VirtualFile} to the caller (see ArchUnitBoundaryTest#platformHeavyApisRemainBehindKnownAdapters).
     * If the chosen file's content can't be read, the callback is simply never invoked for that choice (logged
     * here) - reading it right after the user just picked it failing at all would be exceedingly unusual.
     * @param descriptor configuring the dialog (title, description, filters)
     * @param callback receives the chosen file's name/content, never called on cancel
     */
    public static void chooseFileAndEncodeBase64(Project project, FileChooserDescriptor descriptor, Consumer<ChosenFileContent> callback) {
        openChooserWarmed(project, activeWindowOrNull(), (parent, toSelect) ->
                FileChooser.chooseFile(descriptor, project, parent, toSelect, virtualFile -> {
                    ModalityState modality = ModalityState.current();
                    ApplicationManager.getApplication().executeOnPooledThread(() -> {
                        try {
                            ChosenFileContent result = new ChosenFileContent(virtualFile.getName(),
                                    Base64.getEncoder().encodeToString(readBytes(virtualFile)));
                            ApplicationManager.getApplication().invokeLater(() -> {
                                if (!project.isDisposed()) callback.consume(result);
                            }, modality);
                        } catch (IOException failure) {
                            LOG.warn("STUDIO: Unable to read chosen file " + virtualFile.getPath(), failure);
                        }
                    });
                }));
    }

    /** Result of {@link #chooseFileAndReadText} - on success path+content are set, on failure only errorMessage. */
    public record TextFileReadResult(String path, String content, String errorMessage) {}

    public static boolean hasConfigurationFile(Project project, String relativePath) {
        VirtualFile file = getVirtualFile(project, relativePath);
        return file != null && file.isValid() && !file.isDirectory();
    }

    /** Flush only affected editor buffers before previewing or replacing developer-owned configuration. */
    public static void saveConfigurationDocuments(Project project, List<String> paths) {
        FileDocumentManager manager = FileDocumentManager.getInstance();
        for (String path : paths) {
            VirtualFile file = getVirtualFile(project, path);
            if (file == null) continue;
            Document document = manager.getCachedDocument(file);
            if (document != null && manager.isDocumentUnsaved(document)) manager.saveDocument(document);
        }
    }

    public static void refreshConfigurationDirectory(Project project) {
        String base = project.getBasePath();
        if (base != null) LocalFileSystem.getInstance()
                .refreshIoFiles(List.of(new File(base)), true, true, null);
    }

    /**
     * Shows an async file-choose dialog and hands back the chosen file's text content (decoded as UTF-8 via
     * the VirtualFile's own API rather than java.nio.file, so this also works when the file lives on a
     * remote/WSL/Docker dev environment - IntelliJ's Eel abstraction), without exposing {@code VirtualFile} to
     * the caller. Reads run on a pooled thread; callbacks return to the EDT in the chooser's modality state.
     * @param descriptor configuring the dialog (title, description, filters)
     * @param callback receives the file's path+content, or a read-failure detail message; never called on cancel
     */
    public static void chooseFileAndReadText(Project project, FileChooserDescriptor descriptor, Consumer<TextFileReadResult> callback) {
        chooseFileAndReadText(project, descriptor, StandardCharsets.UTF_8, callback);
    }

    /** Matches Spring Boot's Java-properties decoding, preserving even non-UTF-8 source bytes. */
    public static void chooseFileAndReadProperties(Project project, FileChooserDescriptor descriptor, Consumer<TextFileReadResult> callback) {
        chooseFileAndReadText(project, descriptor, StandardCharsets.ISO_8859_1, callback);
    }

    private static void chooseFileAndReadText(Project project, FileChooserDescriptor descriptor,
                                            Charset encoding, Consumer<TextFileReadResult> callback) {
        openChooserWarmed(project, activeWindowOrNull(), (parent, toSelect) ->
                FileChooser.chooseFile(descriptor, project, parent, toSelect, virtualFile -> {
                    ModalityState modality = ModalityState.current();
                    ApplicationManager.getApplication().executeOnPooledThread(() -> {
                        TextFileReadResult result;
                        try {
                            result = new TextFileReadResult(virtualFile.getPath(),
                                    new String(readBytes(virtualFile), encoding), null);
                        } catch (IOException failure) {
                            result = new TextFileReadResult(null, null, failure.getMessage());
                        }
                        TextFileReadResult completed = result;
                        ApplicationManager.getApplication().invokeLater(() -> {
                            if (!project.isDisposed()) callback.consume(completed);
                        }, modality);
                    });
                }));
    }

    /**
     * Shows an async multi-file-choose dialog and hands back the chosen files' absolute paths, without
     * exposing {@code VirtualFile} to the caller.
     * @param descriptor configuring the dialog (title, description, filters)
     * @param callback receives the chosen paths, or null if nothing was chosen; never called on cancel
     */
    public static void chooseFilePaths(Project project, FileChooserDescriptor descriptor, Consumer<List<String>> callback) {
        openChooserWarmed(project, activeWindowOrNull(), (parent, toSelect) ->
                FileChooser.chooseFiles(descriptor, project, parent, toSelect, files -> {
                    if (files.isEmpty()) {
                        callback.consume(null);
                        return;
                    }
                    List<String> paths = new ArrayList<>();
                    for (VirtualFile file : files) {
                        paths.add(VfsUtilCore.virtualToIoFile(file).getAbsolutePath());
                    }
                    callback.consume(paths);
                }));
    }

    /**
     * Opens the platform file chooser on the EDT, pre-resolving its initial directory on a background thread.
     * FileChooserDialogImpl.restoreSelection resolves the selection via LocalFileSystem.findFileByPath on the EDT;
     * IntelliJ 2024.3+ flags the persistent-VFS update that lookup can trigger (FSRecordsImpl.update) as a
     * prohibited slow operation. Resolving the project directory off the EDT warms the VFS records for that path,
     * so the chooser's EDT-time lookup stays in memory and never reaches the persistent store.
     * @param parent captured synchronously from the caller's EDT context (usually the currently active dialog
     *              window) so the chooser still displays correctly when opened from inside a modal dialog
     * @param openChooser receives the parent and the warmed directory (or null when the project has no base path)
     *                    and must open the chooser on the EDT with them as the explicit initial selection
     */
    private static void openChooserWarmed(Project project, Component parent, BiConsumer<Component, VirtualFile> openChooser) {
        // Post the chooser-opening runnable in the parent's own modality state. A plain invokeLater uses the
        // non-modal default, which stays queued while a modal dialog (e.g. the Import model.json dialog) is open -
        // that is what made the chooser appear only after the dialog was cancelled. stateForComponent(parent)
        // lets the runnable execute inside the parent dialog's modal event pump.
        ModalityState modality = parent != null
                ? ModalityState.stateForComponent(parent)
                : ModalityState.any();
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            VirtualFile warmed = null;
            String basePath = project.getBasePath();
            if (basePath != null) {
                warmed = LocalFileSystem.getInstance().refreshAndFindFileByPath(basePath);
            }
            VirtualFile toSelect = warmed;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (!project.isDisposed() && (parent == null || parent.isShowing())) {
                    openChooser.accept(parent, toSelect);
                }
            }, modality);
        });
    }

    /** Captured at call time (on the EDT) so a chooser opened from a modal dialog keeps that dialog as its parent. */
    private static Component activeWindowOrNull() {
        return KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
    }

    /**
     * Read the physical file from the file system represented by the supplied virtual file
     * @param absoluteFilePath of the file to be read
     * @return the String contents of the file, or null if it does not exist
     */
    public static String readVirtualFileAsString(VirtualFile absoluteFilePath) {
        if (absoluteFilePath == null || !absoluteFilePath.exists()) {
            LOG.warn("STUDIO: WARN: readFileAsString invalid parameters absoluteFilePath " + absoluteFilePath +
                    " exists " + absoluteFilePath +
                    " StackTrace: " + Arrays.asList( Thread.currentThread().getStackTrace()));
        } else {

            try (InputStream is = absoluteFilePath.getInputStream();
                 Scanner scanner = new Scanner(is, StandardCharsets.UTF_8)) {

                scanner.useDelimiter("\\A"); // Read entire file content
                return scanner.hasNext() ? scanner.next() : "";
            } catch (Exception ee) {
                LOG.warn("STUDIO: WARN: readFileAsString failed to read the file " + absoluteFilePath.getPresentableUrl() + " exception was " + ee.getMessage() +
                        " StackTrace: " + Arrays.asList(Thread.currentThread().getStackTrace()));
            }
        }
        return null;
    }

    /**
     * Search the project root cache for the supplied content root.
     * Note, virtualFiles can become invalid if the IDE refreshes the project, use isValid() before use.
     *
     * @param project is the Intellij project instance
     * @return the content root if its found, nulll otherwise.
     */
    protected static VirtualFile getSpecificContentRootFromCache(final Project project) {
        VirtualFile[] roots = ProjectRootManager.getInstance(project).getContentRoots();
        VirtualFile workspace = getWorkspaceBaseDir(project);
        if (common(workspace)) {
            // A single JAR may own source roots in both jar/ and generated/. The latter is
            // not an independent Maven module and need not be a separate content root.
            VirtualFile jar = workspace.findChild("jar");
            if (jar != null && Arrays.stream(roots).anyMatch(root -> VfsUtilCore.isAncestor(jar, root, false)))
                return workspace.findChild("generated");
        }
        return findGeneratedContentRoot(project.getBasePath(), roots);
    }

    static VirtualFile findGeneratedContentRoot(String basePath, VirtualFile[] roots) {
        if (basePath == null) return null;
        String normalised = FileUtil.toSystemIndependentName(basePath).replaceAll("/+$", "");
        for (String prefix : List.of("", "/jar")) {
            String expected = normalised + prefix + GENERATED_CONTENT_ROOT;
            for (VirtualFile root : roots) {
                if (!root.isValid()) continue;
                String path = root.getPath();
                // Case sensitivity can vary within a single file system.
                //noinspection UnstableApiUsage
                boolean ignoreCase = !root.isCaseSensitive();
                if (path.length() == expected.length()
                        && path.regionMatches(ignoreCase, 0, expected, 0, expected.length())) return root;
                // Some Maven layouts register separate source/test content roots below generated/.
                String descendantPrefix = expected + "/";
                if (path.regionMatches(ignoreCase, 0, descendantPrefix, 0, descendantPrefix.length())) {
                    VirtualFile generated = root.getFileSystem().findFileByPath(path.substring(0, expected.length()));
                    if (generated != null && generated.isValid()) return generated;
                }
            }
        }
        return null;
    }

    /**
     * Indicates that IntelliJ has imported the generated Maven module into the project model.
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted") // kept positive/clear at its 2 call sites' "not ready yet" guard clauses
    public static boolean hasGeneratedContentRoot(Project project) {
        return getSpecificContentRootFromCache(project) != null;
    }

    /**
     * Find the directory representing the base package, remove any sub package (subdirectory) that is not in the subPackagesToKeep
     * @param project is the Intellij project instance
     * @param basePackage the package that contains the subpackage leaves
     * @param subPackagesToKeep a set of package names tha are valid i.e. you want to kepp
     */
    public static void deleteSubPackagesNotIn(Project project, final String contentRoot, final String basePackage, Set<String> subPackagesToKeep) {
        LOG.info("STUDIO: INFO: deleteSubPackagesNotIn will keep the following packages " + subPackagesToKeep);
        VirtualFile baseDir = getProjectBaseDir(project);

        if (baseDir == null) {
            LOG.warn("Studio: WARN: Could not get project root for directory for project [" + project + "]");
        } else {

            CompletableFuture<PsiDirectory[]> leafPackageDirectoryFuture = CompletableFuture.supplyAsync(() -> {
                try {
                    return ReadAction.nonBlocking(() -> {
                        final VirtualFile sourceRoot = StudioProjectFiles.getExistingSourceDirectoryForContentRoot(project, baseDir.getPath(), contentRoot, StudioProjectFiles.SRC_MAIN_JAVA_CODE);
                        if (sourceRoot == null) {
                            // Nothing generated to this content root yet (e.g. a brand new project) - nothing to prune,
                            // not an error. getExistingSourceDirectoryForContentRoot already logged the lookup miss.
                            return new PsiDirectory[0];
                        }
                        final PsiDirectory sourceRootDir = PsiDirectoryFactory.getInstance(project).createDirectory(sourceRoot);
                        PsiDirectory leafPackageDirectory = getDirectoryForPackage(sourceRootDir, basePackage);
                        // basePackage may not exist on disk yet (e.g. no flows generated under it yet) - nothing to prune.
                        return leafPackageDirectory == null ? new PsiDirectory[0] : leafPackageDirectory.getSubdirectories();
                    }).expireWith(project.getService(StudioProjectInitialisationService.class)).executeSynchronously();
                } catch (ProcessCanceledException cancelled) {
                    throw cancelled;
                } catch (Exception ee) {
                    LOG.warn("STUDIO: SERIOUS: The read action of deleteSubPackagesNotIn for params " +
                            " project [" + project + "] contentRoot [" + contentRoot + "] basePackage + [" + basePackage + "] subPackagesToKeep [" + subPackagesToKeep + "] " +
                            " threw an exception, message " + ee.getMessage() + " Trace [" + Arrays.asList(ee.getStackTrace()));
                }
                return null;
            });
            leafPackageDirectoryFuture.thenAccept(resultsObject ->
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (resultsObject == null) {
                        LOG.warn("STUDIO: SERIOUS: The previous read action of deleteSubPackagesNotIn returned null for params " +
                                " project [" + project + "] contentRoot [" + contentRoot + "] basePackage + [" + basePackage + "] subPackagesToKeep [" + subPackagesToKeep + "] " +
                                " trace [" + Arrays.asList(Thread.currentThread().getStackTrace()));
                    } else {
                        WriteCommandAction.runWriteCommandAction(project, () -> {
                            for (PsiDirectory directory : resultsObject) {
                                if (!subPackagesToKeep.contains(directory.getName())) {
                                    LOG.info("STUDIO: Deleting directory " + directory.getName() + " the basePackage " + basePackage + " should only have these directories " + subPackagesToKeep);
                                    try {
                                        directory.delete();
                                    } catch (Exception e) {
                                        LOG.warn("STUDIO: Unable to delete directory " + directory.getName(), e);
                                    }
                                }
                            }
                        });
                    }

                })
            );
        }
    }

    /**
     * Traverse from the provided root directory to the leaf directory representing the leaf package
     * @param sourceRootDir to start from
     * @param qualifiedPackage to search
     * @return either a PsiDirectory representing the leaf package or null if not found
     * @throws IncorrectOperationException if there issues with the virtual file system
     */
    public static PsiDirectory getDirectoryForPackage(PsiDirectory sourceRootDir, String qualifiedPackage)
            throws IncorrectOperationException {
        PsiDirectory parentDir = sourceRootDir;
        if (sourceRootDir != null) {
            StringTokenizer token = new StringTokenizer(qualifiedPackage, ".");
            while (token.hasMoreTokens()) {
                String dirName = token.nextToken();
                parentDir = parentDir.findSubdirectory(dirName);
                if (parentDir==null) {
                    break;
                }
            }
        }
        return parentDir;
    }

    /**
     * Extract an attribute value from a JSON string.
     * This utility method safely extracts a value from a JSON document by attribute name.
     * It handles null and empty strings gracefully, returning null if the JSON is invalid
     * or the attribute is not found.
     *
     * @param jsonString the JSON string to parse (e.g., "{\"name\":\"test\",\"applicationPackageName\":\"org.example\"}")
     * @param attributeName the name of the attribute to extract (e.g., "applicationPackageName")
     * @return the string value of the attribute, or null if jsonString is null/empty, JSON is invalid, or attribute not found
     * Example usage:
     *   String json = "{\"name\":\"untitled54\",\"applicationPackageName\":\"org.example\"}";
     *   String appPackageName = getJsonAttribute(json, "applicationPackageName");
     *   // Result: "org.example"
     */
    public static String getJsonAttribute(String jsonString, String attributeName) {
        return JsonAttributes.get(jsonString, attributeName);
    }
}
