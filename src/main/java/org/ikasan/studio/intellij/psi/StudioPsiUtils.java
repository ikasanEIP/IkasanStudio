package org.ikasan.studio.intellij.psi;

import com.intellij.ide.util.PackageChooserDialog;
import com.intellij.ide.util.TreeClassChooser;
import com.intellij.ide.util.TreeClassChooserFactory;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiPackage;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiSubstitutor;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiTypeParameter;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.InheritanceUtil;
import com.intellij.psi.util.TypeConversionUtil;
import com.intellij.util.concurrency.AppExecutorUtil;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * Centralised PSI API calls for UI classes that need to resolve/inspect project classes, so those classes
 * never depend on {@code com.intellij.psi.*} themselves (see
 * ArchUnitBoundaryTest#platformHeavyApisRemainBehindKnownAdapters). Every lookup here runs off the EDT via
 * {@link ReadAction#nonBlocking}, since the platform now hard-refuses stub-index access on the EDT, and
 * reports back on the UI thread at the caller's chosen modality.
 */
public final class StudioPsiUtils {
    private StudioPsiUtils() {}

    /** Checks a compiled factory on the generated flow's runtime classpath from a background thread. */
    public static boolean isResolvedSpringFactory(Project project, VirtualFile generatedFlow,
                                                  String factoryClass, boolean stringParameter, String beanClass) {
        return ReadAction.nonBlocking(() -> {
            if (DumbService.isDumb(project) || !generatedFlow.isValid()) return false;
            Module module = ModuleUtilCore.findModuleForFile(generatedFlow, project);
            if (module == null) return false;
            GlobalSearchScope scope = GlobalSearchScope.moduleRuntimeScope(module, false);
            JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
            PsiClass[] candidates = facade.findClasses(factoryClass, scope);
            if (candidates.length != 1) return false;
            PsiClass factory = candidates[0];
            VirtualFile declaration = factory.getContainingFile().getVirtualFile();
            if (declaration == null || !ProjectFileIndex.getInstance(project).isInLibraryClasses(declaration)
                    || !factory.hasModifierProperty(PsiModifier.PUBLIC) || factory.isInterface()
                    || factory.hasModifierProperty(PsiModifier.ABSTRACT)
                    || !factory.hasAnnotation("org.springframework.stereotype.Component")
                    || !unconditionalSpringComponent(factory)) return false;
            PsiClass bean = facade.findClass(beanClass, scope);
            PsiTypeParameter[] typeParameters = factory.getTypeParameters();
            if (bean == null || typeParameters.length != (stringParameter ? 1 : 0)) return false;
            PsiType stringType = PsiType.getJavaLangString(factory.getManager(), scope);
            PsiSubstitutor factoryTypes = stringParameter
                    ? PsiSubstitutor.EMPTY.put(typeParameters[0], stringType) : PsiSubstitutor.EMPTY;
            for (PsiMethod method : factory.findMethodsByName("create", true)) {
                PsiClass owner = method.getContainingClass();
                if (owner == null || !method.hasModifierProperty(PsiModifier.PUBLIC)
                        || method.hasModifierProperty(PsiModifier.STATIC) || method.getTypeParameters().length != 0) continue;
                PsiSubstitutor methodTypes = TypeConversionUtil.getSuperClassSubstitutor(owner, factory, factoryTypes);
                if (method.getParameterList().getParametersCount() != 2
                        || !method.getParameterList().getParameters()[0].getType().equals(stringType)
                        || !method.getParameterList().getParameters()[1].getType().equals(stringType)) continue;
                PsiType returnType = methodTypes.substitute(method.getReturnType());
                if (returnType instanceof PsiClassType classType
                        && InheritanceUtil.isInheritorOrSelf(classType.resolve(), bean, true)) return true;
            }
            return false;
        }).executeSynchronously();
    }

    private static boolean unconditionalSpringComponent(PsiClass factory) {
        return factory.getModifierList() != null && Arrays.stream(factory.getModifierList().getAnnotations())
                .map(PsiAnnotation::getQualifiedName)
                .noneMatch(name -> name != null && (name.equals("org.springframework.context.annotation.Profile")
                        || name.startsWith("org.springframework.boot.autoconfigure.condition.")
                        || name.equals("org.springframework.context.annotation.Conditional")));
    }

    /**
     * Shows IntelliJ's project-scope "choose a class" dialog.
     * @return the chosen class's fully qualified name, or null if nothing was chosen
     */
    public static String chooseProjectClassQualifiedName(Project project, String dialogTitle) {
        TreeClassChooser chooser = TreeClassChooserFactory.getInstance(project).createProjectScopeChooser(dialogTitle);
        chooser.showDialog();
        PsiClass selected = chooser.getSelected();
        return selected != null ? selected.getQualifiedName() : null;
    }

    /**
     * Shows the class chooser including project sources, dependencies and the configured JDK.
     * Class-literal properties can name any of these types, such as java.lang.String.
     * @return the chosen class's fully qualified name, or null on cancellation
     */
    public static String chooseClassQualifiedName(Project project, String dialogTitle) {
        TreeClassChooser chooser = TreeClassChooserFactory.getInstance(project).createAllProjectScopeChooser(dialogTitle);
        chooser.showDialog();
        PsiClass selected = chooser.getSelected();
        return selected != null ? selected.getQualifiedName() : null;
    }

    /** Shows the native package chooser; cancellation leaves the caller's value unchanged. */
    public static String chooseProjectPackageQualifiedName(Project project, String dialogTitle) {
        PackageChooserDialog chooser = new PackageChooserDialog(dialogTitle, project);
        if (!chooser.showAndGet()) {
            return null;
        }
        PsiPackage selected = chooser.getSelectedPackage();
        return selected != null ? selected.getQualifiedName() : null;
    }

    /**
     * Resolves {@code qualifiedClassName} and reports whether it is assignable to {@code java.io.Serializable}.
     * @param includeLibrariesAndSdk true to also search libraries/SDK classes (matches
     *                                {@code GlobalSearchScope#allScope}), false to search only the project's
     *                                own sources (matches {@code GlobalSearchScope#projectScope})
     * @param callback told null if the class could not be resolved at all, otherwise the inheritance result
     */
    public static void isClassSerializable(Project project, Disposable parentDisposable, ModalityState modality,
                                            String qualifiedClassName, boolean includeLibrariesAndSdk,
                                            Consumer<Boolean> callback) {
        ReadAction.nonBlocking(() -> {
                    GlobalSearchScope scope = includeLibrariesAndSdk
                            ? GlobalSearchScope.allScope(project) : GlobalSearchScope.projectScope(project);
                    PsiClass psiClass = JavaPsiFacade.getInstance(project).findClass(qualifiedClassName, scope);
                    return psiClass != null ? InheritanceUtil.isInheritor(psiClass, "java.io.Serializable") : null;
                })
                .expireWith(parentDisposable)
                .finishOnUiThread(modality, callback)
                .submit(AppExecutorUtil.getAppExecutorService());
    }

    /** A class field's name and canonical type text (e.g. "java.lang.String", "int[]") - no PsiField/PsiType. */
    public record FieldSample(String name, String canonicalTypeText) {}

    /**
     * Resolves {@code qualifiedClassName} (searched within the project's own sources only) and reports its own
     * non-static/non-transient fields.
     * @param callback told null if the class could not be resolved, otherwise its field samples
     */
    public static void resolveClassFields(Project project, Disposable parentDisposable, ModalityState modality,
                                           String qualifiedClassName, Consumer<List<FieldSample>> callback) {
        ReadAction.nonBlocking(() -> {
                    PsiClass psiClass = JavaPsiFacade.getInstance(project)
                            .findClass(qualifiedClassName, GlobalSearchScope.projectScope(project));
                    if (psiClass == null) {
                        return null;
                    }
                    List<FieldSample> fields = new ArrayList<>();
                    for (PsiField field : psiClass.getAllFields()) {
                        if (field.hasModifierProperty(PsiModifier.STATIC) || field.hasModifierProperty(PsiModifier.TRANSIENT)) {
                            continue;
                        }
                        fields.add(new FieldSample(field.getName(), field.getType().getCanonicalText()));
                    }
                    return fields;
                })
                .expireWith(parentDisposable)
                .finishOnUiThread(modality, callback)
                .submit(AppExecutorUtil.getAppExecutorService());
    }
}
