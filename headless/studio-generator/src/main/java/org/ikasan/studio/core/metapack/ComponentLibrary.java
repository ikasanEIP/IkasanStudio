package org.ikasan.studio.core.metapack;

import java.util.*;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;
import org.apache.commons.io.FilenameUtils;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.StudioBuildRuntimeException;
import org.ikasan.studio.core.diagnostics.StudioDiagnosticEvent;
import org.ikasan.studio.core.metapack.loading.ComponentLibraryLoader;
import org.ikasan.studio.core.metapack.loading.MetaPackResources;
import org.ikasan.studio.core.metapack.loading.MetaPackArchive;
import org.ikasan.studio.core.metapack.model.*;
import org.ikasan.studio.core.metapack.validation.MetaPackValidator;
import org.ikasan.studio.core.model.ikasan.instance.ComponentProperty;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.FlowElementFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.ikasan.studio.core.metapack.model.ComponentMeta.GENERIC_KEY;

/**
 * This class aggregates all the defined Ikasan components
 */
public final class ComponentLibrary {
    public static final String DEFAULT_IKASAN_PACK = "V3.3.9";  // Short term convenience, long term this must be pak driven

    private static final Logger LOG = LoggerFactory.getLogger(ComponentLibrary.class);
    private static final ComponentLibraryLoader LOADER = new ComponentLibraryLoader();
    private static final Set<String> mandatoryComponents = Set.of(
            ComponentMeta.MODULE_TYPE, ComponentMeta.FLOW_TYPE, ComponentMeta.EXCEPTION_RESOLVER_TYPE);
    /** Session-fixed source index. Pack selection belongs to each project; installed packs activate on restart. */
    private static final class Libraries {
        private static final Map<String, LibrarySnapshot> PACKAGED = loadPackagedLibraries();

        private static void initialize() { /* Initialize the session index before entering inspection. */ }
    }

    private static final ThreadLocal<Map.Entry<String, LibrarySnapshot>> INSPECTED = new ThreadLocal<>();

    /** Use retained resources and metadata only on the calling thread. */
    public static <T> T inspectRevision(MetaPackArchive archive, MetaPackResources.Inspection<T> inspection)
            throws Exception {
        // Fix the active index before exposing the retained resources.
        Libraries.initialize();
        return MetaPackResources.inspect(archive, () -> {
            Map.Entry<String, LibrarySnapshot> previous = INSPECTED.get();
            INSPECTED.set(Map.entry(archive.id(), loadSnapshot(archive.id())));
            try {
                return inspection.run();
            } finally {
                if (previous == null) INSPECTED.remove(); else INSPECTED.set(previous);
            }
        });
    }

    private record LibrarySnapshot(Map<String, ComponentMeta> byKey,
                                   Map<String, ComponentMeta> byDeserialisationKey,
                                   MetaPackManifest manifest,
                                   String validationError) { }

    public static MetaPackManifest getMetaPackManifest(String version) throws StudioBuildException {
        return snapshot(version).manifest();
    }

    /** Verifies the selected session snapshot without changing other projects' selections. */
    public static void refreshComponentLibrary(final String ikasanMetaDataPackVersion) throws StudioBuildException {
        if (ikasanMetaDataPackVersion == null) {
            LOG.warn("STUDIO: ikasanMetaDataPackVersion was set to null which is not allowed");
        }

        snapshot(ikasanMetaDataPackVersion);
    }

    public static boolean versionNotContained(String ikasanMetaDataPackVersion) {
        Map.Entry<String, LibrarySnapshot> inspected = INSPECTED.get();
        if (inspected != null && inspected.getKey().equals(ikasanMetaDataPackVersion))
            return inspected.getValue().validationError() != null;
        return !Libraries.PACKAGED.containsKey(ikasanMetaDataPackVersion)
                || Libraries.PACKAGED.get(ikasanMetaDataPackVersion).validationError() != null;
    }

    private static Map<String, LibrarySnapshot> loadPackagedLibraries() {
        Map<String, LibrarySnapshot> libraries = new LinkedHashMap<>();
        String[] directories = LOADER.subdirectories(ComponentLibraryLoader.METAPACK_BASE_DIRECTORY);
        for (String directory : directories) {
            String version = FilenameUtils.getName(directory);
            if (!LOADER.hasManifest(version)) continue;
            LibrarySnapshot snapshot = loadSnapshot(version);
            libraries.put(version, snapshot);
        }
        return Collections.unmodifiableMap(libraries);
    }

    private static LibrarySnapshot snapshot(String version) throws StudioBuildException {
        Map.Entry<String, LibrarySnapshot> inspected = INSPECTED.get();
        LibrarySnapshot packaged = inspected != null && inspected.getKey().equals(version)
                ? inspected.getValue() : Libraries.PACKAGED.get(version);
        LibrarySnapshot selected = packaged != null ? packaged : loadSnapshot(version);
        if (selected.validationError() != null) {
            throw new StudioBuildException(selected.validationError());
        }
        if (selected.byKey().isEmpty()) {
            throw new StudioBuildException("STUDIO: Attempt to get a meta-pack for key " + version + " resulted in an empty library");
        }
        return selected;
    }

    private static LibrarySnapshot loadSnapshot(String version) {
        Map<String, ComponentMeta> byKey = new LinkedHashMap<>();
        MetaPackManifest manifest;
        try {
            LOADER.validateSources(version);
            loadMetapack(version, byKey);
            manifest = LOADER.loadManifest(version);
            MetaPackValidator.validate(version, manifest, byKey);
        } catch (StudioBuildException | RuntimeException e) {
            LOG.warn(StudioDiagnosticEvent.format(StudioDiagnosticEvent.Event.CONFIGURATION_INVALID, e, null, null, null));
            return new LibrarySnapshot(Map.of(), Map.of(), null, "Meta-pack " + version + " is unavailable: " + e.getMessage());
        }
        Map<String, ComponentMeta> byDeserialisationKey = generateDeserialisationKeyedMeta(byKey);
        return new LibrarySnapshot(Collections.unmodifiableMap(byKey),
                Collections.unmodifiableMap(byDeserialisationKey), manifest, null);
    }

    /** Loads component metadata from the source associated with this pack ID. */
    public static void loadMetapack(final String ikasanMetaDataPackVersion,
                                    Map<String, ComponentMeta> returnedIkasanComponentMetaMapByKey) {
        returnedIkasanComponentMetaMapByKey.putAll(LOADER.load(ikasanMetaDataPackVersion));
        if (!returnedIkasanComponentMetaMapByKey.isEmpty()
                && !returnedIkasanComponentMetaMapByKey.keySet().containsAll(mandatoryComponents)) {
            LOG.warn("STUDIO: The Ikasan version pack {} did not contain all mandatory components {}",
                    ikasanMetaDataPackVersion, mandatoryComponents);
        }
    }

    /**
     * List all metapack installed.
     */
    public static List<String> getMetapackList() {
        return Libraries.PACKAGED.entrySet().stream()
                .filter(entry -> entry.getValue().validationError() == null)
                .map(Map.Entry::getKey).collect(Collectors.toCollection(ArrayList::new));
    }

    /** Selection policy only: existing projects keep access to their recorded pack. */
    public static List<String> getMetapackList(boolean allowSnapshots) {
        return Libraries.PACKAGED.entrySet().stream()
                .filter(entry -> entry.getValue().validationError() == null)
                .filter(entry -> allowSnapshots || !isSnapshotRuntime(entry.getValue().manifest()))
                .map(Map.Entry::getKey).toList();
    }

    public static boolean isSnapshotRuntime(MetaPackManifest manifest) {
        // Released V3/V4 runtime packs also have development artifact revisions.
        // Gate the targeted runtime rather than the independent pack revision.
        return manifest != null && (snapshotVersion(manifest.id()) || snapshotVersion(manifest.ikasanVersion()));
    }

    private static boolean snapshotVersion(String value) {
        return value != null && value.toUpperCase(Locale.ROOT).endsWith("-SNAPSHOT");
    }

    /** Startup diagnostics for rejected sources; querying on a background thread also warms the session index. */
    public static Map<String, String> getUnavailableMetaPacks() {
        LinkedHashMap<String,String> problems = new LinkedHashMap<>(MetaPackResources.installationProblems());
        Libraries.PACKAGED.forEach((id, library) -> {
            if (library.validationError() != null) problems.put(id, library.validationError());
        });
        return Collections.unmodifiableMap(problems);
    }

    /**
     * For most internal operations on componentMeta, the name of the component is used e.f. 'FTP Consumer',
     * When we need to deserialize a module.json, the 'names' of the components are not contained, instead we need to use
     * other pieces of data in the module.json to identify components i.e. using a deserialization key.
     * This method creates a map into componentMeta using the deserialization key.
     * @param ikasanComponentMetaMap keyed by component name
     * @return  the provided meta map, keyed by 'deserialization attributes'
     */

    private static Map<String, ComponentMeta> generateDeserialisationKeyedMeta(Map<String, ComponentMeta> ikasanComponentMetaMap) {
        Map<String, ComponentMeta> deserialsiationMetaMap = new HashMap<>();
        if (ikasanComponentMetaMap != null && !ikasanComponentMetaMap.isEmpty()) {
            for (ComponentMeta componentMeta : ikasanComponentMetaMap.values()) {
                String key = getDeserialisationKey(componentMeta);
                if (deserialsiationMetaMap.containsKey(key)) {
                    LOG.warn(StudioDiagnosticEvent.format(StudioDiagnosticEvent.Event.CONFIGURATION_INVALID, null, null, null, null));
                } else {
                    deserialsiationMetaMap.putIfAbsent(getDeserialisationKey(componentMeta), componentMeta);
                }
            }
        }
        return deserialsiationMetaMap;
    }

    /**
     * When reading Module flows from JSON we have only implementingClass and componentType in the standard Ikasan
     * 'module.json'. This is insufficient to uniquely identify some components e.g. Local File Consumer so an
     * additional key is also provided (usually the component name). Most of the time the additional key is not provided
     * @param implementingClass of the component
     * @param componentType of the component
     * @param additionalKey of the component (usually the component name, only needed if the above 2 are not unique)
     * @return A unique key used to access
     */
    public static String getDeserialisationKey(String implementingClass, String componentType, String additionalKey) {
        StringBuilder metaDataDeserialisationKey = new StringBuilder();
        implementingClass = getClassFromSpringString(implementingClass);
        if (implementingClass != null && !implementingClass.isBlank()) {
            metaDataDeserialisationKey.append(implementingClass).append("-");
        }
        if (componentType != null && !componentType.isBlank()) {
            metaDataDeserialisationKey.append(componentType).append("-");
        }
        if (additionalKey != null && !additionalKey.isBlank()) {
            metaDataDeserialisationKey.append(additionalKey);
        }
        return metaDataDeserialisationKey.toString();
    }
    public static String getDeserialisationKey(ComponentMeta componentMeta) {
        return getDeserialisationKey(componentMeta.getImplementingClass(), componentMeta.getComponentType(), componentMeta.getAdditionalKey());
    }

    public static String getClassFromSpringString(String implementingClass) {
        if (implementingClass != null && !implementingClass.isBlank()) {
            if (implementingClass.contains("$")) {
                implementingClass = implementingClass.split("\\$")[0];
            }
        }
        return implementingClass;
    }

    public static ComponentMeta getFLowComponentMeta(final String ikasanMetaDataPackVersion) throws StudioBuildException {
        return getIkasanComponentByKey(ikasanMetaDataPackVersion, ComponentMeta.FLOW_TYPE);
    }
    public static ComponentMeta getModuleComponentMetaMandatory(final String ikasanMetaDataPackVersion) throws StudioBuildException {
        ComponentMeta componentMeta = getIkasanComponentByKey(ikasanMetaDataPackVersion, ComponentMeta.MODULE_TYPE);
        if (componentMeta == null) {
            throw new StudioBuildRuntimeException("Meta cant be null");
        }
        return componentMeta;
    }
    public static ExceptionResolverMeta getExceptionResolverMetaMandatory(final String ikasanMetaDataPackVersion) throws StudioBuildException {
        ExceptionResolverMeta componentMeta = (ExceptionResolverMeta) getIkasanComponentByKey(ikasanMetaDataPackVersion, ComponentMeta.EXCEPTION_RESOLVER_TYPE);
        if (componentMeta == null) {
            throw new StudioBuildRuntimeException("Meta cant be null");
        }
        return componentMeta;
    }

    /** Returns the immutable index belonging to the requested session snapshot. */
    private static Map<String, ComponentMeta> getIkasanComponentMetaMapByKey(final String ikasanMetaDataPackVersion) throws StudioBuildException {
        return snapshot(ikasanMetaDataPackVersion).byKey();
    }

    /** Returns the immutable index belonging to the requested session snapshot. */
    private static Map<String, ComponentMeta> geIkasanComponentMetaMapByDeserialisationKey(final String ikasanMetaDataPackVersion) throws StudioBuildException {
        return snapshot(ikasanMetaDataPackVersion).byDeserialisationKey();
    }

    public static ComponentMeta getIkasanComponentByKey(String ikasanMetaDataPackVersion, String key) throws StudioBuildException {
        Map<String, ComponentMeta> safeIkasanComponentMetaMap = getIkasanComponentMetaMapByKey(ikasanMetaDataPackVersion);
        return safeIkasanComponentMetaMap.get(key);
    }

    /**
     * Invoked getIkasanComponentByKey and throws StudioBuildRuntimeException if the meta is not found
     * @param ikasanMetaDataPackVersion to search
     * @param key of the component for which we want meta
     * @return the meta for the supplied component key
     */
    public static ComponentMeta getIkasanComponentByKeyMandatory(String ikasanMetaDataPackVersion, String key) throws StudioBuildException {
        ComponentMeta componentMeta = getIkasanComponentByKey(ikasanMetaDataPackVersion, key);
        if (componentMeta == null) {
            throw new StudioBuildRuntimeException("Meta cant be null");
        }
        return componentMeta;
    }

    /**
     * Some use cases, including deserialization, will need to match the metadata given an implementing class
     * @param ikasanMetaDataPackVersion of the IkasanMetaPack
     * @param implementingClass to be searched for
     * @param componentType fully qualified Ikasan class name for this component type e.g. org.ikasan.spec.component.endpoint.Consumer
     * @param additionalKey to be used if no implementing class is available for this component e.g. Module
     * @return the metadata that matches the name of the implementing class provided, or null
     */
    public static ComponentMeta getIkasanComponentByDeserialisationKey(String ikasanMetaDataPackVersion, String implementingClass, String componentType, String additionalKey) throws StudioBuildException {
        Map<String, ComponentMeta> safeIkasanComponentMetaMap = geIkasanComponentMetaMapByDeserialisationKey(ikasanMetaDataPackVersion);
        ComponentMeta componentMeta = safeIkasanComponentMetaMap.get(getDeserialisationKey(implementingClass, componentType, additionalKey));
        // Assume we have a generic / user provided component.
        if (componentMeta == null) {
            componentMeta = safeIkasanComponentMetaMap.get(getDeserialisationKey("", componentType, GENERIC_KEY));
        }
        return componentMeta;
    }

    public static Set<String> getIkasanComponentNames(String ikasanMetaDataPackVersion) throws StudioBuildException {
        Map<String, ComponentMeta> safeIkasanComponentMetaMap = getIkasanComponentMetaMapByKey(ikasanMetaDataPackVersion);
        return safeIkasanComponentMetaMap.keySet();
    }
    public static Collection<ComponentMeta>  getPaletteComponentList(String ikasanMetaDataPackVersion) throws StudioBuildException {
        Map<String, ComponentMeta> safeIkasanComponentMetaMap = getIkasanComponentMetaMapByKey(ikasanMetaDataPackVersion);
        return safeIkasanComponentMetaMap.values().stream()
                .filter(x -> !x.isEndpoint())
                .collect(Collectors.toList());
    }

    public static Map<String, ComponentMeta> getIkasanComponents(String ikasanMetaDataPackVersion) throws StudioBuildException {
        return getIkasanComponentMetaMapByKey(ikasanMetaDataPackVersion);
    }

    public static int getNumberOfComponents(String ikasanMetaDataPackVersion) throws StudioBuildException {
        return getIkasanComponentNames(ikasanMetaDataPackVersion).size();
    }

    public static FlowElement getEndpointForGivenComponent(String ikasanMetaDataPackVersion, FlowElement targetFlowElement) {
        FlowElement endpointFlowElement = null;
        String endpointComponentName = targetFlowElement.getComponentMeta().getEndpointKey();
        if (endpointComponentName != null) {
            // Get the text to be displayed
            // under the endpoint symbol
            String endpointTextKey = targetFlowElement.getComponentMeta().getEndpointTextKey();
            ComponentProperty propertyValueToDisplay = targetFlowElement.getComponentProperties().get(endpointTextKey);
            String endpointText = "";
            if (propertyValueToDisplay != null) {
                endpointText = propertyValueToDisplay.getValueString();
            }
            ComponentMeta endpointComponentMeta;

            try {
                // Create the endpoint symbol instance
                endpointComponentMeta = ComponentLibrary.getIkasanComponentByKey(ikasanMetaDataPackVersion, endpointComponentName);
                endpointFlowElement = FlowElementFactory.createFlowElement(ikasanMetaDataPackVersion, endpointComponentMeta, targetFlowElement.getContainingFlow(), targetFlowElement.getContainingFlowRoute(), endpointText);
            } catch (StudioBuildException se) {
                LOG.warn(StudioDiagnosticEvent.format(StudioDiagnosticEvent.Event.CONFIGURATION_INVALID, se, null, null, targetFlowElement.getIdentity()));
            }
            if (endpointFlowElement == null) {
                LOG.warn("STUDIO: Expected to find endpoint for flow element {} the key was {} but no endpoint was found",
                        targetFlowElement.getIdentity(), endpointComponentName);
            }
        }
        return endpointFlowElement;
    }
}
