package org.ikasan.metapack;

import java.nio.file.*;
import java.util.*;
import java.util.Map.Entry;
import org.ikasan.studio.core.generator.FlowTestScaffold.Scaffold;
import org.ikasan.studio.core.generator.FlowTestScaffold;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.loading.MetaPackInstaller;
import org.ikasan.studio.core.model.ikasan.instance.*;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.testkit.MetaPackTestKit;

/** Invoked in separate JVMs with target/classes excluded: V5 must come from the installed JAR. */
public class ExternalPackProbe {
    public static void main(String[] args) throws Exception {
        String id = "ExampleIkasan5";
        if (args[0].equals("install")) {
            if (ComponentLibrary.getMetapackList().contains(id)) throw new AssertionError("V5 already baked into host");
            Path jar = Path.of(args[1]);
            Path directory = Path.of(System.getProperty("demo.pack.directory"));
            MetaPackInstaller.install(jar, directory, () -> {});
            if (MetaPackInstaller.installWithResult(jar, directory, () -> {}, null).status()
                    != MetaPackInstaller.Status.ALREADY_INSTALLED) throw new AssertionError("Repeat install changed the pack");
            if (ComponentLibrary.getMetapackList().contains(id)) throw new AssertionError("Install mutated fixed session");
            System.out.println("PASS: host has no V5; installer accepted external JAR; restart required");
        } else {
            if (!ComponentLibrary.getMetapackList().equals(List.of(id))) throw new AssertionError("External discovery failed");
            if (!ComponentLibrary.getMetapackList(false).contains(id)) throw new AssertionError("Released pack was hidden by snapshot policy");
            if (!ComponentLibrary.getMetapackList(true).contains(id)) throw new AssertionError("Snapshot opt-in failed");
            if (!"5.1.0".equals(ComponentLibrary.getMetaPackManifest(id).ikasanVersion())) throw new AssertionError("Wrong released runtime");
            if (!"25".equals(ComponentLibrary.getMetaPackManifest(id).javaVersion())) throw new AssertionError("Wrong JDK");
            Flow flow = Flow.flowBuilder().metapackVersion(id).name("Example Flow").build();
            flow.setConsumer(FlowElementFactory.createFlowElement(id,
                    ComponentLibrary.getIkasanComponentByKeyMandatory(id, "Event Generating Consumer"),
                    flow, flow.getFlowRoute(), "Input"));
            flow.getFlowRoute().getFlowElements().add(FlowElementFactory.createFlowElement(id,
                    ComponentLibrary.getIkasanComponentByKeyMandatory(id, "Dev Null Producer"),
                    flow, flow.getFlowRoute(), "Output"));
            Module module = Module.moduleBuilder().version(id).name("ExternalIkasan5Demo")
                    .applicationPackageName("org.example.demo").port("8080").h2PortNumber("8092")
                    .h2WebPortNumber("8093").flows(List.of(flow)).build();
            Path output = Path.of(args[1]);
            for (Entry<String, String> artifact : MetaPackTestKit.render(module).entrySet()) {
                Path target = output.resolve(artifact.getKey());
                Files.createDirectories(target.getParent()); Files.writeString(target, artifact.getValue());
            }
            Scaffold scaffold = FlowTestScaffold.render(module, flow,
                    "<project><modelVersion>4.0.0</modelVersion><groupId>org.example</groupId><artifactId>demo</artifactId>"
                    + "<version>1</version><packaging>pom</packaging><properties><version.ikasan>5.1.0</version.ikasan></properties></project>",
                    "<project><modelVersion>4.0.0</modelVersion><groupId>org.example</groupId><artifactId>generated</artifactId><version>1</version></project>");
            for (Entry<String, String> artifact : scaffold.files().entrySet()) {
                Path target = output.resolve(artifact.getKey());
                Files.createDirectories(target.getParent()); Files.writeString(target, artifact.getValue());
            }
            System.out.println("PASS: restarted host discovers installed released V5 with snapshots disabled and renders flow/test scaffolding");
        }
    }
}
