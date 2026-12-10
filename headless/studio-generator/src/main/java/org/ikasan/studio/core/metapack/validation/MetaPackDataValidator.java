package org.ikasan.studio.core.metapack.validation;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map.Entry;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.loading.MetaPackResources;
import org.ikasan.studio.core.metapack.loading.ComponentDocumentation;
import java.io.IOException;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.metapack.model.ComponentPropertyMeta;
import org.ikasan.studio.core.metapack.model.ComponentTypeMeta;
import org.ikasan.studio.core.metapack.model.ConversionRecipeMeta;
import org.ikasan.studio.core.metapack.model.ExceptionActionMeta;
import org.ikasan.studio.core.metapack.model.ExceptionResolverMeta;

/** Structural and referential validation for the contents of a loaded meta-pack. */
final class MetaPackDataValidator {
    private static final Set<String> SUPPORTED_TYPES = Set.of(
            "Broker", "Consumer", "Converter", "Debug", "End Point", "Exception Resolver",
            "Filter", "Flow", "Module", "Producer", "Router", "Splitter", "Translator");
    private static final Pattern JAVA_IDENTIFIER = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*");
    // '$' already belongs to an identifier, including binary inner-class names. A separate
    // repeated '$' suffix makes matching ambiguous; possessive identifiers also avoid
    // backtracking through long names or deeply qualified names on invalid input.
    private static final Pattern JAVA_TYPE = Pattern.compile(
            "[A-Za-z_$][A-Za-z0-9_$]*+(?:\\.[A-Za-z_$][A-Za-z0-9_$]*+)*+"
                    + "(?:<.*>)?(?:\\[])?(?: \\(auto-converted\\))?");

    private MetaPackDataValidator() { }

    static void validate(String pack, String ikasanVersion, Map<String, ComponentMeta> components, int generatorApi) throws StudioBuildException {
        List<String> problems = new ArrayList<>();
        if (components == null || components.isEmpty()) {
            problems.add("library: contains no valid components");
        } else {
            validateContents(pack, "V" + ikasanVersion, components, problems, generatorApi);
        }
        if (!problems.isEmpty()) {
            throw new StudioBuildException("Meta-pack " + pack + " contains invalid metadata:\n - "
                    + String.join("\n - ", problems));
        }
    }

    private static void validateContents(String pack, String platform, Map<String, ComponentMeta> components, List<String> problems, int generatorApi) {
        Set<ComponentTypeMeta> checkedTypes = Collections.newSetFromMap(new IdentityHashMap<>());
        Map<Integer, String> paletteOrders = new HashMap<>();
        Map<String, String> identities = new HashMap<>();
        for (Map.Entry<String, ComponentMeta> entry : components.entrySet()) {
            ComponentMeta component = entry.getValue();
            String path = "component '" + entry.getKey() + "'";
            required(problems, path + ".name", component.getName());
            String paletteGroup = component.getPaletteGroup();
            if (paletteGroup != null) {
                if (generatorApi < 6) add(problems, path + ".paletteGroup", "requires generatorApiVersion 6");
                if (paletteGroup.isBlank() || !paletteGroup.equals(paletteGroup.strip()) || paletteGroup.length() > 80
                        || paletteGroup.codePoints().anyMatch(Character::isISOControl)) {
                    add(problems, path + ".paletteGroup", "must be a non-blank display label of at most 80 characters without control characters or surrounding whitespace");
                }
            }
            if (component.getDocumentation() != null) {
                if (generatorApi < 7) add(problems, path + ".documentation", "requires generatorApiVersion 7");
                else {
                    try { ComponentDocumentation.load(pack, component); }
                    catch (IOException invalid) { add(problems, path + ".documentation", invalid.getMessage()); }
                }
            }
            if (!Objects.equals(entry.getKey(), component.getName())) add(problems, path, "library key must equal component name");
            required(problems, path + ".componentType", component.getComponentType());
            if (component.getImplementingClass() == null) add(problems, path + ".implementingClass", "is required; use an empty string when intentionally absent");
            javaName(problems, path + ".implementingClass", component.getImplementingClass());
            method(problems, path + ".flowBuilderMethod", component.getFlowBuilderMethod());
            method(problems, path + ".ikasanComponentFactoryMethod", component.getIkasanComponentFactoryMethod());
            help(problems, path + ".helpText", component.getHelpText());
            url(problems, pack, path + ".webHelpURL", component.getWebHelpURL());
            javaName(problems, path + ".runtimeImplementingClass", component.getRuntimeImplementingClass());
            namespace(problems, platform, path + ".runtimeImplementingClass", component.getRuntimeImplementingClass());
            types(problems, path + ".expectedInputTypes", component.getExpectedInputTypes());
            type(problems, path + ".producedOutputType", component.getProducedOutputType());
            namespace(problems, platform, path + ".implementingClass", component.getImplementingClass());
            namespace(problems, platform, path + ".expectedInputTypes", component.getExpectedInputTypes());
            namespace(problems, platform, path + ".producedOutputType", component.getProducedOutputType());
            if (component.getRuntimeConfigurationMappings() == null) {
                add(problems, path + ".runtimeConfigurationMappings", "must be an object, not null");
            } else {
                Set<String> mappedProperties = new HashSet<>();
                for (Entry<String,String> mapping : component.getRuntimeConfigurationMappings().entrySet()) {
                    if (mapping.getKey() == null || !JAVA_IDENTIFIER.matcher(mapping.getKey()).matches()
                            || mapping.getValue() == null || mapping.getKey().equals(mapping.getValue())
                            || component.getRuntimeConfigurationProperties() == null
                            || !component.getRuntimeConfigurationProperties().contains(mapping.getValue())
                            || !mappedProperties.add(mapping.getValue()))
                        add(problems, path + ".runtimeConfigurationMappings", "must map differing REST names one-to-one to declared runtimeConfigurationProperties");
                }
                if (component.getRuntimeConfigurationProperties() != null
                        && component.getRuntimeConfigurationMappings().values().stream().allMatch(Objects::nonNull)) {
                    Set<String> names = new HashSet<>();
                    for (String property : component.getRuntimeConfigurationProperties())
                        if (!names.add(component.runtimeConfigurationName(property)))
                            add(problems, path + ".runtimeConfigurationMappings", "must not shadow an exact runtime parameter name");
                }
            }
            if (component.getLegacyPropertyAliases() == null) {
                add(problems, path + ".legacyPropertyAliases", "must be an object, not null");
            } else for (Entry<String,String> alias : component.getLegacyPropertyAliases().entrySet()) {
                Map<String,ComponentPropertyMeta> properties = component.getAllowableProperties();
                if (alias.getKey() == null || !JAVA_IDENTIFIER.matcher(alias.getKey()).matches()
                        || properties == null || properties.containsKey(alias.getKey())
                        || alias.getValue() == null || !properties.containsKey(alias.getValue()))
                    add(problems, path + ".legacyPropertyAliases", "must map historical names to existing canonical properties without shadowing properties or alias chains");
            }
            if (component.getRuntimeConfigurationDefaults() == null) {
                add(problems, path + ".runtimeConfigurationDefaults", "must be an object, not null");
            } else {
                for (Entry<String,JsonNode> entryDefault : component.getRuntimeConfigurationDefaults().entrySet()) {
                    if (entryDefault.getKey() == null || !JAVA_IDENTIFIER.matcher(entryDefault.getKey()).matches()
                            || entryDefault.getValue() == null || entryDefault.getValue().isNull())
                        add(problems, path + ".runtimeConfigurationDefaults", "requires parameter names and non-null JSON defaults");
                }
                if (!component.getRuntimeConfigurationDefaults().isEmpty()) {
                    ComponentPropertyMeta configuration = component.getAllowableProperties() == null ? null : component.getAllowableProperties().get("configuration");
                    if ((component.getRuntimeConfigurationClass() == null || component.getRuntimeConfigurationClass().isBlank())
                            && (configuration == null || configuration.getUsageDataType() == null || configuration.getUsageDataType().isBlank()))
                        add(problems, path + ".runtimeConfigurationDefaults", "requires runtimeConfigurationClass or the configuration property's usageDataType");
                }
            }
            if (component.getRuntimeConfigurationProperties() == null) {
                add(problems, path + ".runtimeConfigurationProperties", "must be an array, not null");
            } else if (!component.getRuntimeConfigurationProperties().isEmpty()) {
                ComponentPropertyMeta configuration = component.getAllowableProperties() == null ? null : component.getAllowableProperties().get("configuration");
                if ((component.getRuntimeConfigurationClass() == null || component.getRuntimeConfigurationClass().isBlank())
                        && (configuration == null || configuration.getUsageDataType() == null || configuration.getUsageDataType().isBlank()))
                    add(problems, path + ".runtimeConfigurationProperties", "requires runtimeConfigurationClass or the configuration property's usageDataType");
                javaName(problems, path + ".runtimeConfigurationClass", component.getRuntimeConfigurationClass());
                for (String name : component.getRuntimeConfigurationProperties()) {
                    ComponentPropertyMeta property = component.getAllowableProperties() == null ? null : component.getAllowableProperties().get(name);
                    if (property == null || !property.isSetterProperty() || property.isUserSuppliedClass()
                            || property.isReadOnlyProperty())
                        add(problems, path + ".runtimeConfigurationProperties", "must reference editable scalar or string-collection setter properties: " + name);
                }
            }
            if (component.getTestPayloadAdapter() != null && !component.getTestPayloadAdapter().isBlank()) {
                if (!ComponentMeta.FILE_TRANSFER_TEST_PAYLOAD_ADAPTER.equals(component.getTestPayloadAdapter())) {
                    add(problems, path + ".testPayloadAdapter", "has an unsupported adapter: " + component.getTestPayloadAdapter());
                } else if (!"org.ikasan.filetransfer.Payload".equals(component.getProducedOutputType())) {
                    add(problems, path + ".testPayloadAdapter", "requires producedOutputType org.ikasan.filetransfer.Payload");
                }
            }
            if (component.getEndpointKey() != null && !component.getEndpointKey().isBlank() && !components.containsKey(component.getEndpointKey())) {
                add(problems, path + ".endpointKey", "references unknown component " + component.getEndpointKey());
            }
            if (component.getEndpointTextKey() != null && !component.getEndpointTextKey().isBlank() && (component.getAllowableProperties() == null || !component.getAllowableProperties().containsKey(component.getEndpointTextKey()))) {
                add(problems, path + ".endpointTextKey", "references unknown property " + component.getEndpointTextKey());
            }
            if (component.getImportConfigurationClasses() != null) {
                for (String imported : component.getImportConfigurationClasses()) { javaName(problems, path + ".importConfigurationClasses", imported); namespace(problems, platform, path + ".importConfigurationClasses", imported); }
            }
            if (component.getImportResources() != null) {
                for (String imported : component.getImportResources()) if (imported == null || !imported.startsWith("classpath:")) add(problems, path + ".importResources", "must use a classpath: resource: " + imported);
            }

            ComponentTypeMeta category = component.getComponentTypeMeta();
            if (category == null) add(problems, path, "has no component category");
            else if (checkedTypes.add(category)) category(category, path, paletteOrders, problems, generatorApi);

            String identity = ComponentLibrary.getDeserialisationKey(component);
            String previous = identities.putIfAbsent(identity, component.getName());
            if (previous != null) add(problems, path, "duplicates deserialisation identity of '" + previous + "': " + identity);

            properties(pack, platform, component, path, problems, generatorApi);
            if (component instanceof ExceptionResolverMeta resolver
                    && resolver.getActionList() != null) {
                for (int i = 0; i < resolver.getActionList().size(); i++) {
                    ExceptionActionMeta action = resolver.getActionList().get(i);
                    if (action == null || action.getActionProperties() == null) continue;
                    for (Entry<String,ComponentPropertyMeta> property : action.getActionProperties().entrySet()) {
                        if (property.getValue() != null) validationRule(property.getValue(),
                                path + ".actionList[" + i + "].actionProperties." + property.getKey(), problems, generatorApi);
                    }
                }
            }
            recipes(pack, component, path, problems);
            if (category != null && !component.isEndpoint()) {
                resource(problems, path + ".smallIcon", component.getIconResourceDirectory() + "/small.png");
                resource(problems, path + ".normalIcon", component.getIconResourceDirectory() + "/normal.png");
            }
        }
    }

    private static void category(ComponentTypeMeta category, String owner, Map<Integer, String> orders,
                                 List<String> problems, int generatorApi) {
        String path = owner + " category";
        required(problems, path + ".componentShortType", category.getComponentShortType());

        if (category.getComponentShortType() != null && !SUPPORTED_TYPES.contains(category.getComponentShortType())) {
            add(problems, path + ".componentShortType", "unsupported value '" + category.getComponentShortType() + "'");
        }
        if (category.getPaletteDisplayOrder() != null) {
            String previous = orders.putIfAbsent(category.getPaletteDisplayOrder(), category.getComponentShortType());
            if (previous != null && !previous.equals(category.getComponentShortType())) {
                add(problems, path + ".paletteDisplayOrder", "duplicates " + category.getPaletteDisplayOrder() + " used by " + previous);
            }
        }
        help(problems, path + ".helpText", category.getHelpText());
        if (category.getAllowableProperties() != null) {
            for (Entry<String,ComponentPropertyMeta> property : category.getAllowableProperties().entrySet()) {
                if (property.getValue() != null) validationRule(property.getValue(),
                        path + ".allowableProperties." + property.getKey(), problems, generatorApi);
            }
        }
    }

    private static void validationRule(ComponentPropertyMeta property, String propertyPath,
                                       List<String> problems, int generatorApi) {
        if (property.getValidation() != null && !property.getValidation().isBlank()) {
            try {
                property.getValidationPattern();
            } catch (IllegalArgumentException e) {
                add(problems, propertyPath + ".validation", "unsupported RE2/J validation expression: " + e.getMessage()
                        + ". Use RE2/J syntax without lookaround, backreferences or possessive quantifiers; use validationKind JAVA_PACKAGE for Java package names.");
            }
        }
        if (property.getValidationKind() != null && !property.getValidationKind().isBlank() && generatorApi < 2)
            add(problems, propertyPath + ".validationKind", "requires generatorApiVersion 2 in metapack.json");
        if (property.getValidationKind() != null && !property.getValidationKind().isBlank()
                && !ComponentPropertyMeta.JAVA_PACKAGE.equals(property.getValidationKind()))
            add(problems, propertyPath + ".validationKind", "unsupported rule; supported value is JAVA_PACKAGE");
    }

    private static void properties(String pack, String platform, ComponentMeta component, String path, List<String> problems, int generatorApi) {
        Map<String, ComponentPropertyMeta> properties = component.getAllowableProperties();
        if (properties == null) { add(problems, path + ".allowableProperties", "is required"); return; }
        Map<String, String> displayOrders = new HashMap<>();
        for (Map.Entry<String, ComponentPropertyMeta> entry : properties.entrySet()) {
            ComponentPropertyMeta property = entry.getValue();
            String propertyPath = path + ".allowableProperties." + entry.getKey();
            if (property == null) { add(problems, propertyPath, "must be an object"); continue; }
            required(problems, propertyPath + ".propertyName", property.getPropertyName());
            if (!entry.getKey().equals(property.getPropertyName())) add(problems, propertyPath + ".propertyName", "must equal JSON key '" + entry.getKey() + "'");
            help(problems, propertyPath + ".helpText", property.getHelpText());
            method(problems, propertyPath + ".setterMethod", property.getSetterMethod());
            type(problems, propertyPath + ".usageDataType", property.getUsageDataType());
            namespace(problems, platform, propertyPath + ".usageDataType", property.getUsageDataType());
            validationRule(property, propertyPath, problems, generatorApi);
            references(properties, propertyPath + ".mandatoryUnlessAnyOf", property.getMandatoryUnlessAnyOf(), problems);
            references(properties, propertyPath + ".mandatoryIfTrue",
                    property.getMandatoryIfTrue() == null ? List.of() : List.of(property.getMandatoryIfTrue()), problems);
            if (property.getPropertyDisplayOrder() != 0) {
                String section = property.isMandatory() ? "mandatory:" + Objects.toString(property.getMandatorySectionHeading(), "")
                        : "optional:" + Objects.toString(property.getPropertyGroup(), "");
                String order = section + ":" + property.getPropertyDisplayOrder();
                String previous = displayOrders.putIfAbsent(order, entry.getKey());
                if (previous != null) add(problems, propertyPath + ".propertyDisplayOrder",
                        "duplicates " + property.getPropertyDisplayOrder() + " in the same section as '" + previous + "'");
            }
            template(problems, pack, propertyPath, property.getUserImplementClassFtlTemplate());
        }
        if (component.getExpectedInputTypeProperty() != null && !component.getExpectedInputTypeProperty().isBlank()
                && !properties.containsKey(component.getExpectedInputTypeProperty())) {
            add(problems, path + ".expectedInputTypeProperty", "references unknown property '" + component.getExpectedInputTypeProperty() + "'");
        }
        references(properties, path + ".outputTypeInvalidatedByProperties",
                component.getOutputTypeInvalidatedByProperties(), problems);
    }

    private static void recipes(String pack, ComponentMeta component, String path, List<String> problems) {
        List<ConversionRecipeMeta> conversionRecipes = component.getConversionRecipes();
        if (conversionRecipes == null) return;
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < conversionRecipes.size(); i++) {
            ConversionRecipeMeta recipe = conversionRecipes.get(i);
            String recipePath = path + ".conversionRecipes[" + i + "]";
            required(problems, recipePath + ".id", recipe.getId());
            required(problems, recipePath + ".displayName", recipe.getDisplayName());
            required(problems, recipePath + ".sourceType", recipe.getSourceType());
            required(problems, recipePath + ".targetType", recipe.getTargetType());
            required(problems, recipePath + ".template", recipe.getTemplate());
            required(problems, recipePath + ".helpText", recipe.getHelpText());
            type(problems, recipePath + ".sourceType", recipe.getSourceType());
            type(problems, recipePath + ".targetType", recipe.getTargetType());
            help(problems, recipePath + ".helpText", recipe.getHelpText());
            if (recipe.getId() != null && !ids.add(recipe.getId())) add(problems, recipePath + ".id", "is duplicated");
            template(problems, pack, recipePath, recipe.getTemplate());
            if (recipe.getExtractionTemplate() != null || recipe.getConstructionTemplate() != null) {
                required(problems, recipePath + ".extractionTemplate", recipe.getExtractionTemplate());
                required(problems, recipePath + ".constructionTemplate", recipe.getConstructionTemplate());
                template(problems, pack, recipePath, recipe.getExtractionTemplate());
                template(problems, pack, recipePath, recipe.getConstructionTemplate());
            }
            references(component.getAllowableProperties(), recipePath + ".configurationProperties",
                    recipe.getConfigurationProperties(), problems);
        }
    }

    private static void references(Map<String, ComponentPropertyMeta> properties, String path,
                                   List<String> references, List<String> problems) {
        if (references == null) return;
        for (String reference : references) {
            if (reference == null || reference.isBlank() || !properties.containsKey(reference)) {
                add(problems, path, "references unknown property '" + reference + "'");
            }
        }
    }

    private static void template(List<String> problems, String pack, String path, String name) {
        if (name == null || name.isBlank() || !pack.matches("V\\d.*")) return;
        String base = "studio/metapack/" + pack + "/templates/org/ikasan/studio/generator/";
        String localised = name.endsWith(".ftl") ? name.substring(0, name.length() - 4) + "_en.ftl" : name;
        if (missing(base + name) && missing(base + localised)) add(problems, path + ".template", "missing '" + name + "'");
    }

    private static void types(List<String> problems, String path, String values) {
        if (values == null || values.isBlank()) return;
        for (String value : values.split(",")) type(problems, path, value.trim());
    }

    private static void type(List<String> problems, String path, String value) {
        if (value == null || value.isBlank() || Set.of("classLiteral", "configurationDefined").contains(value)) return;
        if (!JAVA_TYPE.matcher(value).matches()) add(problems, path, "invalid Java type declaration '" + value + "'");
    }

    private static void javaName(List<String> problems, String path, String value) {
        if (value != null && !value.isBlank() && !JAVA_TYPE.matcher(value).matches()) add(problems, path, "invalid qualified Java name '" + value + "'");
    }

    private static void method(List<String> problems, String path, String value) {
        if (value != null && !value.isBlank() && !JAVA_IDENTIFIER.matcher(value).matches()) add(problems, path, "invalid Java method name '" + value + "'");
    }

    private static void help(List<String> problems, String path, String value) {
        if (value == null || value.isBlank()) return;
        long starts = value.chars().filter(character -> character == '<').count();
        long ends = value.chars().filter(character -> character == '>').count();
        if (starts != ends) add(problems, path, "contains an unclosed HTML tag");
    }

    private static void url(List<String> problems, String pack, String path, String value) {
        if (value == null || value.isBlank() || "Readme.md".equals(value)) return;
        try {
            URI uri = new URI(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) add(problems, path, "must be an absolute HTTPS URL");
            String release = pack.startsWith("V") ? pack.substring(1) : pack;
            if (pack.matches("V\\d.*") && "github.com".equalsIgnoreCase(uri.getHost()) && value.contains("/ikasanEIP/ikasan/blob/")
                    && !value.contains("/blob/ikasaneip-" + release + "/")
                    && !isPinnedDevelopmentHelp(pack, uri.getPath())) {
                add(problems, path, "must reference the exact Ikasan tag ikasaneip-" + release);
            }
        } catch (URISyntaxException e) { add(problems, path, "invalid URL: " + e.getMessage()); }
    }

    // Snapshot releases have no immutable release tag yet. Permit a full source commit,
    // never a moving branch or short SHA; released packs still require their exact tag.
    static boolean isPinnedDevelopmentHelp(String pack, String path) {
        return pack.endsWith("-SNAPSHOT") && path != null
                && path.matches("/ikasanEIP/ikasan/blob/[0-9a-f]{40}/.+");
    }

    private static void namespace(List<String> problems, String pack, String path, String value) {
        if (value == null) return;
        if ((pack.startsWith("V4") || pack.startsWith("V5")) && (value.contains("javax.jms") || value.contains("javax.resource") || value.contains("javax.xml.bind")))
            add(problems, path, "uses a pre-Jakarta class in an Ikasan 4/5 meta-pack: " + value);
        if (pack.startsWith("V3") && (value.contains("jakarta.jms") || value.contains("jakarta.resource") || value.contains("jakarta.xml.bind")))
            add(problems, path, "uses a Jakarta class in an Ikasan 3 meta-pack: " + value);
    }

    private static void resource(List<String> problems, String path, String resource) {
        if (missing(resource)) add(problems, path, "missing resource '" + resource + "'");
    }

    private static boolean missing(String resource) {
        return resource == null || resource.startsWith("null/")
                || MetaPackResources.resource(resource) == null;
    }

    private static void required(List<String> problems, String path, String value) {
        if (value == null || value.isBlank()) add(problems, path, "is required");
    }

    private static void add(List<String> problems, String path, String message) {
        problems.add(path + ": " + message);
    }
}
