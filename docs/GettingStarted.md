# Your first module in five minutes

This walkthrough creates a scheduled flow that writes to the application log. Allow extra time for the first Maven downloads and IntelliJ indexing; the five minutes starts with the plugin, project JDK and dependencies ready.

## Where Studio fits

Studio helps build the application inside IntelliJ; the running module connects to your integration endpoints. Console opens that module's Blue Console.

```mermaid
flowchart TB
    D["Developer"] --> I["IntelliJ IDEA<br/>Studio visual editor and Java tools"]
    I -->|"Generate and build"| P["Ikasan application project"]
    P -->|"Run or Debug"| M["Running Ikasan module"]
    M <-->|"Application messages and data"| E["Configured external systems<br/>JMS, files, email, databases"]
    D -->|"Inspect and control flows"| B["Module-local Blue Console"]
    B <-->|"Module administration"| M
```

The first example below uses only a timer and logging; it does not need those external systems.

## Before you start

Follow the [installation guide](Installation.md), then use [Supported versions](SupportedVersions.md) to choose an IDE and project JDK. Marketplace availability and candidate ZIP installation are described separately there.

## 1. Create the project

Choose **File → New → Project → Java**, with **Maven** as the build system. A standard Maven quickstart project also works. Give it a name and select the JDK for your intended Ikasan version. No Ikasan archetype needs to be installed or downloaded.

Wait for Maven import, then click the squid icon on the far-right stripe or use **Tools → Ikasan Studio → Set up Ikasan Studio Project…**. In the Studio editor, choose **Set up project** if prompted.

**Tools → Ikasan Studio** keeps Open and Set up at the top. Other actions are grouped under
**Import & Export**, **Testing**, **Versions & Meta-Packs**, **AI Assistance**, **Model Tools** and
**Diagnostics**. You can also locate any individual action through IntelliJ Find Action. The Studio
settings page and canvas context menus are unchanged.

## 2. Configure the module

Select the Ikasan version, application Java package, HTTP port and matching installed JDK. Use Java 11 for V3.3.9, Java 17 for V4.1.6 or Java 25 for V5.1.0 and V5.2.1. Existing V5.1.0 projects can stay on that version or [preview an upgrade to V5.2.1](IkasanVersionMigration.md#upgrade-from-ikasan-510-to-521).

The bundled Ikasan 4 and 5 packs default to **Ikasan Shell**. Select **Ikasan Shell with Configuration Service** if your deployment loads settings from a server. You can [change the distribution profile](ProjectLayout.md#distribution-profiles) later without changing local Run or Debug settings.

Click **Set up project** to apply setup directly. Studio creates the Maven reactor, boot application, model and deployment files, then reloads Maven and opens the designer. On the empty canvas, choose **Create a new flow** or **Import a module…** to open the full import wizard. Dragging a Flow from the palette also works. Normal dependency downloads still require access to your Maven repositories. To start from another Studio project, see [portable module bundles](PortableModuleBundles.md).

On the first Studio opening, the Project tree reveals `jar/src/main/java` (or `user/src/main/java` in older layouts) without taking focus from the designer. Create your own beans and Java classes there, not under `generated`. Class-type property help also explains this location and how to use **Choose Class**. Later openings preserve your Project tree layout.

Setup supports a simple, single-module Maven JAR project. Studio backs up and removes the unchanged IntelliJ starter `Main.java` when present. Other source files, resources and tests move unchanged into `jar/src/`. Dependencies move into `jar/pom.xml`. Existing instruction files are preserved. Custom profiles, active build plugins, conflicting directories and existing runtime application configuration require separate review rather than automatic conversion. For an existing integration application, [enable Studio in the original Maven checkout](ExistingModuleAdoption.md) or use a fresh destination with [Import Module](SourceAssistedModuleImport.md).

Setup saves original changed files and its plan in `.ikasan-studio/setup/<id>/`. It rejects changes made during setup preparation and rolls back its writes if setup fails. Keep that backup until you have checked the resulting project.

Open [`ikasan-studio.properties`](ProjectLayout.md#studio-project-settings) beside `pom.xml`. Each setting has a comment explaining its purpose. Commit this file with `generated/src/main/model/model.json` so your teammates open the same project. Leave the local backup directory out of Git.

Existing Studio archetype projects remain supported and open normally; archetype use is optional. In the designer, review module properties, enable **useEmbeddedH2** for this example, and leave **flowStartupType** as **AUTOMATIC**. Apply edits with **Update Code**.

Before configuring external test services, review **LOCAL_TEST_ENVIRONMENT.md** in the workspace root. It is developer-owned guidance, not automatically loaded runtime configuration. Add `/LOCAL_TEST_ENVIRONMENT.md` to `.gitignore` when it contains local values.

## 3. Build the flow

If a component includes bundled documentation, select **Full description…** in the palette or properties Summary, or its canvas context menu. The complete guide opens in a read-only editor tab; see [component documentation](ComponentDocumentation.md).

Drag a **Flow** from the palette onto the canvas and name it `HelloFlow`. Add a **Scheduled Consumer**, followed by a **Logging Producer**. Give each a distinct name. On the consumer, set **cronExpression** to `*/5 * * * * ?` (every five seconds), leave **messageProvider** unset to use the built-in Quartz provider, and leave **eager** false. Apply each property form with **Update Code** and complete any mandatory fields highlighted by the selected pack.

This example needs no JMS broker, FTP server or email account. The built-in provider emits a Quartz job context (a timer event), which the Logging Producer accepts; no converter or custom Java is needed.

## 4. Run and inspect

Click **Run module**. Studio selects or creates an IntelliJ Application run configuration. Wait for the application startup message in the Run console, then look for the flow's logging output. A launched process alone does not mean startup has finished.

To show or hide **H2**, **Console** and **Reload from Disk**, right-click the Studio toolbar and toggle **Show advanced controls**. This uses the same saved preference as **Settings → Tools → Ikasan Studio**.

Open **Console** to view the module-local **Blue Console**. The local example login is `admin` / `admin`. Check that `HelloFlow` is running. The Blue Console is distinct from the central Ikasan Dashboard.

To inspect source, use a component's **Jump to Code** or **Jump to Properties** action when offered. Pending property changes do not need to be accepted merely to inspect an available navigation target.

## 5. Debug and stop

Stop the Run session, add a **Debug Payload** component between the consumer and producer, apply **Update Code**, and use **Jump to Code** to set a breakpoint in its `debug()` method, and start **Debug module** or debug the selected Application configuration using IntelliJ's controls. Resume execution after inspecting the payload. Stop the application through the Run/Debug window when finished.

In every bundled pack, **Debug Flow Event** shows the event identifiers, timestamp and a detached payload snapshot. Use **Add Debug Flow Event After** on a component or drag the probe from the **Debug** palette category. Set a breakpoint in `debug(EventSnapshot snapshot)` in the short generated subclass of `DebugFlowEventComponent`. An existing inline probe can be recreated if you want the new stub layout. Scalar values and bounded primitive arrays are available in the snapshot. Other values show their type and why contents are unavailable. Place probes on both sides of a component to compare their snapshots. External packs can include the probe by copying its descriptor, icons and documentation from `library/Debug/components/FlowEvent/` and its `debugFlowEventProbeTemplate_en.ftl` and `debugFlowEventComponentTemplate_en.ftl` from the bundled pack matching their Ikasan runtime into their matching directories, then publishing a new pack revision. Packs with generated flow-test support should also adopt the V5.1.0 converter debug-skip handling in `moduleFlowTestSupportTemplate_en.ftl`.

Enable **Keep canvas selected at component breakpoints** from the module context menu or Studio settings to return to the previously selected designer when a breakpoint uniquely matches a component. Threads & Variables remain available. A source tab may appear briefly while the debugger resolves the position; deliberate source navigation and unmatched breakpoints retain normal IDE behaviour.

You now have a saved visual model and generated application. Keep `generated/src/main/model/model.json` in version control (`jar/generated/src/main/model/model.json` in older nested projects). See [Application project layout](ProjectLayout.md) for the familiar `jar/`, `bin/` and `distribution/` structure. Read [Project files and recovery](ProjectFilesAndRecovery.md) before editing generated Java, and [Harnesses](Harnesses.md) when adding external endpoints.

## More room for the canvas

Use **Search components** at the top of the Palette to find components by name, category or group.
Click a category heading (or select it and press Enter or Space) to collapse or expand it. Searching
opens matching categories without losing the previous collapsed state. Packs that define multiple
component groups offer an **All** filter and the individual groups, such as **Core** and **Shared**.
Clear the search or select **All** to return to a broader view. Drag matching components onto the
canvas as usual.

Use **Hide panels** at the top-right of the designer to hide Properties and Palette.
The same button becomes **Show panels**, restoring their previous width and selected tab.
Pending property edits are preserved; hiding the panels does not apply them.

### Importing an existing model

For module metadata and separate configuration JSON downloaded from core Ikasan or the Dashboard, select runtime import in the same dialog. See [Importing Ikasan runtime JSON](IkasanRuntimeJson.md) for component choices and settings that need review. **Tools → Ikasan Studio → Import & Export → Import Module…** also guides [bespoke source and local configuration import](SourceAssistedModuleImport.md) from the original checkout.

Importing `model.json` from **Create your Ikasan module** regenerates Studio-owned files
and aligns the root Maven POM with the imported meta-pack: Java 11 for V3.3.9 or Java 17
for V4.1.6, the Ikasan BOM and required component dependencies. Unrelated Maven settings
are retained. Existing compiler source/target settings (including legacy Java 7 values)
and an existing `maven.compiler.release` property are updated even when no dependency
changes are needed. Configure a matching installed JDK if Studio cannot select one.

For a separate local development database, see [independent H2](IndependentH2.md).

### Module port defaults

New modules default the H2 database port to the application HTTP port + 1 and the H2 web
console port to HTTP + 2. During initial configuration, untouched H2 defaults follow
HTTP-port edits. Explicit H2 values are preserved. Later HTTP-port edits do not change
saved H2 ports; use **Default** beside an H2 port to calculate it again. Port fields
validate the range 1–65535 and reject duplicate local service ports. Derived defaults do
not reserve ports; check other running projects/services when starting the application.
