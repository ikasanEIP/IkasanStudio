package org.ikasan.studio.core.persistence.json;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.StudioBuildRuntimeException;
import org.ikasan.studio.core.StudioBuildUtils;
import org.ikasan.studio.core.diagnostics.StudioDiagnosticEvent;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.*;
import org.ikasan.studio.core.model.ikasan.instance.*;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.model.ikasan.instance.decorator.Decorator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.ikasan.studio.core.generator.Generator.FLOWS_TAG;
import static org.ikasan.studio.core.metapack.ComponentLibrary.DEFAULT_IKASAN_PACK;
import static org.ikasan.studio.core.metapack.model.ComponentPropertyMeta.*;
import static org.ikasan.studio.core.model.ikasan.instance.Transition.DEFAULT_TRANSITION_NAME;
import static org.ikasan.studio.core.persistence.json.SerializerUtils.getTypedValue;

public class ModuleDeserializer extends StdDeserializer<Module> {
    private static final Logger LOG = LoggerFactory.getLogger(ModuleDeserializer.class);
    public ModuleDeserializer() {
        super(Module.class);
    }

    /**
     * Deserialize the module from the JSON parser, this includes all recursive elements such as flows, flow elements, transitions, etc.
     * @param jp the JsonParser to read from
     * @param ctxt the DeserializationContext
     * @return a Module object
     * @throws IOException if there are issues reading the JSON
     * @throws StudioBuildRuntimeException if there are issues with the build
     */
    @Override
    public Module deserialize(JsonParser jp, DeserializationContext ctxt) throws IOException, StudioBuildRuntimeException {
        JsonNode jsonNode = IkasanModelDocuments.toLegacy(jp.getCodec().readTree(jp));
        String metapackVersion = getStringFromNode(jsonNode.get(VERSION));
        Module module;
        if (metapackVersion == null || metapackVersion.isBlank()) {
            // If the version is not set, we assume the default metapack
            // dumb version currently has no meta so DON'T set any values on it.
            module = Module.getDumbModuleVersion();
            LOG.warn("STUDIO: WARN The metapackVersion of the module was not stated, assuming propject startup");
        } else {
            try {
                module = new Module(metapackVersion);
                module.setName("Initialising module"); // A temp name to aid any issue resolution.
            } catch (StudioBuildException se) {
                String message = "STUDIO: A StudioBuildException was raised that will compromise functionality, please investigate " + se.getMessage() + Arrays.asList(se.getStackTrace());
                LOG.warn(StudioDiagnosticEvent.format(StudioDiagnosticEvent.Event.CONFIGURATION_INVALID, se, null, null, null));
                throw new IOException(message, se);
            }
            Iterator<String> fieldNames = jsonNode.fieldNames();
            while (fieldNames.hasNext()) {
                String key = fieldNames.next();
                JsonNode fieldValue = jsonNode.get(key);
                if (Module.WIRETAP_MANAGEMENT_ENABLED_JSON_TAG.equals(key)) {
                    module.setWiretapManagementEnabled(fieldValue.asBoolean(false));
                } else if (Module.REMOVED_LOG_TRIGGERS.equals(key)) {
                    if (!fieldValue.isArray() || !module.getComponentMeta().isNativeLogTriggers()) {
                        throw new IOException("This model requires a pack supporting native log trigger removals.");
                    }
                    for (JsonNode item : fieldValue) {
                        if (!item.isObject()) throw new IOException("Invalid log trigger removal.");
                        module.getRemovedLogTriggers().add(jp.getCodec().treeToValue(item, Module.LogTrigger.class));
                    }
                } else if (FLOWS_TAG.equals(key)) {
                    try {
                        module.setFlows(getFlows(fieldValue, metapackVersion));
                    } catch (StudioBuildException se) {
                        String message = "STUDIO: A StudioBuildException was raised that will compromise functionality, please investigate " + se.getMessage() + Arrays.asList(se.getStackTrace());
                        LOG.warn(StudioDiagnosticEvent.format(StudioDiagnosticEvent.Event.CONFIGURATION_INVALID, se, null, null, null));
                        throw new StudioBuildRuntimeException(message, se);
                    }
                } else {
                    // These tags are for the top level flow properties
                    if (key != null && key.equals(VERSION)) {
                        module.setPropertyValue(key, metapackVersion);
                    } else {
                        if (module.retainUnknownJsonProperty(key, fieldValue)) continue;
                        Object value = getTypedValue(new AbstractMap.SimpleEntry<>(key, fieldValue));
                        module.setPropertyValue(key, value);
                    }
                }
            }
            if (module.getVersion() == null) {
                module.setVersion(DEFAULT_IKASAN_PACK);
            }
        }
        return module;
    }

    /**
     * Build up all the flows
     * @param root node in json where the flows section starts
     * @param metapackVersion to use
     * @return a list of Flows
     * @throws IOException if the JSON can't be read
     * @throws StudioBuildException if the components could not be generated
     */
    public List<Flow> getFlows(JsonNode root, String metapackVersion) throws IOException, StudioBuildException {
        List<Flow> flows = new ArrayList<>();
        if (root.isArray()) {
            ArrayNode arrayNode = (ArrayNode) root;
            for (int i = 0; i < arrayNode.size(); i++) {
                JsonNode arrayElement = arrayNode.get(i);
                Flow newFlow = getFlow(arrayElement, metapackVersion);
                if (newFlow != null) {
                    flows.add(newFlow);
                }
            }
        }
        return flows;
    }

    /**
     * Build up a flow from the Json section
     * @param jsonNode containing the start of the flow definition
     * @param metapackVersion to use for components
     * @return a flow object
     * @throws StudioBuildException if there were issues creating the objects
     */
    public Flow getFlow(JsonNode jsonNode, String metapackVersion) throws StudioBuildException {
        List<Transition> transitions = new ArrayList<>();
        Flow flow = null;
        if(jsonNode.isObject() && !jsonNode.isEmpty()) {
            flow = new Flow(metapackVersion);
            Iterator<String> fieldNames = jsonNode.fieldNames();
            Map<String, FlowElement> flowElementsMap = new TreeMap<>();

            // At this point in time, we don't know what routers we might have so just gather the FlowElements in a collection
            while (fieldNames.hasNext()) {
                String key = fieldNames.next();
                JsonNode field = jsonNode.get(key);
                if (key == null) {
                    Object value = getTypedValue(new AbstractMap.SimpleEntry<>(null, field));
                    flow.setPropertyValue(null, value);
                    continue;
                }
                switch (key) {
                    case Flow.CONSUMER_JSON_TAG -> {
                        FlowElement newFlowElement = getInitialFlowElement(field, flow, metapackVersion);
                        if (newFlowElement != null) {
                            flow.setConsumer(newFlowElement);
                        }
                    }
                    case Flow.TRANSITIONS_JSON_TAG -> transitions = getTransitions(field);
                    case Flow.FLOW_ELEMENTS_JSON_TAG ->
                            flowElementsMap = getInitialFlowElements(flowElementsMap, field, flow, metapackVersion);
                    case Flow.EXCEPTION_RESOLVER_JSON_TAG ->
                            flow.setExceptionResolver(getExceptionResolver(flow, field, metapackVersion));
                    default -> {
                        if (flow.retainUnknownJsonProperty(key, field)) continue;
                        Object value = getTypedValue(new AbstractMap.SimpleEntry<>(key, field));
                        flow.setPropertyValue(key, value);
                    }
                }
            }
            if (flow.getConsumer() != null) {

                flowElementsMap.put(flow.getConsumer().getComponentName(), flow.getConsumer());
            }
            // Here we will structure the flow elements properly into routes
            flow.setFlowRoute(orderFlowElementsByTransitions(metapackVersion, transitions, flow, flowElementsMap));
            // The consumer is never a member of the route's element list, but it still needs a containingFlowRoute
            // reference (matching what fresh drag-and-drop creation sets via FlowElementFactory) so canvas
            // drag-over/drop logic can resolve a target route when hovering over the consumer.
            if (flow.getConsumer() != null) {
                flow.getConsumer().setContainingFlowRoute(flow.getFlowRoute());
            }
        }
        return flow;
    }

    /**
     * Due to Multi-Recipient Routers, the flow of a route is more complex.
     * If there are no MRR, there is 1 FlowRoute, the flow elements go from Consumer -> Producer, there are no childFlowRoutes
     * If there are MRR
     * The FlowRouteLists represent the branches of the MRR
     * default route : Consumer -> 0..n elments -> MRR  route1 : 0..n elements -> producer
     *                                                  route2 : 0..n elements -> producer
     * @param flow to be updated
     * @param flowElementsMap containing componentName -> flowElement
     * @return A list of flow elements in the order dictated by the transitions attribute
     */
    protected FlowRoute orderFlowElementsByTransitions(String metapackVersion, List<Transition> transitions, Flow flow, Map<String, FlowElement> flowElementsMap) throws StudioBuildException {
        List<FlowElement> firstFlowElements = new ArrayList<>();
        FlowRoute returnFlowRoute = FlowRoute.flowRouteBuilder().flow(flow).routeName(DEFAULT_TRANSITION_NAME).flowElements(firstFlowElements).build();

        if (!transitions.isEmpty()) {
            String startKey = getStartKey(transitions);
            if (startKey.isBlank()) {
                LOG.warn("STUDIO: ERROR: Could not find the start of the transition chain {}", transitions);
            } else {
                Map<String, List<Transition>> transitionsMap = transitionToMap(transitions);
                List<Transition> firstTransition = transitionsMap.get(startKey);
                // If the first transition has a from MRR, it means we have no consumer and 1 element in the default
                // route, which is not really valid. In that scenario, we need to create a new transition
                // From - Blank - ready for the consumer when its added
                // To - The MRR with default path
                String firstElementKey = firstTransition.get(0).getFrom();
                FlowElement firstElement = flowElementsMap.get(firstElementKey);
                // If the flowElement was excluded (can't create components) we must skip
                if (firstElement != null && firstElement.getComponentMeta().isRouter()) {
                    Transition artificalFirstTransition = Transition.builder().from("").to(firstElementKey).name(DEFAULT_TRANSITION_NAME).build();
                    transitions.add(0, artificalFirstTransition);
                    firstTransition = new ArrayList<>();
                    firstTransition.add(artificalFirstTransition);
                    transitionsMap.put(artificalFirstTransition.getFrom(), firstTransition);
                }

                validateDependencies(transitionsMap, firstTransition.get(0));
                // The root of the tree, buildRouteTree is recursive
                buildRouteTree(metapackVersion, flow, returnFlowRoute, transitionsMap, flowElementsMap, firstTransition.get(0));
            }
        } // Edge case, one element, no transitions.
        else if (flowElementsMap != null && !flowElementsMap.isEmpty()) {
            FlowElement singleElmenet = flowElementsMap.values().stream().findFirst().orElse(null);
            if (singleElmenet.getComponentMeta().isRouter()) {
                singleElmenet.setContainingFlowRoute(returnFlowRoute);
                returnFlowRoute.getFlowElements().add(singleElmenet);
                addNewRoutesForRouter(metapackVersion, flow, returnFlowRoute, singleElmenet, null);
            } else {
                addToRouteIfAllowed(singleElmenet, returnFlowRoute);
            }
        }
        return returnFlowRoute;
    }

    /**
     * Defensive: The developer could edit the model.json, attempt to mitigate mistakes
     * Check the transitionMap for recursive cycles, try to self-heal and issue warning
     * @param transitionsMap to be checked
     * @param firstTransition is the start of the chain
     */
    private void validateDependencies(Map<String, List<Transition>> transitionsMap, Transition firstTransition) {
        Set<String> elementsVisited = new HashSet<>();
        if (transitionsMap != null && !transitionsMap.isEmpty()) {
            checkTranstion(transitionsMap, firstTransition, elementsVisited);
        }
    }

    /**
     * Follow the daisychain of from - to in transitionMap, looking for repeated visits to the same element
     * @param transitionsMap to check
     * @param currentTransition to check
     * @param elementsVisited already
     */
    private void checkTranstion(Map<String, List<Transition>> transitionsMap, Transition currentTransition, Set<String> elementsVisited) {
        if (currentTransition!= null) {
            String from_name = currentTransition.getFrom()+"-"+currentTransition.getName();
            if (elementsVisited.contains(from_name)) {
                LOG.warn(StudioDiagnosticEvent.format(StudioDiagnosticEvent.Event.CONFIGURATION_INVALID, null, null, null, null));
                transitionsMap.remove(currentTransition.getFrom());
            } else {
                elementsVisited.add(from_name);
                List<Transition> nextTransitions = transitionsMap.get(currentTransition.getTo());
                if (nextTransitions != null) {
                    for(Transition nextTransitionElement : nextTransitions) {
                        checkTranstion(transitionsMap, nextTransitionElement, elementsVisited);
                    }
                }
            }
        }
    }


    /**
     * from -> List<Transition>
     * The only reason the value is a list, is for multi-recipient routers, there are multiple from transitions with different
     * to transitions e.g.
     *         {
     *           "from": "My Multi Recipient Router",
     *           "to": "My DevNull Producer1",
     *           "name": "route1"
     *         },
     *         {
     *           "from": "My Multi Recipient Router",
     *           "to": "My DevNull Producer2",
     *           "name": "route2"
     *         }
     * @param transitions the list of transitions
     * @return  map for from -> (from->to)
     */
    private Map<String, List<Transition>> transitionToMap(List<Transition> transitions) {
        // MRR have multiple 'from' with the same key, only the 'name' distinguishes them (used to hold the route name)
        // so the key is the element name, the value is a single transition for everything except MRR, for MRR it could
        // be one or many transitions represeting the branches coming from the MRR
        Map<String, List<Transition>> transitionsMap = new HashMap<>();
        for (Transition transition : transitions) {
            List<Transition> value = transitionsMap.get(transition.getFrom());
            if (value == null) {
                List<Transition> transitionList = new ArrayList<>();
                transitionList.add(transition);
                transitionsMap.put(transition.getFrom(), transitionList);
            } else {
                value.add(transition);
            }
        }
        return transitionsMap;
    }

    /**
     * Determine which transition key is the first in the chain. It will be the only one that is in a from but has no previous to.
     * @param transitions to be checked
     * @return the string representing the 'from' of the first transition.
     */
    private String getStartKey(List<Transition> transitions) {
        Set<String> fromKeys  = transitions.stream()
                .map(Transition::getFrom)
                .collect(Collectors.toSet());

        Set<String> toKeys  = transitions.stream()
                .map(Transition::getTo)
                .collect(Collectors.toSet());
        // this should leave 1 element, that has a from but never a to i.e. the start of the chain
        fromKeys.removeAll(toKeys);
        return fromKeys.stream().findFirst().orElse("");
    }

    protected void addToRouteIfAllowed(FlowElement flowElement, FlowRoute currentFlowRoute) {
        if ( !flowElement.getComponentMeta().isConsumer() &&
            !flowElement.getComponentMeta().isEndpoint() &&
            !flowElement.getComponentMeta().isRouter()) {
            flowElement.setContainingFlowRoute(currentFlowRoute);
            currentFlowRoute.getFlowElements().add(flowElement);
        }
    }

    /**
     * Update returnFlowRoute, build out the flowElement and nested flowRoute
     * @param currentFlowRoute to be updated
     * @param flow holding the routes
     * @param transitionsMap transition.from -> transition
     * @param flowElementsMap element.nam -> element
     * @param currentTransition to process. A normal element appears in 1 From and 1 To
     *                    A Multi Recipient Router appears in 1 .. n 'From'
     *                    From: My MRR
     *                    To: xx component
     *                    Name: route1
     *                    -
     *                    From: My MRR
     *                    To: yy component
     *                    Name: route2
     * @throws StudioBuildException if there were problems identifying the correct metapack to use.
     */
    protected void buildRouteTree(String metapackVersion, Flow flow, FlowRoute currentFlowRoute, Map<String, List<Transition>> transitionsMap,
                                  Map<String, FlowElement> flowElementsMap, Transition currentTransition) throws StudioBuildException {
        buildRouteTree(metapackVersion, flow, currentFlowRoute, transitionsMap, flowElementsMap, currentTransition, null);
    }

    private void buildRouteTree(String metapackVersion, Flow flow, FlowRoute currentFlowRoute,
                                Map<String, List<Transition>> transitionsMap,
                                Map<String, FlowElement> flowElementsMap, Transition currentTransition,
                                FlowRoute pendingRouterRoute) throws StudioBuildException {
        if (currentTransition != null) {
            FlowElement fromElement = flowElementsMap.get(currentTransition.getFrom());
            if (fromElement == null) {
                LOG.warn("STUDIO: WARNING: From element was null, this could happen if no consumer and first element is router, or user broke transition {}", currentTransition);
            // We never add the consumer
            // We never add the router as a fromElement, the endpoint is its connector in the new route
            } else {
                if (pendingRouterRoute != null) {
                    addBeforePendingRouterIfAllowed(fromElement, currentFlowRoute);
                } else {
                    addToRouteIfAllowed(fromElement, currentFlowRoute);
                }
            }

            // This could be an MRR
            String toKey = currentTransition.getTo();
            FlowElement toElement = flowElementsMap.get(toKey);
            List<Transition> nextTransitionList = transitionsMap.get(toKey);

            // If we have an MRR, we have made sure its only ever in a To transition.
            if (toElement != null && toElement.getComponentMeta().isRouter()) {
                // add all ther new routes, even if no more elements
                addNewRoutesForRouter(metapackVersion, flow, currentFlowRoute, toElement, transitionsMap);
            }

            boolean routerDetected = false;
            // Note the router always marks the end of a route
            if (nextTransitionList == null && toElement != null ||
                toElement != null && toElement.getComponentMeta().isRouter()) {
                // Add the one element and finish
                toElement.setContainingFlowRoute(currentFlowRoute);
                currentFlowRoute.getFlowElements().add(toElement);
                routerDetected = true;
            }

            if (nextTransitionList != null) {
                // This must be a split for a router
                if (routerDetected && transitionsTargetRouterBranches(currentFlowRoute, nextTransitionList)) {
                    // The new flow route was created about and should be accessible via routeName
                    for (Transition nextTransition : nextTransitionList) {
                        // The newRoute will already contain the router endpoint
                        FlowRoute newRoute = getChildWithName(currentFlowRoute.getChildRoutes(), nextTransition.getName());
                        if (newRoute != null) {
                            buildRouteTree(metapackVersion, flow, newRoute, transitionsMap, flowElementsMap,
                                    nextTransition, null);
                        }
                    }
                } else if (pendingRouterRoute != null && transitionsTargetRouterBranches(
                        pendingRouterRoute, nextTransitionList)) {
                    // Recover a persisted route where components were accidentally serialized after a
                    // router in its parent route. They are the common chain leading into that router, not
                    // part of either named branch, so place them immediately before the router. This keeps
                    // the router as the visual and structural anchor of its child routes.
                    addBeforePendingRouterIfAllowed(toElement, currentFlowRoute);
                    for (Transition nextTransition : nextTransitionList) {
                        FlowRoute newRoute = findChildWithName(
                                pendingRouterRoute.getChildRoutes(), nextTransition.getName());
                        Transition branchStart = Transition.builder()
                                .from("").to(nextTransition.getTo()).name(nextTransition.getName()).build();
                        buildRouteTree(metapackVersion, flow, newRoute, transitionsMap, flowElementsMap,
                                branchStart, null);
                    }
                } else {
                    // Just another element
                    buildRouteTree(metapackVersion, flow, currentFlowRoute, transitionsMap, flowElementsMap,
                            nextTransitionList.get(0),
                            pendingRouterRoute != null ? pendingRouterRoute : (routerDetected ? currentFlowRoute : null));
                }
            }
        }
    }

    private void addBeforePendingRouterIfAllowed(FlowElement flowElement, FlowRoute route) {
        if (flowElement == null || flowElement.getComponentMeta().isConsumer()
                || flowElement.getComponentMeta().isEndpoint() || flowElement.getComponentMeta().isRouter()
                || route.getFlowElements().contains(flowElement)) {
            return;
        }
        int routerIndex = route.getFlowElements().size();
        for (int i = route.getFlowElements().size() - 1; i >= 0; i--) {
            if (route.getFlowElements().get(i).getComponentMeta().isRouter()) {
                routerIndex = i;
                break;
            }
        }
        flowElement.setContainingFlowRoute(route);
        route.getFlowElements().add(routerIndex, flowElement);
    }

    private boolean transitionsTargetRouterBranches(FlowRoute routerRoute, List<Transition> transitions) {
        return transitions != null && !transitions.isEmpty() && transitions.stream()
                .allMatch(transition -> findChildWithName(routerRoute.getChildRoutes(), transition.getName()) != null);
    }

    private FlowRoute findChildWithName(List<FlowRoute> children, String routeName) {
        if (children == null || routeName == null) return null;
        return children.stream().filter(child -> routeName.equals(child.getRouteName())).findFirst().orElse(null);
    }

    private FlowRoute getChildWithName(List<FlowRoute> children, String routeName) {
        FlowRoute returnRoute = null;
        if (children != null && !children.isEmpty() && routeName!=null ) {
            returnRoute = children.stream()
                .filter(x -> x.getRouteName().equals(routeName))
                .findFirst()
                .orElse(null);
        }
        if (returnRoute == null) {
            LOG.warn(StudioDiagnosticEvent.format(StudioDiagnosticEvent.Event.CONFIGURATION_INVALID, null, null, null, null));
        }
        return returnRoute ;
    }

    /**
     * For the provided router, add new FlowRoutes for each route, adding in the routerEndpoint as the first item of
     * the new routes
     * @param metapackVersion to use
     * @param returnFlowRoute to update
     * @param flow that owns the routes
     * @param router that has been found at the end of a flowRoute
     * @throws StudioBuildException if the flowRoutes could not be created
     */
    private void addNewRoutesForRouter(String metapackVersion, Flow flow, FlowRoute returnFlowRoute, FlowElement router, Map<String, List<Transition>> transitionsMap) throws StudioBuildException {
        if (router.getPropertyValue(ROUTE_NAMES) != null) {
            Object typeSafeAttempt = router.getPropertyValue(ROUTE_NAMES);
            List<String> routeNames = null;
            if (typeSafeAttempt==null) {
                LOG.warn("STUDIO: SERIOUS: Attempt to setup routes but routeNames was null");
            }
            else if (!(typeSafeAttempt instanceof List<?> rawRouteNames)) {
                LOG.warn("STUDIO: SERIOUS: Attempt to setup routes but routeNames does not contain a list, routeNames was [{}]", typeSafeAttempt);
            }
            else {
                routeNames = rawRouteNames.stream()
                    .filter(String.class::isInstance)
                    .map(String.class::cast)
                    .collect(Collectors.toList());
                if (routeNames.size() != rawRouteNames.size()) {
                    LOG.warn("STUDIO: SERIOUS: Attempt to setup routes but routeNames list contains non-string values, routeNames was [{}]", typeSafeAttempt);
                }
            }
            if (routeNames == null) {
                routeNames = guessRouteNames(router, transitionsMap);
                LOG.warn("STUDIO: Attempted to guess routename, got [{}]", routeNames);
            }

            for(String routeName : routeNames) {
                FlowRoute newChild = FlowRoute.flowRouteBuilder()
                        .flow(flow)
                        .routeName(routeName)
                        .build();
                returnFlowRoute.getChildRoutes().add(newChild);

                FlowElement routerEndpoint = getRouterEndPoint(metapackVersion, flow, router, newChild, routeName);
                if (routerEndpoint != null) {
                    routerEndpoint.setContainingFlowRoute(newChild);
                    newChild.getFlowElements().add(routerEndpoint);
                }
            }
        }
    }

    /**
     * In some environments, the routnames might not have been set, so we try to deduce this from the transitions.
     * @param router being set up
     * @param transitionsMap of all transitions for this flow
     * @return A list of routenames if they can be found, or an empty list.
     */
    private List<String> guessRouteNames(FlowElement router, Map<String, List<Transition>> transitionsMap) {
        List<String> routeNames = new ArrayList<>();
        String routerName = router.getIdentity();
        List<Transition> transitions = transitionsMap.get(routerName);
        if (transitions != null) {
            routeNames = transitions.stream()
                .map(Transition::getName)
                .collect(Collectors.toList());
        }
        router.setPropertyValue(ROUTE_NAMES, routeNames);
        return routeNames;
    }

    private FlowElement getRouterEndPoint(String metapackVersion, Flow flow, FlowElement router, FlowRoute containingFlowRoute, String routeName) {
        String endpointComponentName = router.getComponentMeta().getEndpointKey();
        FlowElement endpointFlowElement = null;
        if (endpointComponentName != null) {
            try {
                // Create the endpoint symbol instance
                ComponentMeta endpointComponentMeta = ComponentLibrary.getIkasanComponentByKeyMandatory(metapackVersion, endpointComponentName);
                endpointFlowElement = FlowElementFactory.createFlowElement(metapackVersion, endpointComponentMeta, flow, containingFlowRoute, routeName);
            } catch (StudioBuildException se) {
                LOG.warn("STUDIO: Could not create the endpoint for route [{}]", routeName, se);
            }
        } else {
            LOG.warn(StudioDiagnosticEvent.format(StudioDiagnosticEvent.Event.CONFIGURATION_INVALID, null, null, null, null));
        }
        return endpointFlowElement;
    }


    public List<Transition> getTransitions(JsonNode root) {
        List<Transition> transitions = new ArrayList<>();
        if (root.isArray()) {
            ArrayNode arrayNode = (ArrayNode) root;
            for (int i = 0; i < arrayNode.size(); i++) {
                JsonNode arrayElement = arrayNode.get(i);
                Transition newTransition = getTransition(arrayElement);
                if (newTransition != null) {
                    transitions.add(newTransition);
                }
            }
        }
        return transitions;
    }

    /**
     * Deserialize the exception resolver e.g.
     *             "exceptionResolver": {
     *                 "javax.resource.ResourceException.class": {
     *                     "exceptionsCaught": "javax.resource.ResourceException.class",
     *                     "theAction": "ignore"
     *                 },
     *                 "javax.jms.JMSException.class": {
     *                     "exceptionsCaught": "javax.jms.JMSException.class",
     *                     "theAction": "retry",
     *                     "properties": {
     *                         "delay": "1",
     *                         "interval": "2"
     *                     }
     *                 }
     *             },
     * @param containingFlow always the default route
     * @param jsonNode containing the exception resolver details
     * @param metapackVersion for the module
     * @return an exception resolver isntance
     * @throws StudioBuildException if there were problems with creating the exception resolver
     */
    public ExceptionResolver getExceptionResolver(Flow containingFlow, JsonNode jsonNode, String metapackVersion) throws StudioBuildException {
        ExceptionResolver.ExceptionResolverBuilder exceptionResolverBuilder = ExceptionResolver.exceptionResolverBuilder()
                .containingFlow(containingFlow)
                .metapackVersion(metapackVersion);
        Map<String, ExceptionResolution> ikasanExceptionResolutionMap = new LinkedHashMap<>();

        if(jsonNode.isObject() && !jsonNode.isEmpty()) {
            Iterator<String> fieldNames = jsonNode.fieldNames();
            while (fieldNames.hasNext()) {
                String fieldName = fieldNames.next();
                ExceptionResolution rule = getExceptionResolution(jsonNode.get(fieldName), metapackVersion);
                if (rule == null || ikasanExceptionResolutionMap.putIfAbsent(rule.getRuleKey(), rule) != null) {
                    throw new StudioBuildException("Empty or duplicate exception rule [" + fieldName + "].");
                }
            }
        }
        if (!ikasanExceptionResolutionMap.isEmpty()) {
            exceptionResolverBuilder.ikasanExceptionResolutionMap(ikasanExceptionResolutionMap);
        }
        return exceptionResolverBuilder.build();
    }


    /**
     * Deserialize the exception resolver e.g.
     *                 {
     *                     "exceptionsCaught": "javax.jms.JMSException.class",
     *                     "theAction": "retry",
     *                     "properties": {
     *                         "delay": "1",
     *                         "interval": "2"
     *                     }
     *                 }
     *             },
     * @param jsonNode - the root, i.e. "exceptionResolver"
     * @param metapackVersion to use for components
     * @return an ExceptionResolver instance
     * @throws StudioBuildException if there were issues with the metapack.
     */
    public ExceptionResolution getExceptionResolution(JsonNode jsonNode, String metapackVersion) throws StudioBuildException {
        ExceptionResolution exceptionResolution = null;
        ExceptionResolution.ExceptionResolutionBuilder exceptionResolutionBuilder = ExceptionResolution.exceptionResolutionBuilder()
                .metapackVersion(metapackVersion);

        if(jsonNode.isObject() && !jsonNode.isEmpty()) {
            String exceptionCaught = jsonNode.get(ComponentMeta.EXCEPTIONS_CAUGHT_KEY) != null ? jsonNode.get(ComponentMeta.EXCEPTIONS_CAUGHT_KEY).asText() : null;
            String action = jsonNode.get(ComponentMeta.ACTION_KEY) != null ? jsonNode.get(ComponentMeta.ACTION_KEY).asText() : null;
            if ("scheduledCronEntry".equals(action)) {
                LOG.warn("STUDIO: Migrating legacy exception action [scheduledCronEntry] to [scheduledCronRetry]");
                action = "scheduledCronRetry";
            }
            if ("ignore".equals(action)) {
                LOG.warn("STUDIO: Migrating legacy exception action [ignore] to [ignoreException]");
                action = "ignoreException";
            }
            if (action == null || exceptionCaught == null) {
                throw new StudioBuildException("Exception resolution is missing its action or exception type. No model data was loaded or discarded.");
            } else {
                exceptionResolutionBuilder.exceptionsCaught(exceptionCaught);
                exceptionResolutionBuilder.theAction(action);
                if (jsonNode.has(ComponentMeta.CAUSE_CLASS_KEY) || jsonNode.has(ComponentMeta.DIRECT_CAUSE_ONLY_KEY)) {
                    JsonNode cause = jsonNode.path(ComponentMeta.CAUSE_CLASS_KEY);
                    JsonNode direct = jsonNode.path(ComponentMeta.DIRECT_CAUSE_ONLY_KEY);
                    if (!cause.isTextual() || !(direct.isMissingNode() || direct.isBoolean())) {
                        throw new StudioBuildException("A cause rule requires a causeClass and an optional boolean directCauseOnly.");
                    }
                    exceptionResolutionBuilder.causeClass(cause.asText()).directCauseOnly(direct.asBoolean(false));
                }

                ExceptionResolverMeta exceptionResolverMeta = (ExceptionResolverMeta) ComponentLibrary.getIkasanComponentByKeyMandatory(metapackVersion, "Exception Resolver");
                ExceptionActionMeta exceptionActionMeta = exceptionResolverMeta.getExceptionActionWithName(action);
                if (exceptionActionMeta == null) {
                    throw new StudioBuildException("Exception resolution action [" + action + "] is not supported by meta-pack [" +
                            metapackVersion + "]. No model data was loaded or discarded.");
                }
                JsonNode actionProperties = jsonNode.get(ComponentMeta.ACTION_PROPERTIES_KEY);
                if (actionProperties != null) {
                        exceptionResolutionBuilder.componentProperties((new TreeMap<>()));
                        exceptionResolution = exceptionResolutionBuilder.build();

                        Iterator<String> fieldNames = actionProperties.fieldNames();
                        while (fieldNames.hasNext()) {
                            String fieldName = fieldNames.next();
                            Object value = getTypedValue(new AbstractMap.SimpleEntry<>(fieldName, actionProperties.get(fieldName)));

                            ComponentPropertyMeta componentPropertyMeta = exceptionActionMeta.getMetaProperty(fieldName);
                            if (componentPropertyMeta == null) {
                                LOG.warn("STUDIO: DATA CORRUPTION : Attempting to set properties field that has no recorded meta, fieldName=[{}], skipping", fieldName);
                            } else {
                                exceptionResolution.setPropertyValue(componentPropertyMeta, fieldName, value);
                            }
                        }
                } else {
                    exceptionResolution = exceptionResolutionBuilder.build();
                }
            }
        }
        return exceptionResolution;
    }

    public Transition getTransition(JsonNode jsonNode)  {
        Transition transition = null;
        if (!jsonNode.isEmpty()) {
            transition = new Transition();
            Iterator<String> fieldNames = jsonNode.fieldNames();
            while (fieldNames.hasNext()) {
                String fieldName = fieldNames.next();
                if (ComponentPropertyMeta.FROM.equals(fieldName)) {
                    transition.setFrom((String) getTypedValue(new AbstractMap.SimpleEntry<>(fieldName, jsonNode.get(fieldName))));
                } else if (ComponentPropertyMeta.TO.equals(fieldName)) {
                    transition.setTo((String) getTypedValue(new AbstractMap.SimpleEntry<>(fieldName, jsonNode.get(fieldName))));
                } else if (ComponentPropertyMeta.NAME.equals(fieldName)) {
                    transition.setName((String) getTypedValue(new AbstractMap.SimpleEntry<>(fieldName, jsonNode.get(fieldName))));
                }
            }
        }
        return transition;
    }

    /**
     * Build and gather the route-less flowElement into a collection for processing into routes
     * @param flowElementsMap The temp map to hoold the elements until they are assigned to routes
     * @param root contaiing the flow element
     * @param containingFlow tht the element belongs to
     * @param metapackVersion to use to build the element
     * @return A flow element without its route
     * @throws StudioBuildException if the element could not be created.
     */
    public Map<String, FlowElement> getInitialFlowElements(Map<String, FlowElement> flowElementsMap, JsonNode root, Flow containingFlow, String metapackVersion) throws StudioBuildException {
        if (root.isArray()) {
            ArrayNode arrayNode = (ArrayNode) root;
            for (int i = 0; i < arrayNode.size(); i++) {
                JsonNode arrayElement = arrayNode.get(i);
                FlowElement newFlowElement = getInitialFlowElement(arrayElement, containingFlow, metapackVersion);
                if (newFlowElement != null) {
                    flowElementsMap.put(newFlowElement.getComponentName(), newFlowElement);
                }
            }
        }
        return flowElementsMap;
    }


    /**
     * Start to build the FlowElement from the Json. At this stage we don't know what route they belong to.
     * @param jsonNode contaiing the flow element
     * @param containingFlow tht the element belongs to
     * @param metapackVersion to use to build the element
     * @return A flow element without its route
     * @throws StudioBuildException if the element could not be created.
     */
    public FlowElement getInitialFlowElement(JsonNode jsonNode, Flow containingFlow, String metapackVersion) throws StudioBuildException {
        FlowElement flowElement = null;
        // Possibly just open/close brackets
        if(jsonNode.isObject() && !jsonNode.isEmpty()) {
            String implementingClass = jsonNode.get(ComponentMeta.IMPLEMENTING_CLASS_KEY) != null ? jsonNode.get(ComponentMeta.IMPLEMENTING_CLASS_KEY).asText() : null;
            String componentType = jsonNode.get(ComponentMeta.COMPONENT_TYPE_KEY) != null ? jsonNode.get(ComponentMeta.COMPONENT_TYPE_KEY).asText() : null;
            String additionalKey = jsonNode.get(ComponentMeta.ADDITIONAL_KEY) != null ? jsonNode.get(ComponentMeta.ADDITIONAL_KEY).asText() : null;

            ComponentMeta componentMeta = ComponentLibrary.getIkasanComponentByDeserialisationKey(
                    metapackVersion, ComponentImplementationAliases.canonical(implementingClass), componentType, additionalKey);
            if (componentMeta == null)
                LOG.warn("Studio: Serious: Could not create a flow element using implementingClass [{}] componentType [{}] additionalKey [{}], ignoring element.",
                        implementingClass, componentType, additionalKey);
            else {
                try {
                    jsonNode = ComponentPropertyAliases.normalize((ObjectNode) jsonNode, componentMeta);
                } catch (IOException invalidAliases) {
                    throw new StudioBuildException(invalidAliases.getMessage(), invalidAliases);
                }
                if (componentMeta.isGeneratesUserImplementedClass()) {
                    flowElement = FlowUserImplementedElement.flowUserImplementedElementBuilder()
                            .componentMeta(componentMeta)
                            .containingFlow(containingFlow)
                            .build();
                } else {
                    flowElement = FlowElement.flowElementBuilder()
                            .componentMeta(componentMeta)
                            .containingFlow(containingFlow)
                            .build();
                }
                if (flowElement.getComponentMeta().isGeneric()) {
                    flowElement.setPropertyValue("userImplementedClassName", ComponentLibrary.getClassFromSpringString(implementingClass));
                }

                Iterator<String> fieldNames = jsonNode.fieldNames();
                while (fieldNames.hasNext()) {
                    String fieldName = fieldNames.next();
                    if (ComponentMeta.IMPLEMENTING_CLASS_KEY.equals(fieldName) ||
                            ComponentMeta.COMPONENT_TYPE_KEY.equals(fieldName) ||
                            ComponentMeta.ADDITIONAL_KEY.equals(fieldName)) {
                        // these special properties are actually meta and captured above, used to identify the component.
                        continue;
                    }
                    // Decorators don't get set via the properties panels so are treated differently.
                    if (ComponentMeta.DECORATORS_KEY.equals(fieldName)) {
                        flowElement.setDecorators(getDecorators(jsonNode.get(fieldName)));
                        continue;
                    }

                    if (flowElement.retainUnknownJsonProperty(fieldName, jsonNode.get(fieldName))) continue;
                    Object value = getTypedValue(new AbstractMap.SimpleEntry<>(fieldName, jsonNode.get(fieldName)));
                    // For ease, we currently store the routerList as a CSV string but convert to List<String> when using it
                    if (value != null && ! "null".equals(value.toString())) {
                        if (flowElement.getComponentMeta().isRouter() && (ROUTE_NAMES.equals(fieldName))) {
                            List<String> routeList = StudioBuildUtils.stringToList((String) value);
                            flowElement.setPropertyValue(fieldName, routeList);
                        } else {
                            flowElement.setPropertyValue(fieldName, value);
                        }
                    }
                }
                flowElement.defaultUnsetMandatoryProperties();
            }
        }
        return flowElement;
    }

    public List<Decorator> getDecorators(JsonNode root) {
        List<Decorator> decorators = new ArrayList<>();
        if (root.isArray()) {
            ArrayNode arrayNode = (ArrayNode) root;
            for (int i = 0; i < arrayNode.size(); i++) {
                JsonNode arrayElement = arrayNode.get(i);
                Decorator decorator = getDecorator(arrayElement);
                if (decorator != null && decorator.isValid()) {
                    decorators.add(decorator);
                } else {
                    LOG.warn("STUDIO: WARNING, attempt to add invalid decorator of [{}] was ignored", decorator);
                }
            }
        }
        return decorators;
    }

    public Decorator getDecorator(JsonNode jsonNode) {
        Decorator decorator = null;
        if(jsonNode.isObject() && !jsonNode.isEmpty()) {
            String type = jsonNode.get(ComponentMeta.TYPE_KEY) != null ? jsonNode.get(ComponentMeta.TYPE_KEY).asText() : null;
            String name = jsonNode.get(ComponentMeta.NAME_KEY) != null ? jsonNode.get(ComponentMeta.NAME_KEY).asText() : null;
            String configurationId = jsonNode.get(ComponentMeta.CONFIGURATION_ID_KEY) != null ? jsonNode.get(ComponentMeta.CONFIGURATION_ID_KEY).asText() : null;
            Boolean configurable = jsonNode.get(ComponentMeta.CONFIGURABLE_KEY) != null ? jsonNode.get(ComponentMeta.CONFIGURABLE_KEY).asBoolean() : null;
            String timeToLive = jsonNode.get("timeToLive") != null ? jsonNode.get("timeToLive").asText() : null;
            decorator = Decorator.decoratorBuilder()
                    .type(type)
                    .name(name)
                    .configurable(configurable != null && configurable)
                    .configurationId(configurationId)
                    .timeToLive(timeToLive)
                    .build();
        }
        return decorator;
    }

    private String getStringFromNode(JsonNode node) {
        if (node != null &&  node.asText() != null && !"null".equals(node.asText())) {
            return node.asText();
        } else {
            return null;
        }
    }
}
