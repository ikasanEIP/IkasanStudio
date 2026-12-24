package org.ikasan.studio.core.metapack.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import lombok.*;
import lombok.Builder.Default;
import lombok.NonNull;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;
import org.apache.maven.model.Dependency;
import org.ikasan.studio.core.model.ikasan.instance.ComponentProperty;

/**
 * See Readme.md for a description of the meta-pack and how it is used.
 * -
 * This class holds the metadata for an Ikasan component e.g. an email producer, ftp consumer.
 * -
 * The purpose of this metadata is to describe the component e.g.
 * * what does it do (help text),
 * * is it a component that is used at the start / end of a flow or within the body of the flow,
 * * what jars are required when this component is used,
 * * what properties does it have.
 * -
 * This metadata is populated from the meta-pack, so there will be an instance of this class
 * - for each component
 * -   for each version of Ikasan supported by the plugin.
 * -
 * These classes are used to generate the Java code, help the user fill in the correct details for each component, help the UI
 * to display the component and provide validation for the use of the component in a flow or on the visualiser.
 */
@Getter
@Setter
@SuperBuilder(toBuilder = true)
@Jacksonized
@AllArgsConstructor
@EqualsAndHashCode
public class ComponentMeta implements IkasanMeta {

    // Essential Ikasan Components
    public static final String COMSUMER_TYPE = "Consumer";
    public static final String ROUTER_TYPE = "Router";
    public static final String FILTER_TYPE = "Filter";
    public static final String TRANSLATOR_TYPE = "Translator";
    public static final String END_POINT_TYPE = "End Point";
    public static final String FLOW_TYPE = "Flow";
    public static final String MODULE_TYPE = "Module";
    public static final String PRODUCER_TYPE = "Producer";
    public static final String EXCEPTION_RESOLVER_TYPE = "Exception Resolver";
    public static final String GENERIC_KEY = "Generic";  // This component is a generic component i.e. the user will supply the class implementing the interface of this component type
    public static final String DEBUG_KEY = "DebugTransition";
    public static final String DEBUG_FLOW_EVENT_KEY = "DebugFlowEvent";
    // Shared by every "time event" consumer (Scheduled/FTP/SFTP/Local File Consumer) - see isTimeEventConsumer().
    public static final String SCHEDULED_CONSUMER_IMPLEMENTING_CLASS = "org.ikasan.component.endpoint.quartz.consumer.ScheduledConsumer";
    // See producesFileListPayload().
    public static final String FILE_LIST_TYPE = "java.util.List<java.io.File>";
    public static final String FILE_TRANSFER_TEST_PAYLOAD_ADAPTER = "ikasan-file-transfer-payload";
    // See isSelfGeneratingConsumer().
    public static final String EVENT_GENERATING_CONSUMER_IMPLEMENTING_CLASS = "org.ikasan.component.endpoint.consumer.EventGeneratingConsumer";
    // See supportsTestMailServer().
    public static final String EMAIL_PRODUCER_IMPLEMENTING_CLASS = "org.ikasan.component.endpoint.email.producer.EmailProducer";

    private static final String DEFAULT_README = "Readme.md";

    public static final String ADDITIONAL_KEY = "additionalKey";
    public static final String COMPONENT_TYPE_KEY = "componentType";
    public static final String CONFIGURATION_ID_KEY = "configurationId";
    public static final String CONFIGURABLE_KEY = "configurable";
    public static final String DECORATORS_KEY = "decorators";
    public static final String EXCEPTION_RESOLVER_KEY = "exceptionResolver";
    public static final String HELP_TEXT_KEY = "helpText";
    public static final String IMPLEMENTING_CLASS_KEY = "implementingClass";
    public static final String NAME_KEY = "name";
    public static final String TYPE_KEY = "type";
    public static final String EXCEPTIONS_CAUGHT_KEY = "exceptionsCaught";
    public static final String CAUSE_CLASS_KEY = "causeClass";
    public static final String DIRECT_CAUSE_ONLY_KEY = "directCauseOnly";
    public static final String ACTION_KEY = "action";
    public static final String ACTION_PROPERTIES_KEY = "actionProperties";

    // These fields map directly onto the values in component-meta_en_GB.json
    // DO NOT RENAME !!
    @NonNull
    private String name;                            // Name of the component e.g. Email Producer, FTP Consumer
    private String documentation;                  // Optional component-relative Markdown file (API 7).
    private String paletteGroup;                    // Optional pack-defined palette filter label; absent means Core.
    private String additionalKey;                   // only used by components where componentType + implementingClass are not unique e.g. Local File Consumer, or to indicate the component is Generic
    @Builder.Default                                // The list of properties that this component is allowed to have e.g. 'name', 'port', 'url', these will be added to ComponentTypeMeta allowableProperties
    private Map<String, ComponentPropertyMeta> allowableProperties = new LinkedHashMap<>();
    private String componentType;                   // The type can be that of the group type (see componentTypeMeta) or a type specific to this component.
    @JsonIgnore
    private ComponentTypeMeta componentTypeMeta;    // The meta associated with the component type from the metapack, e.g. broker, producer, consumer, router, etc.
    private String endpointKey;                     // Implies this component is not an endpoint, but has an endpoint, the name of which is endpointtKey
    private String endpointTextKey;                 // The name of the property in the real component that the endpoint will display as text e.g. queuename
    private String flowBuilderMethod;               // used by ftl to invoke the correct flow builder method for this component
    private boolean generatesUserImplementedClass;  // If true, the component will generate a user-implemented class, e.g. a custom filter or transformer.
    private String helpText;                        // The help text for this component, used in the component properties' dialog.
    private String ikasanComponentFactoryMethod;    // used by ftl to invoke the correct factory method for this component
    private String implementingClass;               // e.g. org.ikasan.spec.component.filter.Filter.Custom - required, but see
                                                      // MetaPackDataValidator: use an empty string when intentionally absent, not null
    private String expectedInputTypes;              // Optional: one, or several comma-separated, fully-qualified types (or simple names
                                                      // e.g. "List") this component's incoming payload is expected to be assignable to - e.g.
                                                      // Default List Splitter expects "java.util.List"; Spring JMS Producer expects one of
                                                      // "java.lang.String, byte[], java.util.Map, java.io.Serializable" (Spring's JmsTemplate
                                                      // default MessageConverter's actual accepted set). A single value with no comma behaves
                                                      // exactly as before - this field only grew a "one of several" meaning, not a new field,
                                                      // deliberately: functionality here is driven by metadata shape, not new schema growth.
                                                      // Used for components with no user-configurable input type of their own - see
                                                      // expectedInputTypeProperty below for components that do. Drives a best-effort canvas warning
                                                      // (see FlowElement#getUpstreamTypeMismatchWarning) when the nearest upstream component's
                                                      // declared 'toType' clearly doesn't match any candidate - absent (both this and
                                                      // expectedInputTypeProperty apply their own fallbacks) means no check is attempted for this
                                                      // component.
    private String expectedInputTypeProperty;        // Optional: names which of THIS component's own properties declares its expected input
                                                      // type, for components (Converter, Broker, Splitter, Filter, Router, Producer, ...) whose
                                                      // expected input type is user-configurable rather than fixed. Defaults to 'fromType' when
                                                      // absent, since that is the overwhelming convention - only needed where a component uses a
                                                      // differently-named property for the same purpose (e.g. Object To XML String Converter's
                                                      // 'objectClass'). See FlowElement#getUpstreamTypeMismatchWarning.
    private String producedOutputType;               // A fixed, fully-qualified type this component hands downstream as the payload, for
                                                      // components with no 'toType' property of their own to hold a user-configured answer -
                                                      // e.g. Local File Consumer produces "java.util.List<java.io.File>" (see its default
                                                      // messageProvider, FileMessageProvider), Object To XML String Converter produces
                                                      // "java.lang.String". Consumers are the main users of this (they have no 'toType' at all,
                                                      // since nothing flows into them to transform), but any component whose real output type is
                                                      // fixed rather than user-configurable can use it. Absent means either the component is
                                                      // generic (isGeneric() - depends entirely on the user's own implementation), genuinely
                                                      // configuration-dependent (e.g. the base Scheduled Consumer's messageProvider), or its real
                                                      // output genuinely isn't captured anywhere in Studio's metadata (e.g. Default List
                                                      // Splitter's output is whichever type was inside the incoming list). See
                                                      // FlowElement#getEffectiveOutputTypeDescription.
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private List<String> outputTypeInvalidatedByProperties = List.of();
                                                      // Optional names of configuration properties which, when set, mean producedOutputType
                                                      // is no longer authoritative. For example, Scheduled Consumer normally emits Quartz's
                                                      // JobExecutionContext, but a custom messageProvider determines a different output type.
                                                      // Keeping this declarative avoids component-specific checks in the type-warning engine.
    @Builder.Default
    private List<ConversionRecipeMeta> conversionRecipes = List.of();
    private boolean routesToMultipleTargets;         // Router only: true if route() may return more than one target in a single
                                                      // invocation and so needs a List<String> return type (e.g. Multi Recipient Router) -
                                                      // false (the default) for routers whose route() returns a single String (e.g. Single
                                                      // Recipient Router). Drives routerTemplate_en.ftl's generated method shape - see there.
    private String flowTestInputMode;                // Optional input strategy: self-generating, sample-submission or scheduled-context.
    @Builder.Default
    @JsonSetter(nulls = Nulls.SKIP)
    private List<String> flowTestInputModeInvalidatedByProperties = List.of();
    @Builder.Default
    @JsonSetter(nulls = Nulls.SKIP)
    private List<String> flowTestExpectedInitialOutputs = List.of(); // Ordered text samples for the default self-generating provider.
    private boolean flowTestPassThroughFilter;       // Filter always forwards input: safe to include in a linear test path.
    private String flowTestDeliveryStrategy; // none, file, ftp, sftp or smtp; absent preserves legacy pack behaviour.
    private List<List<String>> flowTestRecipientProperties; // Alternative setters per recipient group.
    private boolean flowTestFileDelivery;            // Producer delivers files: offer receiver-side filesystem assertions.
    private boolean flowTestObservationOnly;          // Discard sinks only: invocation has no external delivery/content contract.
    /** Studio properties with verified runtime configuration bindings; names match unless explicitly mapped. */
    @Default
    @JsonSetter(nulls = Nulls.SKIP)
    private List<String> runtimeConfigurationProperties = List.of();
    /** Optional runtime configuration type when no user-supplied configuration property is exposed. */
    private String runtimeConfigurationClass;
    /** Concrete class exported by a running module when the saved Studio identity differs. */
    private String runtimeImplementingClass;
    /** REST parameter name to Studio property, declared only where names differ. */
    @Builder.Default
    @JsonSetter(nulls = Nulls.SKIP)
    private Map<String, String> runtimeConfigurationMappings = Map.of();

    @JsonIgnore
    public String runtimeConfigurationProperty(String runtimeName) {
        String mapped = runtimeConfigurationMappings.get(runtimeName);
        if (mapped != null) return mapped;
        return runtimeConfigurationProperties.contains(runtimeName)
                && !runtimeConfigurationMappings.containsValue(runtimeName) ? runtimeName : null;
    }

    @JsonIgnore
    public String runtimeConfigurationName(String studioProperty) {
        return runtimeConfigurationMappings.entrySet().stream()
                .filter(entry -> entry.getValue().equals(studioProperty)).map(Map.Entry::getKey)
                .findFirst().orElse(studioProperty);
    }

    /** Historical Studio property names accepted on load; saved models use the canonical target names. */
    @Builder.Default
    @JsonSetter(nulls = Nulls.SKIP)
    private Map<String, String> legacyPropertyAliases = Map.of();
    /** Verified defaults of the generated runtime construction; used only to omit redundant import review items. */
    @Builder.Default
    @JsonSetter(nulls = Nulls.SKIP)
    private Map<String, JsonNode> runtimeConfigurationDefaults = Map.of();
    private String testPayloadAdapter;               // Optional metadata-driven adapter used by Send Test Message to construct an interface-based payload.
    private boolean isFileBasedConsumer;             // Consumer only: true if the payload it deals in is file content/a file path rather
                                                      // than a message (e.g. FTP/SFTP/Local File/Generic Consumer) - drives the canvas's
                                                      // file-flavoured Send Test Message badge, see IkasanFlowRouteViewHandler.
    private boolean isEndpoint;                     // Is this component an endpoint e.g. DB endpoint, sftp location
    private boolean isInternalEndpoint;             // This endpoint is internal to the flow
    @JsonSetter(nulls = Nulls.SKIP)                 // If the supplied value is null, ignore it.
    private Set<Dependency> jarDependencies;        // for this component, these will be added to the pom if this compponent is dragged into the flow
    @JsonSetter(nulls = Nulls.SKIP)                 // If the supplied value is null, ignore it.
    private Set<String> importResources;            // classpath Spring XML resources (e.g. "classpath:filetransfer-service-conf.xml") this component's
                                                      // builder method needs on the Spring context (beans not discoverable via component-scan), added to
                                                      // the generated ModuleConfig's @ImportResource if this component is dragged into the flow
    @JsonSetter(nulls = Nulls.SKIP)                 // If the supplied value is null, ignore it.
    private Set<String> importConfigurationClasses; // fully-qualified @Configuration classes (e.g.
                                                      // "org.ikasan.connector.basefiletransfer.BaseFileTransferAutoConfiguration") this component's
                                                      // builder method needs on the Spring context, added to the generated ModuleConfig's @Import if
                                                      // this component is dragged into the flow. Newer Ikasan versions favour these Java auto-configuration
                                                      // classes over the older Spring XML resources (see importResources above).
    private String verificationImplementationContract; // Optional user-class contract when different from the component interface.
    private boolean usesBuilderInFactory;           // used by ftl to generate the correct builder code
    private boolean useImplementingClassInFactory;  // When true, 'implementingClass' is used in the factory method to create a new instance of the component.
    @Getter(AccessLevel.NONE)
    private boolean supportsTestMailServer;         // Meta-pack capability flag for endpoints served by Studio's mail harness.
    @Getter(AccessLevel.NONE)
    private boolean supportsTestSftpServer;
    /** Module templates can register logging decorators through the activator on debug launches. */
    private boolean nativeLogTriggers;
    public boolean supportsTestSftpServer() { return supportsTestSftpServer; }

    private boolean supportsTestFtpServer;          // True if this component talks to a plain FTP server over remoteHost/remotePort/username/password
                                                      // and so can be pointed at Studio's own embedded test FTP server - set on both the FTP Consumer
                                                      // (which reads files from it) and the FTP Producer (which delivers files to it). Deliberately a
                                                      // metadata flag rather than a hard-coded implementingClass/additionalKey check in Java, so
                                                      // supporting another FTP-speaking component never needs a plugin code change - see
                                                      // supportsTestFtpServer(). Which SIDE of the flow the node is drawn on is derived from the
                                                      // component's own isConsumer()/isProducer(), so that needs no metadata of its own either.
    @JsonSetter(nulls = Nulls.SKIP)   // If the supplied value is null, ignore it.
    @Builder.Default
    private String webHelpURL = DEFAULT_README;

    @JsonIgnore
    @EqualsAndHashCode.Exclude
    private String iconResourceDirectory;

    public ComponentMeta() {
        this.runtimeConfigurationProperties = List.of();
        this.runtimeConfigurationMappings = Map.of();
        this.legacyPropertyAliases = Map.of();
        this.runtimeConfigurationDefaults = Map.of();
    }

    /**
     * Get a list of the mandatory properties for this component.
     * @return An ordered map of the mandatory properties for this component
     */
    public Map<String, ComponentProperty> getMandatoryInstanceProperties() {
        Map<String, ComponentProperty> mandatoryProperties = new TreeMap<>();
        if (allowableProperties != null) {
            for (Map.Entry<String, ComponentPropertyMeta> entry : allowableProperties.entrySet()) {
                if (entry.getValue().isMandatory()) {
                    mandatoryProperties.put(entry.getKey(), new ComponentProperty(entry.getValue()));
                }
            }
        }
        return mandatoryProperties;
    }

    public Set<String> getPropertyKeys() {
        return allowableProperties.keySet();
    }

    public ComponentPropertyMeta getMetadata(String propertyName) {
        return allowableProperties.get(propertyName);
    }
    public boolean isConsumer() {
        return COMSUMER_TYPE.equals(componentTypeMeta.getComponentShortType());
    }
    /**
     * True for every Consumer backed by Ikasan's Quartz ScheduledConsumer (Scheduled/FTP/SFTP/Local File
     * Consumer) - these are driven by a cron schedule rather than a broker/listener, so "at will" testing
     * means triggering an invocation now rather than injecting a payload.
     */
    public boolean isTimeEventConsumer() {
        return SCHEDULED_CONSUMER_IMPLEMENTING_CLASS.equals(implementingClass);
    }
    /**
     * True for Ikasan's EventGeneratingConsumer, which drives itself continuously (many events per second) once
     * the flow starts rather than waiting on a broker, listener or schedule - there's no meaningful "send one
     * test message"/"trigger now" action for it, since it's already firing on its own. See
     * {@link #supportsSendTestMessage()}, the positive-sense predicate callers should use instead.
     */
    private boolean isSelfGeneratingConsumer() {
        return EVENT_GENERATING_CONSUMER_IMPLEMENTING_CLASS.equals(implementingClass);
    }
    /**
     * True if this component should offer the canvas "Send Test Message"/"Trigger Now" action: any Consumer
     * except a self-generating one (Event Generating Consumer - see {@link #isSelfGeneratingConsumer()}), which
     * already fires continuously on its own and has nothing meaningful to trigger.
     */
    public boolean supportsSendTestMessage() {
        return isConsumer() && !isSelfGeneratingConsumer();
    }
    /**
     * True for the Email Producer - offers the canvas "Start Test Mail Server" action, which downloads (once,
     * cached) and launches MailHog, a local SMTP server with a web-based inbox UI, bound to this component's
     * configured mailSmtpHost/mailSmtpPort - so the user can see what the flow actually sends without a real
     * mail account. Gated on implementingClass rather than name, matching isTimeEventConsumer() above. A click
     * on the Email Endpoint node resolves back to this same Email Producer FlowElement before the context menu
     * is built (see DesignerCanvas#getComponentAtXY / IkasanFlowRouteViewHandler#getOwnerForEndpointAtXY), so
     * this one predicate covers both right-click targets the user expects it from.
     */
    public boolean supportsTestMailServer() {
        return supportsTestMailServer || EMAIL_PRODUCER_IMPLEMENTING_CLASS.equals(implementingClass);
    }

    /**
     * True for components that can be pointed at Studio's embedded local test FTP server - the FTP Consumer
     * (reads files from it) and the FTP Producer (delivers files to it). Driven purely by the metapack's own
     * {@code supportsTestFtpServer} flag rather than by a hard-coded class/key check here, so a new FTP-speaking
     * component only needs its metadata updating. The component must expose the standard
     * remoteHost/remotePort/username/password properties that {@code TestFtpServerConfiguration} reads.
     */
    public boolean supportsTestFtpServer() {
        return supportsTestFtpServer;
    }
    public boolean isDebug() {
        return DEBUG_KEY.equals(additionalKey) || isFlowEventDebug();
    }
    @JsonIgnore
    public boolean isFlowEventDebug() {
        return DEBUG_FLOW_EVENT_KEY.equals(additionalKey);
    }

    /** Keep the historical catalogue name used by saved models and pack migration rules. */
    @JsonIgnore
    public String getDisplayName() {
        return DEBUG_KEY.equals(additionalKey) ? "Debug Payload" : name;
    }

    public boolean isGeneric() {
        return GENERIC_KEY.equals(additionalKey);
    }
    public boolean isRouter() {
        return ROUTER_TYPE.equals(componentTypeMeta.getComponentShortType());
    }
    public boolean isFilter() {
        return FILTER_TYPE.equals(componentTypeMeta.getComponentShortType());
    }
    public boolean isTranslator() {
        return TRANSLATOR_TYPE.equals(componentTypeMeta.getComponentShortType());
    }
    public boolean isEndpoint() {
        return END_POINT_TYPE.equals(componentTypeMeta.getComponentShortType());
    }
    public boolean isProducer() {
        return PRODUCER_TYPE.equals(componentTypeMeta.getComponentShortType());
    }
    public boolean isFlow() {
        return FLOW_TYPE.equals(componentTypeMeta.getComponentShortType());
    }
    public boolean isModule() {
        return MODULE_TYPE.equals(componentTypeMeta.getComponentShortType());
    }
    public boolean isExceptionResolver() {
        return EXCEPTION_RESOLVER_TYPE.equals(componentTypeMeta.getComponentShortType());
    }

    public String getComponentType() {
        if (componentType == null || componentType.isEmpty()) {
            return componentTypeMeta == null ? null : componentTypeMeta.getComponentType();
        } else {
            return componentType;
        }
    }

    public int getPaletteDisplayOrder() {
        return componentTypeMeta.getPaletteDisplayOrder();
    }

    public String getHelpText() {
        String categoryHelp = componentTypeMeta == null ? null : componentTypeMeta.getHelpText();
        return HelpTextFormatter.categoryThenComponent(categoryHelp, helpText);
    }

    /** @return help belonging only to this concrete component, before category help is composed around it. */
    @JsonIgnore
    public String getSpecificHelpText() {
        return helpText;
    }

    /**
     * Which of this component's own properties declares its expected input type - expectedInputTypeProperty
     * when set (e.g. Object To XML String Converter's 'objectClass'), otherwise the 'fromType' convention used
     * by Converter, Broker, Splitter, Filter, Router and Producer components. Used both to check a component's
     * declared input type against its upstream neighbour's declared output type (see
     * FlowElement#getUpstreamTypeMismatchWarning) and to suggest a starting value for it when the component is
     * first dropped onto the canvas (see DesignerCanvas#applySuggestedInputTypeFromUpstream) - callers must
     * still confirm the named property actually exists (via getMetadata) since most components have neither.
     */
    public String getEffectiveInputTypePropertyName() {
        return (expectedInputTypeProperty != null && !expectedInputTypeProperty.isBlank())
                ? expectedInputTypeProperty : ComponentPropertyMeta.FROM_TYPE;
    }

    /**
     * The type this component itself expects its incoming payload to be, or null if it doesn't declare one -
     * see {@link org.ikasan.studio.core.model.ikasan.instance.FlowElement#getEffectiveInputTypeDescription()}
     * for the full rules; this is the shared engine behind it, taking a propertyValueResolver so the same
     * logic works both against a real FlowElement's current property values (see there) and, with no
     * FlowElement instance at all, against this metadata's own property defaults. A palette item has no
     * instance yet, so it can only ever preview what a freshly-dropped one would default to.
     * @param propertyValueResolver given a property name, returns that property's current (or default) value
     * as a display string, or null/blank if unset
     */
    public String getEffectiveInputTypeDescription(Function<String, String> propertyValueResolver) {
        if (isConsumer()) {
            return null;
        }
        if (expectedInputTypes != null && !expectedInputTypes.isBlank()) {
            return expectedInputTypes;
        }
        // A component with no "fromType"/custom expectedInputTypeProperty at all (e.g. any Producer wrapping
        // an implementingClass directly, like Spring JMS Producer) genuinely has nothing to state
        // here - blank-check the resolved value the same way getEffectiveOutputTypeDescription already does
        // for toType/producedOutputType below, rather than let a resolver's "not set" convention (some return
        // "" for a property that doesn't exist at all, not just an unset one - see BasicElement#getPropertyValueAsString)
        // leak through as a stray "Input:" with nothing after it.
        String resolvedInputType = propertyValueResolver.apply(getEffectiveInputTypePropertyName());
        return (resolvedInputType != null && !resolvedInputType.isBlank()) ? resolvedInputType : null;
    }

    /**
     * The type this component hands to whatever comes after it, or null if that can't be stated - see
     * {@link org.ikasan.studio.core.model.ikasan.instance.FlowElement#getEffectiveOutputTypeDescription()} for
     * the full rules; this is the shared engine behind it, see {@link #getEffectiveInputTypeDescription} for
     * why it takes a propertyValueResolver rather than reading property values itself.
     */
    public String getEffectiveOutputTypeDescription(Function<String, String> propertyValueResolver) {
        if (isProducer()) {
            return null;
        }
        if (isRouter() || isFilter() || isTranslator() || isDebug()) {
            return getEffectiveInputTypeDescription(propertyValueResolver);
        }
        String toType = propertyValueResolver.apply(ComponentPropertyMeta.TO_TYPE);
        if (toType != null && !toType.isBlank()) {
            return toType;
        }
        if (outputTypeInvalidatedByProperties.stream()
                .map(propertyValueResolver)
                .anyMatch(value -> value != null && !value.isBlank())) {
            return null;
        }
        // A JMS consumer's declared producedOutputType (javax/jakarta.jms.Message) is only what's actually
        // delivered downstream while Auto Content Conversion is off - once it's on, JmsMessageConverter
        // unwraps the raw message before the flow ever sees it (see autoContentConversion's own help text for
        // the exact per-message-type mapping: TextMessage->String, MapMessage->Map, ObjectMessage->the
        // unwrapped Object, BytesMessage->byte[] - Studio has no way to know which of those a given consumer
        // will actually receive at runtime, so java.lang.Object is the one static type that's honestly always
        // correct here, rather than continuing to claim the never-actually-delivered raw Message type).
        if ("true".equalsIgnoreCase(propertyValueResolver.apply(ComponentPropertyMeta.AUTO_CONTENT_CONVERSION))) {
            return "java.lang.Object (auto-converted)";
        }
        return (producedOutputType != null && !producedOutputType.isBlank()) ? producedOutputType : null;
    }

    /**
     * True only for a Consumer whose declared payload really is a real {@code java.util.List<java.io.File>}
     * (currently just Local File Consumer) - narrower than {@link #isFileBasedConsumer()}, which also covers
     * FTP/SFTP Consumer (payload is {@code org.ikasan.filetransfer.Payload}, a richer transfer-metadata object
     * a local file picker can't honestly stand in for) and Generic Consumer (output type is whatever the user's
     * own implementation decides - not captured in metadata at all). Drives whether "Send Test Message" offers
     * a real (multi-select) file picker instead of the generic text/JSON payload dialog - see
     * SendTestMessageAction.
     */
    public boolean isLocalFileConsumer() {
        return isTimeEventConsumer() && "LocalFileConsumer".equals(additionalKey);
    }

    public boolean producesFileListPayload() {
        return FILE_LIST_TYPE.equals(producedOutputType);
    }

    /**
     * Preview of {@link #getEffectiveInputTypeDescription(Function)} with no FlowElement instance to read live
     * property values from (e.g. a palette item, which hasn't been dropped onto a flow yet) - falls back to
     * each property's own declared default value instead, i.e. what a freshly-dropped instance would start
     * with before the user changes anything.
     */
    public String getEffectiveInputTypeDescriptionPreview() {
        return getEffectiveInputTypeDescription(this::getDefaultValueAsString);
    }

    /** Preview counterpart to {@link #getEffectiveInputTypeDescriptionPreview()} - see there for why. */
    public String getEffectiveOutputTypeDescriptionPreview() {
        return getEffectiveOutputTypeDescription(this::getDefaultValueAsString);
    }

    private String getDefaultValueAsString(String propertyName) {
        ComponentPropertyMeta propertyMeta = getMetadata(propertyName);
        if (propertyMeta == null || propertyMeta.getDefaultValue() == null) {
            return null;
        }
        return String.valueOf(propertyMeta.getDefaultValue());
    }
}
