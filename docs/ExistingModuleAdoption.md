# Enable Studio on an existing module

Use **Tools → Ikasan Studio → Enable Studio on Existing Module…** to work in the checkout you already build. Start with a read-only inspection. You can then review file changes and decide which flows to hand over. You can do this on the existing Ikasan version when a compatible pack is available.

For a side-by-side evaluation, use [Import Module](SourceAssistedModuleImport.md) in a new Studio project instead. That workflow compares two separate directories.

## Before you start

- Open the Maven **root** in IntelliJ. The root POM must list `jar` as a module, with `jar/pom.xml` producing a JAR and Java under `jar/src/main/java`. The first run needs an unused `generated/` directory name. Commit or save your work and use a branch for the review.
- For adoption, have runtime module JSON from the running application or an exported Studio `model.json`. Java source alone cannot establish the live topology. Check the selected pack, JDK and application module name. Use an empty application package for the Studio launch so its Spring scan is separate from the old bootstrap.
- Establish a baseline with your usual build and test commands, for example `mvn clean package` and `mvn clean verify`. Record which tests run, how the application starts, how CI packages it and at least one expected input and output for each flow you intend to change.

## Inspect without changing the checkout

In the runtime import view, choose **Inspect Existing Flows…**. This reads Java sources and the POMs from disk. No running application, library checkout or matching pack is required. Fetch or paste runtime module metadata and inspect again to compare exact flow names. The [offline CLI](CommandLineMigration.md#inspect-an-existing-module) provides the same evidence as JSON.

Check flows with multiple candidates, no candidate or no corresponding runtime entry. The report includes candidate bean locations, application launchers and injected fields to investigate. Component names and declared types come from the runtime metadata in the order supplied. They do not establish routing order, the concrete implementation behind an interface or which beans Spring actually registered.

Inspection works even if the palette cannot represent a component. Applying changes still requires a valid Studio model. Stop at inspection if the model would lose application behaviour. See the [incremental adoption plan](IncrementalAdoption.md) for proposed support for external implementations.

## Review and apply

1. Fetch the runtime metadata or supply JSON. Review any proposed component mappings. Check that the displayed flows and component names match the application.
2. **Leave a flow unchecked** to use the original Java builder. The preview must show one corresponding source location. Studio looks for a public Spring configuration with a single public `@Bean` returning an Ikasan `Flow` and a single literal `getFlowBuilder("…")` with the exact flow name. A generated delegate imports that configuration and requests the original bean by name. The original builder still needs its own injected dependencies.
3. **Select a flow** to generate its builder from the Studio model. If the original builder is ambiguous, review the code before selecting it. You can cancel and use a separate destination if the original cannot safely be isolated. The original Java remains on disk.
4. Optionally add library checkouts with **Add Directory…**. Point to Maven roots, for instance the shared components and Ikasan core. Studio reads matching public declarations, factory signatures and Maven coordinates locally. It records version differences and unknown versions in the report. It does not build or copy these checkouts. A matching declaration alone cannot establish that a Spring bean exists at runtime. The destination still needs the correct dependencies and repository access.
5. Leave **Keep existing Maven dependencies and compiler settings** selected to manage dependencies yourself. This is the default for new adoptions. **Propose Spring registrations and factory edits** and the option to apply an installed JDK start unchecked. If you enable wiring changes, inspect each change to an existing factory, including return types and aliases.
6. Choose **Review Proposed Changes**. Inspect the report, Maven changes, generated Java, configuration and any edits under `jar/src`. Check the Boot entry point and versions. Cancel at the preview to leave the checkout unchanged.
7. **Apply and Check Dependencies** saves those files, refreshes IntelliJ and continues into the Maven and Spring review. Review any additional adapters before saving them. Check `jar/import-reviews/` for the remaining work. A Maven failure or a cancelled follow-up leaves the first changes on disk. Use Retry in the review after fixing resolution.

## Who maintains the application POM?

On the first review Studio proposes adding generated source, test and resource roots to `jar/pom.xml` and may pin the original Boot launcher. With the default `preservePom=true`, Studio inserts only the required build elements and checks that the result matches the proposed Maven model. Later flow transfers and ordinary generation leave this POM as it is. Compare the report's pack dependencies with your effective Maven build, including anything inherited. Add any missing dependencies yourself, including those for new components.

Clearing the option allows Studio to apply the pack's Maven settings, which can rewrite versions, comments and formatting. Studio records the choice in the project settings. Existing adoptions without the setting retain their previous behaviour. Use a Studio version that understands this setting across the team. Review explicit version migrations separately.

## Ownership and deployment

Commit `ikasan-studio.properties`, `ikasan-studio-flow-owners.json` and `generated/src/main/model/model.json` together. Earlier adoptions keep their [original project settings and ownership paths](ProjectLayout.md#studio-project-settings).

## Work with Java-managed flows

A lock and **Java managed** beside the flow name mean its original Spring bean still builds the flow. Click a flow or component to inspect its saved properties. Double-click it or choose **Go to Java Flow Builder** to open the original bean method. Make changes to that flow in Java. The diagram shows the saved model and does not automatically track later Java edits.

Studio blocks drops, moves, renames, deletions and edits on these flows. You can still drag a new flow onto empty canvas and edit Studio-managed flows alongside them. Project-wide reference replacement skips Java-managed flows.

### Transfer one flow

1. Save your files and apply or cancel pending property edits. Compare the diagram with the current Java builder. If they differ, resolve the differences before transferring.
2. Right-click the flow or one of its components and choose **Transfer Flow to Studio…**. Only this flow changes owner. Previously transferred flows stay selected. To review several transfers together, use **Enable Studio on Existing Module…** again.
3. Choose **Review Proposed Changes**. Check the generated builder and the ownership file. Cancel to keep the current arrangement, or apply the changes and let Studio reload the project.

Studio now generates that builder from the saved model. The original Java file and tests stay in place. There is no reverse transfer action. To undo a transfer, restore the reviewed changes together from version control or the backup.

## Check the launchers and tests

The original parent, `bin/` and `distribution/` remain under your control. Studio Run and Debug use `org.ikasan.studio.boot.Application`. Where an explicit Spring Boot plugin has no configured main class, the review proposes pinning the unique original launcher for Maven. Check inherited plugins and any broad component scans in the old launcher. Switching the CI entry point to the Studio application is a separate deployment decision.

Studio uses existing `config/<module>.properties` and `jar/src/test/resources/<module>-override.properties` where available. Missing files are seeded. Keep machine-specific values under `config/local/`. See [the layout and precedence guide](ProjectLayout.md). If a generated resource would collide with a resource in `jar/src/main/resources`, Studio stops so you can compare them in a separate project.

Repeat the original build and compare the tests that ran with your baseline. A test of the old Java builder can still pass after its flow is transferred. Test the new wiring separately. Exercise both launch paths in isolation if you still deploy the original one. Confirm exactly one instance of each expected flow, test delivery, check that the flows stay ready while idle, and send a second input without restarting. Verify the actual distribution and configuration source in CI.

## Recovery

Studio rechecks the reviewed inputs before writing. If source, build settings or relevant library declarations change, preview again. A failed write attempts to restore the changed files. Backups of replaced files are under `.ikasan-studio/setup/`. For a manual rollback, compare the branch diff with the report, restore the replaced files from version control or the backup and remove only files introduced by the review. Keep any subsequent developer edits. Reload the Maven project after restoring it.
