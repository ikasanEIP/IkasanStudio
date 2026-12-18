package org.ikasan.studio.core.project;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Collections;
import java.util.TreeMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import javax.lang.model.SourceVersion;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.generator.FlowsComponentFactoryTemplate;
import org.ikasan.studio.core.generator.Generator;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.persistence.json.StudioJson;

/** Each flow in a Studio launch has exactly one builder. The original application remains independently launchable. */
public record FlowOwnership(String applicationPackage, Map<String, Original> original) {
    public record Original(String configuration, String bean, String location, String definition) {
        public Original {
            if (!SourceVersion.isName(configuration) || !SourceVersion.isIdentifier(bean)
                    || definition == null || !definition.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Invalid original Spring flow registration");
        }
    }

    public FlowOwnership {
        original = Collections.unmodifiableMap(new TreeMap<>(original));
    }

    public static FlowOwnership read(Path workspace) throws IOException {
        return read(workspace, ApplicationLayout.readIfPresent(workspace));
    }

    public static FlowOwnership read(Path workspace, ApplicationLayout layout) throws IOException {
        String path = StudioProjectLayout.ownershipFile(workspace);
        String other = path.equals(StudioProjectLayout.ADOPTION) ? StudioProjectLayout.LEGACY_ADOPTION : StudioProjectLayout.ADOPTION;
        if (Files.exists(workspace.resolve(other), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Unexpected " + other + ". Check the project configuration and flow ownership files together.");
        Path file = EnvironmentProperties.safePath(workspace, path);
        boolean adopted = layout != null && layout.adopted();
        if (!Files.exists(file)) {
            if (adopted) throw new IOException("Restore the missing " + path + " before regenerating.");
            return null;
        }
        if (!adopted) throw new IOException("Found " + path + " without ownership=adopted. Restore the matching project settings.");
        if (Files.size(file) > 1024 * 1024) throw new IOException("Flow ownership document is too large");
        ObjectMapper mapper = StudioJson.newObjectMapper();
        FlowOwnership owners = mapper.readValue(Files.readString(file), FlowOwnership.class);
        if (owners == null) throw new IOException("Missing flow ownership information.");
        return owners;
    }

    public String document() throws IOException {
        return StudioJson.newObjectMapper().writerWithDefaultPrettyPrinter()
                .writeValueAsString(this) + "\n";
    }

    static String definition(Flow flow) {
        try {
            byte[] bytes = ComponentIO.toJson(flow).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public void validate(Module module) throws IOException {
        if (!applicationPackage.equals(module.getApplicationPackageName()))
            throw new IOException("Review the original Spring scan boundaries before changing the adopted application package.");
        Set<String> missing = new TreeSet<>(original.keySet());
        for (Flow flow : module.getFlows()) {
            String name = flow.getIdentity();
            if (!missing.remove(name)) continue;
            if (!original.get(name).definition().equals(definition(flow)))
                throw new IOException("The original Java builder still owns " + name
                        + ". Use Enable Studio on Existing Module to transfer this flow before editing it.");
        }
        if (!missing.isEmpty()) throw new IOException("Transfer ownership before renaming or removing original flows " + missing);
    }

    public String bridge(Flow flow) {
        Original source = original.get(flow.getIdentity());
        if (source == null) throw new IllegalArgumentException("Unknown original flow");
        String pkg = Generator.STUDIO_FLOW_PACKAGE + "." + flow.getJavaPackageName();
        String name = flow.getJavaClassName();
        if (!SourceVersion.isName(pkg) || !SourceVersion.isIdentifier(name))
            throw new IllegalArgumentException("Invalid flow package or class name");
        return """
                package %s;

                /** Studio delegates this flow to the original Spring configuration. */
                @org.springframework.stereotype.Component("%s.%s")
                @org.springframework.context.annotation.Import(%s.class)
                public class %s {
                    @org.springframework.beans.factory.annotation.Autowired
                    @org.springframework.beans.factory.annotation.Qualifier("%s")
                    private org.ikasan.spec.flow.Flow original;

                    public org.ikasan.spec.flow.Flow get%s() {
                        return original;
                    }
                }
                """.formatted(pkg, pkg, name, source.configuration(), name, source.bean(), name);
    }

    // A legacy @Bean named "orders" is a Flow. @Resource on the generated "Orders orders"
    // field would resolve that name before considering the builder type. Restrict the
    // adjustment to the generated flow fields, leaving all component injections alone.
    private static final Pattern BUILDER_RESOURCE = Pattern.compile(
            "(?m)^(\\h*)@(?:javax|jakarta)\\.annotation\\.Resource(?=\\s+"
                    + Pattern.quote(Generator.STUDIO_FLOW_PACKAGE + ".") + ")");

    public String moduleConfig(String source) {
        return BUILDER_RESOURCE.matcher(source).replaceAll("$1@org.springframework.beans.factory.annotation.Autowired");
    }

    public void applyTo(Module module, Map<String, String> artifacts) throws IOException {
        validate(module);
        artifacts.computeIfPresent("generated/src/main/java/org/ikasan/studio/boot/ModuleConfig.java",
                (path, source) -> moduleConfig(source));
        for (Flow flow : module.getFlows()) {
            if (!original.containsKey(flow.getIdentity())) continue;
            String dir = "generated/src/main/java/" + Generator.STUDIO_FLOW_PACKAGE.replace('.', '/')
                    + "/" + flow.getJavaPackageName() + "/";
            String clazz = flow.getJavaClassName() + ".java";
            artifacts.remove(dir + FlowsComponentFactoryTemplate.COMPONENT_FACTORY_CLASS_NAME + clazz);
            artifacts.put(dir + clazz, bridge(flow));
        }
    }
}
