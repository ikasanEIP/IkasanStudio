package org.ikasan.studio.core.importer;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigInteger;
import java.util.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map.Entry;
import javax.lang.model.SourceVersion;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.diagnostics.RuntimeImportReport.Stage;
import org.ikasan.studio.core.diagnostics.RuntimeImportReport;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.metapack.model.ComponentPropertyMeta;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.model.StringCollectionValues;
import org.ikasan.studio.core.model.ikasan.instance.Module;

/**
 * Adapts Ikasan's runtime topology and separate ConfigurationMetaData JSON to a Studio design.
 * Never loads classes named by the input. Original documents are retained as inert JSON;
 * only configuration fields explicitly declared by the selected meta-pack are applied.
 */
public final class IkasanRuntimeImport {
    public static final String SOURCE_FIELD = "ikasanRuntimeImport";
    private static final ObjectMapper JSON = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    private static final int MAX_JSON_LENGTH = 8 * 1024 * 1024;

    private IkasanRuntimeImport() { }

    /** Result is a validated Studio document plus review messages, without configuration values. */
    public record Result(String studioJson, List<String> review, List<ReviewItem> reviewItems) {
        public Result(String studioJson, List<String> review) { this(studioJson, review, List.of()); }
        public Result { review = List.copyOf(review); reviewItems = List.copyOf(reviewItems); }
    }

    public enum ReviewKind { IMPLEMENTATION, CONFIGURATION, INFERRED_VARIANT }
    /** Structured presentation data; the original review remains intact in the saved provenance. */
    public record ReviewItem(ReviewKind kind, ComponentRef component, String subject, String evidence, String message) { }

    /** A runtime implementation can correspond to several design-time variants (for example scheduled/file consumers). */
    public record ComponentRef(String flow, String component) { }
    public record MappingChoice(ComponentRef component, List<String> variants) { }

    public record ObservedComponent(String name, String type, String implementation) { }
    public record Inventory(String name, String ikasanVersion, Map<String, List<ObservedComponent>> flows) { }

    /** Read the names and declared types even when no installed pack can render this application. */
    public static Inventory inventory(String moduleJson) throws StudioBuildException {
        try {
            JsonNode module = read(moduleJson);
            JsonNode flows = module.path("flows");
            if (!flows.isArray() || flows.size() > 1_000 || module.has("applicationPackageName"))
                throw problem("Supply runtime module metadata containing up to 1,000 flows.");
            Map<String, List<ObservedComponent>> result = new LinkedHashMap<>();
            for (JsonNode flow : flows) {
                String name = required(flow, "name");
                if (result.containsKey(name)) throw problem("Duplicate flow name: " + name);
                if (!flow.path("consumer").isObject() || !flow.path("flowElements").isArray())
                    throw problem("Flow " + name + ": consumer and flowElements are required.");
                result.put(name, componentsByName(flow, name).entrySet().stream()
                        .map(entry -> new ObservedComponent(entry.getKey(), entry.getValue().path("componentType").asText(""),
                                entry.getValue().path("implementingClass").asText("")))
                        .toList());
            }
            return new Inventory(required(module, "name"), module.path("ikasanVersion").asText(""),
                    Collections.unmodifiableMap(result));
        } catch (StudioBuildException failure) { throw failure; }
        catch (Exception failure) { throw new StudioBuildException("Cannot read the runtime module inventory.", failure); }
    }

    /** Runtime exports can also include an identical copy of the consumer in flowElements. */
    private static Map<String, JsonNode> componentsByName(JsonNode input, String flowName) throws StudioBuildException {
        Map<String, JsonNode> components = new LinkedHashMap<>();
        String consumer = required(input.get("consumer"), "componentName");
        components.put(consumer, input.get("consumer"));
        for (JsonNode element : input.path("flowElements")) {
            String name = required(element, "componentName");
            if (name.equals(consumer) && element.equals(input.get("consumer"))) continue;
            if (components.putIfAbsent(name, element) != null) throw problem("Flow " + flowName + ": duplicate component " + name);
            if (components.size() > 500) throw problem("Flow " + flowName + ": import at most 500 components per flow.");
        }
        return components;
    }

    public record PackRecommendation(String pack, String sourceVersion, String targetVersion) {
        public boolean exact() { return sourceVersion.equals(targetVersion); }
    }

    /** Value-free inspection using the importer's actual matching rules; no input survives this call. */
    public static void diagnose(String moduleJson, String configurationJson, String pack,
                                RuntimeImportReport report) {
        report.pack(pack);
        report.inspect(moduleJson, configurationJson);
        report.stage(Stage.MATCHING);
        try {
            report.revision(ComponentLibrary.getMetaPackManifest(pack).packVersion());
            JsonNode root = read(moduleJson);
            if (!root.path("flows").isArray() || root.path("flows").size() > 1000) return;
            Map<String, JsonNode> configs = configurationJson.isBlank() ? Map.of() : configurations(read(configurationJson));
            int f = 0;
            for (JsonNode flow : root.path("flows")) {
                f++;
                LinkedHashMap<String,JsonNode> nodes = new LinkedHashMap<>();
                if (flow.path("consumer").isObject()) nodes.put(flow.path("consumer").path("componentName").asText(), flow.path("consumer"));
                for (JsonNode node : flow.path("flowElements")) {
                    if (nodes.size() > 500) break;
                    nodes.putIfAbsent(node.path("componentName").asText(), node);
                }
                int c = 0;
                for (JsonNode raw : nodes.values()) {
                    String location = "F" + f + "/C" + ++c;
                    List<ComponentMeta> candidates = exactCandidates(raw, pack);
                    ComponentMeta meta;
                    try { meta = resolve(raw, pack, null, configs); }
                    catch (StudioBuildException ambiguous) {
                        report.issue(location, candidates.size() > 1 ? "VARIANT_CLARIFICATION_REQUIRED" : "COMPONENT_MAPPING_UNAVAILABLE");
                        continue;
                    }
                    if (candidates.isEmpty()) report.issue(location, "CUSTOM_IMPLEMENTATION_AND_WIRING_REQUIRED");
                    else {
                        report.matched();
                        report.publicContext(location, meta.getImplementingClass(), null);
                    }
                    String id = raw.path("configurationId").asText("");
                    JsonNode config = configs.get(id);
                    if (config == null) {
                        if (!id.isBlank()) report.issue(location, "CONFIGURATION_NOT_SUPPLIED");
                        continue;
                    }
                    boolean matchingClass = config.path("implementingClass").asText().equals(configurationClass(meta));
                    if (!matchingClass) report.issue(location, "CONFIGURATION_CLASS_MISMATCH");
                    int p = 0;
                    for (JsonNode parameter : config.path("parameters")) {
                        p++;
                        JsonNode value = parameter.get("value");
                        if (value == null || value.isNull()) continue;
                        String name = parameter.path("name").asText();
                        String mapped = meta.runtimeConfigurationProperty(name);
                        ComponentPropertyMeta property = mapped == null ? null : meta.getAllowableProperties().get(mapped);
                        if (matchingClass && property != null && compatible(value, property.getPropertyDataType())) continue;
                        if (matchingClass && value.equals(meta.getRuntimeConfigurationDefaults().get(name))) continue;
                        String field = location + "/P" + p;
                        if (property != null && !candidates.isEmpty()) report.publicContext(field, meta.getImplementingClass(), mapped);
                        if (!matchingClass) continue; // The class issue already explains why its fields were not applied.
                        if (property == null) report.issue(field, "CONFIGURATION_PROPERTY_UNMAPPED");
                        else report.issue(field, "CONFIGURATION_TYPE_" + actualType(value, property.getPropertyDataType())
                                + "_EXPECTED_" + expectedType(property.getPropertyDataType()));
                    }
                }
            }
        } catch (Exception failure) { report.failure(failure); }
    }

    private static String actualType(JsonNode value, Class<?> expected) {
        if (expected == List.class && value.isArray()) return "NON_STRING_LIST_ENTRIES";
        if (expected == Map.class && value.isObject()) return "NON_STRING_MAP_VALUES";
        if ((expected == Integer.class || expected == int.class || expected == Long.class || expected == long.class) && value.isNumber()) {
            if (!value.isIntegralNumber()) return "FRACTIONAL_NUMBER";
            if ((expected == Integer.class || expected == int.class) && !value.canConvertToInt()
                    || (expected == Long.class || expected == long.class) && !value.canConvertToLong()) return "INTEGER_OUT_OF_RANGE";
        }
        return value.getNodeType().name();
    }

    private static String expectedType(Class<?> type) {
        if (type == String.class) return "STRING";
        if (type == Boolean.class || type == boolean.class) return "BOOLEAN";
        if (type == Integer.class || type == int.class || type == Long.class || type == long.class) return "INTEGER";
        if (type == List.class) return "STRING_LIST";
        if (type == Map.class) return "STRING_MAP";
        return "OTHER";
    }

    /** Reported runtime version only; parsing uses the same limits and duplicate-key rules as import. */
    public static String sourceVersion(String moduleJson) throws StudioBuildException {
        try { return read(moduleJson).path("ikasanVersion").asText(""); }
        catch (StudioBuildException failure) { throw failure; }
        catch (Exception failure) { throw new StudioBuildException("Cannot inspect the export's Ikasan version.", failure); }
    }

    /** Exact version first, otherwise the nearest newer stable release within the same major. */
    public static Optional<PackRecommendation> recommendPack(String moduleJson, List<String> packs)
            throws StudioBuildException {
        try {
            String source = sourceVersion(moduleJson);
            if (source.isBlank()) return Optional.empty();
            PackRecommendation nearest = null;
            for (String pack : packs) {
                String target = ComponentLibrary.getMetaPackManifest(pack).ikasanVersion();
                PackRecommendation candidate = new PackRecommendation(pack, source, target);
                if (candidate.exact()) return Optional.of(candidate);
                if (forwardRelease(source, target) && (nearest == null
                        || compareRelease(target, nearest.targetVersion()) < 0)) nearest = candidate;
            }
            return Optional.ofNullable(nearest);
        } catch (StudioBuildException failure) { throw failure; }
        catch (Exception failure) { throw new StudioBuildException("Cannot inspect the export's Ikasan version.", failure); }
    }

    private static boolean forwardRelease(String source, String target) {
        if (!source.matches("[0-9]+\\.[0-9]+\\.[0-9]+(?:-SNAPSHOT)?")
                || !target.matches("[0-9]+\\.[0-9]+\\.[0-9]+")) return false;
        String base = source.replaceFirst("-SNAPSHOT$", "");
        return new BigInteger(base.split("\\.")[0]).equals(
                new BigInteger(target.split("\\.")[0])) && compareRelease(target, base) >= 0;
    }

    private static int compareRelease(String first, String second) {
        String[] left = first.split("\\."), right = second.split("\\.");
        for (int i = 0; i < 3; i++) {
            int comparison = new BigInteger(left[i]).compareTo(new BigInteger(right[i]));
            if (comparison != 0) return comparison;
        }
        return 0;
    }

    /** Topology-only inspection retains clarification when configuration evidence is unavailable. */
    public static List<MappingChoice> mappingChoices(String moduleJson, String pack) throws StudioBuildException {
        return mappingChoices(moduleJson, "", pack);
    }

    /** Only a configuration ID linked to exactly one pack-declared configuration class resolves a shared runtime class. */
    public static List<MappingChoice> mappingChoices(String moduleJson, String configurationJson, String pack)
            throws StudioBuildException {
        try {
            JsonNode root = read(moduleJson);
            Map<String, JsonNode> configs = configurationJson == null || configurationJson.isBlank()
                    ? Map.of() : configurations(read(configurationJson));
            List<MappingChoice> choices = new ArrayList<>();
            Set<ComponentRef> seen = new HashSet<>();
            for (JsonNode flow : root.path("flows")) {
                List<JsonNode> elements = new ArrayList<>();
                elements.add(flow.path("consumer"));
                flow.path("flowElements").forEach(elements::add);
                for (JsonNode element : elements) {
                    ComponentRef ref = new ComponentRef(required(flow, "name"), required(element, "componentName"));
                    if (!seen.add(ref)) continue;
                    List<ComponentMeta> candidates = exactCandidates(element, pack);
                    if (candidates.size() > 1 && inferredVariant(element, configs, candidates) == null) choices.add(new MappingChoice(ref, candidates.stream().map(ComponentMeta::getName).sorted().toList()));
                }
            }
            return List.copyOf(choices);
        } catch (StudioBuildException e) { throw e; }
        catch (Exception e) { throw new StudioBuildException("Cannot inspect Ikasan module metadata JSON.", e); }
    }

    public static Result convert(String moduleJson, String configurationJson, String pack, String packageName)
            throws StudioBuildException {
        return convert(moduleJson, configurationJson, pack, packageName, Map.of());
    }

    /**
     * Imports a module metadata object and an optional configuration object/array. The caller supplies
     * the design-time package and meta-pack because runtime exports do not reliably identify them.
     * Unsupported or ambiguous components and graphs fail before any project files are changed.
     */
    public static Result convert(String moduleJson, String configurationJson, String pack, String packageName,
                                 Map<ComponentRef, String> componentMappings) throws StudioBuildException {
        try {
            JsonNode raw = read(moduleJson);
            if (!(raw instanceof ObjectNode topology) || !topology.path("flows").isArray())
                throw problem("Expected an Ikasan module metadata object with a flows array.");
            if (topology.has("applicationPackageName"))
                throw problem("This is a Studio model. Use the Studio model import option.");
            if (packageName == null || !SourceVersion.isName(packageName))
                throw problem("Supply a valid application Java package.");
            MetaPackManifest manifest = ComponentLibrary.getMetaPackManifest(pack);
            String runtimeVersion = topology.path("ikasanVersion").asText("");
            if (!runtimeVersion.isBlank() && !runtimeVersion.equals(manifest.ikasanVersion())
                    && !forwardRelease(runtimeVersion, manifest.ikasanVersion()))
                throw problem("The export uses Ikasan " + runtimeVersion + "; select its matching meta-pack or a newer stable release within the same major version. Downgrades and cross-major imports require a separate migration.");
            JsonNode configuration = configurationJson == null || configurationJson.isBlank()
                    ? JSON.createArrayNode() : read(configurationJson);
            Map<String, JsonNode> configurations = configurations(configuration);
            List<String> review = new ArrayList<>();
            List<ReviewItem> reviewItems = new ArrayList<>();
            if (!runtimeVersion.isBlank() && !runtimeVersion.equals(manifest.ikasanVersion()))
                review.add("Version upgrade: export Ikasan " + runtimeVersion + " imported using " + pack
                        + " (Ikasan " + manifest.ikasanVersion() + "). Generated dependencies target the newer release."
                        + " Review API/configuration differences and compile and test before starting flows; compatibility is not guaranteed.");
            if (runtimeVersion.isBlank()) review.add("The export has no ikasanVersion; verify the selected meta-pack against the original application.");
            Module base = new Module(pack);
            base.setName(required(topology, "name"));
            base.setApplicationPackageName(packageName);
            JsonNode port = topology.get("port");
            if (port != null && !port.isNull()) {
                String supplied = port.asText();
                if (!(port.isIntegralNumber() || port.isTextual()) || !supplied.matches("[0-9]{1,5}")
                        || Integer.parseInt(supplied) < 1 || Integer.parseInt(supplied) > 65535)
                    throw problem("The module metadata port must be an integer from 1 to 65535. Correct the export before importing.");
                base.setPort(Integer.toString(Integer.parseInt(supplied)));
            }
            base.defaultUnsetMandatoryProperties();
            if (port == null || port.isNull()) {
                review.add("Application HTTP port was not supplied in the module metadata. Verify Studio's default port "
                        + base.getPort() + " against the original application before running.");
            }
            if (base.getH2PortNumber() == null || base.getH2WebPortNumber() == null) {
                Set<String> usedPorts = new HashSet<>(); usedPorts.add(base.getPort());
                if (base.getH2PortNumber() != null) usedPorts.add(base.getH2PortNumber());
                if (base.getH2WebPortNumber() != null) usedPorts.add(base.getH2WebPortNumber());
                for (String key : List.of("h2DbPortNumber", "h2WebPortNumber")) if (base.getPropertyValue(key) == null) {
                    String fallback = Objects.toString(base.getComponentMeta().getMetadata(key).getDefaultValue(), "");
                    if (!fallback.matches("[0-9]{1,5}") || Integer.parseInt(fallback) < 1
                            || Integer.parseInt(fallback) > 65535 || !usedPorts.add(Integer.toString(Integer.parseInt(fallback))))
                        throw problem("H2 ports cannot be derived from HTTP port " + base.getPort() + " and this pack has no safe fallback. Supply explicit H2 ports in a Studio model import.");
                    base.setPropertyValue(key, fallback);
                }
                review.add("H2 ports could not be derived within 1–65535 from application HTTP port " + base.getPort()
                        + ". Using H2 database port " + base.getH2PortNumber() + " and web console port " + base.getH2WebPortNumber()
                        + " instead. Review these local ports before running.");
            }
            ObjectNode design = (ObjectNode) JSON.readTree(ComponentIO.toJson(base));
            // Runtime metadata supplies per-flow startup controls, not a module-wide default.
            // All imported flows receive an explicit setting below.
            design.put("flowStartupType", "MANUAL");
            if (topology.hasNonNull("description")) design.set("description", topology.get("description"));
            // Runtime module 'version' is the application's version, not Studio's meta-pack ID.
            ObjectNode source = design.putObject(SOURCE_FIELD);
            source.set("module", topology.deepCopy());
            source.set("configuration", configuration.deepCopy());
            ArrayNode flows = design.putArray("flows");
            if (topology.path("flows").size() > 1_000) throw problem("Import at most 1,000 flows in one module.");
            Set<String> names = new HashSet<>();
            Set<String> usedConfigurations = new HashSet<>();
            for (JsonNode flow : topology.path("flows")) {
                String name = required(flow, "name");
                if (!names.add(name)) throw problem("Duplicate flow name: " + name);
                flows.add(flow(flow, pack, configurations, usedConfigurations, review, componentMappings, reviewItems));
            }
            for (String id : configurations.keySet()) if (!usedConfigurations.contains(id))
                review.add("Configuration " + id + ": retained only; no supported component mapping applied (module, flow, invoker or unmatched resource).");
            source.set("review", JSON.valueToTree(review));
            String result = JSON.writerWithDefaultPrettyPrinter().writeValueAsString(design);
            Module validated = ComponentIO.validatePersistedModuleJson(result, "Ikasan runtime import", false);
            // Prove that Studio's tree representation has not lost or rewired runtime transitions.
            JsonNode roundTrip = JSON.readTree(ComponentIO.toValidatedModuleJson(validated));
            for (int i = 0; i < flows.size(); i++) {
                if (!edges(flows.get(i)).equals(edges(roundTrip.path("flows").get(i))))
                    throw problem("Flow " + flows.get(i).path("name").asText() + ": graph cannot be represented without changing transitions.");
            }
            return new Result(result, review, reviewItems);
        } catch (StudioBuildException e) {
            throw e;
        } catch (Exception e) {
            // Do not expose JSON excerpts or configuration values through parser exception text.
            throw new StudioBuildException("Cannot import Ikasan JSON. Check the document structure and selected meta-pack. No files were changed.", e);
        }
    }

    private static ObjectNode flow(JsonNode input, String pack, Map<String, JsonNode> configs,
                                   Set<String> used, List<String> review, Map<ComponentRef, String> mappings,
                                   List<ReviewItem> reviewItems) throws Exception {
        String flowName = required(input, "name");
        if (!input.path("consumer").isObject() || !input.path("flowElements").isArray()
                || !input.path("transitions").isArray()) throw problem("Flow " + flowName + ": consumer, flowElements and transitions are required.");
        Map<String, JsonNode> components = componentsByName(input, flowName);
        String consumer = required(input.get("consumer"), "componentName");
        Map<String, List<JsonNode>> outgoing = new LinkedHashMap<>();
        Map<String, Integer> incoming = new HashMap<>();
        Set<String> edgeKeys = new HashSet<>();
        for (JsonNode edge : input.path("transitions")) {
            String from = required(edge, "from"), to = required(edge, "to"), label = required(edge, "name");
            if (!components.containsKey(from) || !components.containsKey(to)) throw problem("Flow " + flowName + ": transition refers to a missing component.");
            if (!edgeKeys.add(from + "\u0000" + label) || incoming.merge(to, 1, Integer::sum) > 1 || to.equals(consumer))
                throw problem("Flow " + flowName + ": duplicate routes, joins or cycles require an explicit Studio mapping.");
            outgoing.computeIfAbsent(from, ignored -> new ArrayList<>()).add(edge);
        }
        Set<String> reached = new HashSet<>();
        Deque<String> pending = new ArrayDeque<>();
        pending.add(consumer);
        while (!pending.isEmpty()) {
            String node = pending.removeFirst();
            if (!reached.add(node)) throw problem("Flow " + flowName + ": cyclic topology is unsupported.");
            for (JsonNode edge : outgoing.getOrDefault(node, List.of())) pending.add(required(edge, "to"));
        }
        if (reached.size() != components.size()) throw problem("Flow " + flowName + ": disconnected components are not imported silently.");
        JsonNode declaredStartup = input.get("flowStartupType");
        String startup;
        if (declaredStartup == null || declaredStartup.isNull()) {
            startup = "MANUAL";
            review.add("Flow '" + flowName + "': startup type was not supplied. Imported as MANUAL; verify the original startup setting before running.");
        } else if (declaredStartup.isTextual()
                && Set.of("AUTOMATIC", "MANUAL", "DISABLED").contains(declaredStartup.textValue())) {
            startup = declaredStartup.textValue();
        } else {
            throw problem("Flow '" + flowName + "': unrecognised startup type. Expected AUTOMATIC, MANUAL or DISABLED; correct the export before importing.");
        }
        ObjectNode result = JSON.createObjectNode().put("name", flowName).put("flowStartupType", startup);
        if (input.hasNonNull("configurationId")) result.set("configurationId", input.get("configurationId"));
        result.set("transitions", input.get("transitions").deepCopy());
        ArrayNode elements = result.putArray("flowElements");
        for (Entry<String,JsonNode> entry : components.entrySet()) {
            JsonNode raw = entry.getValue();
            ComponentRef ref = new ComponentRef(flowName, entry.getKey());
            ComponentMeta meta = resolve(raw, pack, mappings.get(ref), configs);
            if (!mappings.containsKey(ref) && exactCandidates(raw, pack).size() > 1) {
                String message = flowName + " → " + entry.getKey() + ": inferred variant " + meta.getName()
                        + " from its linked configuration class " + configurationClass(meta)
                        + ". Review the original message-provider wiring before running.";
                review.add(message);
                reviewItems.add(new ReviewItem(ReviewKind.INFERRED_VARIANT, ref, meta.getName(), configurationClass(meta), message));
            }
            if (entry.getKey().equals(consumer) != meta.isConsumer()) throw problem("Flow " + flowName + ": invalid consumer placement.");
            List<JsonNode> routes = outgoing.getOrDefault(entry.getKey(), List.of());
            if (routes.size() > 1 && !meta.isRouter()) throw problem("Flow " + flowName + ": branching component is not a supported router.");
            ObjectNode target = JSON.createObjectNode();
            target.put("componentName", entry.getKey());
            target.put("componentType", meta.getComponentType());
            target.put("implementingClass", meta.getImplementingClass());
            if (meta.getAdditionalKey() != null) target.put("additionalKey", meta.getAdditionalKey());
            for (String key : List.of("description", "configurationId"))
                if (raw.hasNonNull(key)) target.set(key, raw.get(key));
            if (meta.isGeneratesUserImplementedClass()) {
                String implementation = required(raw, "implementingClass");
                boolean wrapped = meta.isUseImplementingClassInFactory();
                if (wrapped) {
                    String contract = meta.getVerificationImplementationContract();
                    if (contract == null || contract.isBlank() || contract.equals(meta.getImplementingClass()))
                        throw problem("Component " + entry.getKey() + ": the pack must declare a delegate implementation contract for its wrapper.");
                    implementation = contract;
                }
                target.put("userImplementedClassName", implementation);
                if (!meta.getAllowableProperties().containsKey("requiresStub"))
                    throw problem("Component " + entry.getKey() + ": the pack cannot preserve this existing implementation without generating a replacement.");
                target.put("requiresStub", false);
                for (String typeProperty : List.of("fromType", "toType")) {
                    if (meta.getAllowableProperties().containsKey(typeProperty)) target.put(typeProperty, "java.lang.Object");
                }
                String message = flowName + " → " + entry.getKey() + (wrapped
                        ? ": supply the original delegate implementing " + implementation + " for wrapper " + meta.getImplementingClass() + " and its Spring bean/wiring."
                        : ": supply existing implementation " + implementation + " and its Spring bean/wiring.");
                review.add(message);
                reviewItems.add(new ReviewItem(ReviewKind.IMPLEMENTATION, ref, implementation, "", message));
            }
            if (meta.isRouter()) {
                if (routes.stream().anyMatch(e -> e.path("name").asText().contains(",")))
                    throw problem("Flow " + flowName + ": route names containing commas cannot be represented by this pack.");
                target.put("routeNames", String.join(",", routes.stream().map(e -> e.path("name").asText()).toList()));
            }
            if (raw.path("decorators").isArray() && !raw.path("decorators").isEmpty())
                review.add(flowName + " → " + entry.getKey() + ": decorators retained in original metadata; configure equivalent Studio decorators manually.");
            String id = raw.path("configurationId").asText("");
            if (!id.isBlank()) {
                JsonNode config = configs.get(id);
                if (config == null) review.add(flowName + " → " + entry.getKey() + ": no configuration supplied for " + id + ".");
                else {
                    used.add(id);
                    applyConfiguration(target, config, meta, flowName, review, reviewItems);
                }
            }
            String inputTypeProperty = meta.getExpectedInputTypeProperty();
            ComponentPropertyMeta inputType = inputTypeProperty == null ? null : meta.getAllowableProperties().get(inputTypeProperty);
            if (inputType != null && inputType.isMandatory() && !target.hasNonNull(inputTypeProperty))
                review.add(flowName + " → " + entry.getKey() + ": supply " + inputTypeProperty
                        + " (the input Java class); runtime metadata does not include this builder setting.");
            if (entry.getKey().equals(consumer)) result.set("consumer", target); else elements.add(target);
        }
        return result;
    }

    private static List<ComponentMeta> exactCandidates(JsonNode raw, String pack) throws StudioBuildException {
        String type = required(raw, "componentType"), implementation = required(raw, "implementingClass");
        return ComponentLibrary.getPaletteComponentList(pack).stream()
                // Keep persisted Studio identities compatible; runtime identities are explicit pack declarations.
                .filter(m -> type.equals(m.getComponentType()) && (implementation.equals(m.getImplementingClass())
                        || implementation.equals(m.getRuntimeImplementingClass()))).toList();
    }

    private static ComponentMeta resolve(JsonNode raw, String pack, String selectedVariant,
                                         Map<String, JsonNode> configs) throws StudioBuildException {
        String type = required(raw, "componentType"), implementation = required(raw, "implementingClass");
        if (!SourceVersion.isName(implementation))
            throw problem("Component " + required(raw, "componentName") + ": implementingClass must be a Java class name.");
        List<ComponentMeta> candidates = exactCandidates(raw, pack);
        if (selectedVariant != null) {
            return candidates.stream().filter(m -> selectedVariant.equals(m.getName())).findFirst()
                    .orElseThrow(() -> problem("Selected variant does not match runtime component " + raw.path("componentName").asText()));
        }
        if (candidates.size() == 1) return candidates.get(0);
        if (candidates.size() > 1) {
            ComponentMeta inferred = inferredVariant(raw, configs, candidates);
            if (inferred != null) return inferred;
        }
        if (candidates.size() > 1) throw problem("Component " + required(raw, "componentName") + ": select a variant explicitly: "
                + String.join(", ", candidates.stream().map(ComponentMeta::getName).toList())
                + ". Runtime JSON does not identify all message-provider wiring.");
        candidates = ComponentLibrary.getPaletteComponentList(pack).stream().filter(m -> type.equals(m.getComponentType())
                && m.isGeneratesUserImplementedClass() && (m.isGeneric() || m.getAdditionalKey() == null)).toList();
        if (candidates.size() > 1) {
            List<ComponentMeta> genericContracts = candidates.stream().filter(m -> m.isGeneric()
                    || (type + ".Custom").equals(m.getImplementingClass())).toList();
            if (genericContracts.size() == 1) return genericContracts.get(0);
        }
        if (candidates.size() != 1) throw problem("Component " + required(raw, "componentName") + ": no unambiguous mapping for " + implementation + " in " + pack + ".");
        return candidates.get(0);
    }

    private static String configurationClass(ComponentMeta meta) {
        String declared = meta.getRuntimeConfigurationClass();
        ComponentPropertyMeta property = meta.getAllowableProperties().get("configuration");
        return declared != null ? declared : property == null ? null : property.getUsageDataType();
    }

    private static ComponentMeta inferredVariant(JsonNode raw, Map<String, JsonNode> configs,
                                                  List<ComponentMeta> candidates) {
        JsonNode config = configs.get(raw.path("configurationId").asText(""));
        if (config == null) return null;
        String type = config.path("implementingClass").asText("");
        if (type.isBlank()) return null;
        List<ComponentMeta> matches = candidates.stream().filter(candidate -> type.equals(configurationClass(candidate))).toList();
        // No guessing from names, cron expressions, parameter values, nearby records or Java class inheritance.
        return matches.size() == 1 ? matches.get(0) : null;
    }

    private static void applyConfiguration(ObjectNode target, JsonNode config, ComponentMeta meta,
                                           String flowName, List<String> review, List<ReviewItem> reviewItems) throws StudioBuildException {
        String configurationClass = configurationClass(meta);
        boolean matchingClass = config.path("implementingClass").asText().equals(configurationClass);
        List<String> unapplied = new ArrayList<>();
        for (JsonNode parameter : config.path("parameters")) {
            String name = required(parameter, "name");
            String studioProperty = meta.runtimeConfigurationProperty(name);
            ComponentPropertyMeta property = studioProperty == null ? null : meta.getAllowableProperties().get(studioProperty);
            JsonNode value = parameter.get("value");
            // Unset REST parameters are provenance, not work for the developer to resolve.
            if (value == null || value.isNull()) continue;
            if (matchingClass && studioProperty != null && property != null
                    && compatible(value, property.getPropertyDataType())) {
                target.set(studioProperty, value.deepCopy());
            } else if (!matchingClass || !value.equals(meta.getRuntimeConfigurationDefaults().get(name))) {
                // Match typed JSON against a default verified for this exact pack/component construction.
                // Unknown fields, changed defaults and mismatched configuration classes still need review.
                unapplied.add(name);
            }
        }
        if (!unapplied.isEmpty()) {
            String message = flowName + " → " + target.path("componentName").asText()
                + ": review configuration fields not applied: " + String.join(", ", unapplied)
                + ". Compare with the original configuration before running.";
            review.add(message);
            reviewItems.add(new ReviewItem(ReviewKind.CONFIGURATION,
                    new ComponentRef(flowName, target.path("componentName").asText()),
                    String.join(", ", unapplied.stream().sorted().toList()), "", message));
        }
    }

    private static boolean compatible(JsonNode value, Class<?> type) {
        if (StringCollectionValues.supports(type))
            return StringCollectionValues.compatible(type, value);
        if (type == String.class) return value.isTextual();
        if (type == Boolean.class || type == boolean.class) return value.isBoolean();
        if (type == Integer.class || type == int.class) return value.isIntegralNumber() && value.canConvertToInt();
        if (type == Long.class || type == long.class) return value.isIntegralNumber() && value.canConvertToLong();
        return false;
    }

    private static Map<String, JsonNode> configurations(JsonNode json) throws StudioBuildException {
        Map<String, JsonNode> result = new LinkedHashMap<>();
        Iterable<JsonNode> entries = json.isArray() ? json : List.of(json);
        for (JsonNode entry : entries) {
            String id = required(entry, "configurationId");
            if (!entry.path("parameters").isArray()) throw problem("Configuration " + id + ": parameters must be an array.");
            Set<String> names = new HashSet<>();
            for (JsonNode parameter : entry.get("parameters")) {
                if (!names.add(required(parameter, "name")))
                    throw problem("Configuration " + id + ": duplicate parameter.");
                // Ikasan REST uses NON_NULL serialization: an absent value is an unset parameter.
                // Keep the original record unchanged; applyConfiguration never applies absent/null values.
            }
            if (result.putIfAbsent(id, entry) != null) throw problem("Duplicate configurationId: " + id);
        }
        return result;
    }

    private static Set<JsonNode> edges(JsonNode flow) {
        Set<JsonNode> result = new HashSet<>();
        for (JsonNode edge : flow.path("transitions")) result.add(edge);
        return result;
    }

    private static JsonNode read(String input) throws Exception {
        if (input == null || input.length() > MAX_JSON_LENGTH) throw problem("Each import document must be at most 8 MiB of text.");
        if (input.startsWith("\uFEFF")) input = input.substring(1);
        try (JsonParser parser = JSON.createParser(input)) {
            JsonNode value = JSON.readTree(parser);
            if (value == null || parser.nextToken() != null) throw problem("Supply one JSON document per input.");
            return value;
        }
    }

    private static String required(JsonNode node, String field) throws StudioBuildException {
        if (node == null || !node.path(field).isTextual() || node.path(field).asText().isBlank())
            throw problem("Missing or invalid text field: " + field);
        return node.path(field).asText();
    }

    private static StudioBuildException problem(String message) { return new StudioBuildException(message); }
}
