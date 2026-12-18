# Enable Studio on an existing module

Use **Tools → Ikasan Studio → Enable Studio on Existing Module…** to work in the checkout you already build. The first review shows the flows, their components and the Java builders Studio can identify. You can cancel at the file preview to leave the checkout unchanged.

For a side-by-side evaluation, use [Import Module](SourceAssistedModuleImport.md) in a new Studio project instead. That workflow compares two separate directories.

## Before you start

- Open the Maven **root** in IntelliJ. The root POM must list `jar` as a module, with `jar/pom.xml` producing a JAR and Java under `jar/src/main/java`. The first run needs an unused `generated/` directory name. Commit or save your work and use a branch for the review.
- Have runtime module JSON from the running application or an exported Studio `model.json`. Java source alone cannot establish the live topology. Check the selected pack, JDK and application module name. Use an empty application package for the Studio launch so its Spring scan is separate from the old bootstrap.
- Keep the original build available. Record how it starts, how CI packages it and at least one expected input and output for each flow you intend to change.

## Review and apply

1. Fetch the runtime metadata or supply JSON. Review any proposed component mappings. Check that the displayed flows and component names match the application.
2. **Leave a flow unchecked** to use the original Java builder. The preview must show one corresponding source location. Studio looks for a public Spring configuration with a single public `@Bean` returning an Ikasan `Flow` and a single literal `getFlowBuilder("…")` with the exact flow name. A generated delegate imports that configuration and requests the original bean by name. The original builder still needs its own injected dependencies.
3. **Select a flow** to generate its builder from the Studio model. If the original builder is ambiguous, review the code before selecting it. You can cancel and use a separate destination if the original cannot safely be isolated. The original Java remains on disk.
4. Optionally add library checkouts with **Add Directory…**. Point to Maven roots, for instance the shared components and Ikasan core. Studio reads matching public declarations, factory signatures and Maven coordinates locally. It records version differences and unknown versions in the report. It does not build or copy these checkouts. A matching declaration alone cannot establish that a Spring bean exists at runtime. The destination still needs the correct dependencies and repository access.
5. Leave **Propose Spring registrations and factory edits** selected to include proposed wiring in the diff. Inspect each change to an existing factory, including return types and aliases. Clear the option and preview again to omit these changes. The separate JDK option lets Studio apply a matching installed JDK to IntelliJ and Maven. It starts unchecked.
6. Choose **Review Proposed Changes**. Inspect the report, Maven changes, generated Java, configuration and any edits under `jar/src`. Check the Boot entry point and versions. Studio adds generated sources and resources to the application POM. Maven model serialization can change formatting and comments.
7. **Apply and Check Dependencies** saves those files, refreshes IntelliJ and continues into the Maven and Spring review. Review any additional adapters before saving them. Check `jar/import-reviews/` for the remaining work. A Maven failure or a cancelled follow-up leaves the first changes on disk. Use Retry in the review after fixing resolution.

## Ownership and deployment

Commit `ikasan-studio.properties`, `ikasan-studio-flow-owners.json` and `generated/src/main/model/model.json` together. Earlier adoptions keep their [original project settings and ownership paths](ProjectLayout.md#studio-project-settings). Studio protects the saved definition of each delegated flow. Change its builder in Java or run **Enable Studio on Existing Module…** again to transfer it to Studio before editing its diagram. Subsequent reviews use the saved model. Transferred flows stay selected. There is no automatic reverse synchronization of Java edits back into the diagram.

The original parent, `bin/` and `distribution/` remain under your control. Studio Run and Debug use `org.ikasan.studio.boot.Application`. Where an explicit Spring Boot plugin has no configured main class, the review proposes pinning the unique original launcher for Maven. Check inherited plugins and any broad component scans in the old launcher. Switching the CI entry point to the Studio application is a separate deployment decision.

Studio uses existing `config/<module>.properties` and `jar/src/test/resources/<module>-override.properties` where available. Missing files are seeded. Keep machine-specific values under `config/local/`. See [the layout and precedence guide](ProjectLayout.md). If a generated resource would collide with a resource in `jar/src/main/resources`, Studio stops so you can compare them in a separate project.

Build with the project JDK and `mvn clean verify`. Exercise both launch paths if you still deploy the original one. Confirm exactly one instance of each expected flow, test delivery, check that the flows stay ready while idle, and send a second input without restarting. Verify the actual distribution and configuration source in CI.

## Recovery

Studio rechecks the reviewed inputs before writing. If source, build settings or relevant library declarations change, preview again. A failed write attempts to restore the changed files. Backups of replaced files are under `.ikasan-studio/setup/`. For a manual rollback, compare the branch diff with the report, restore the replaced files from version control or the backup and remove only files introduced by the review. Keep any subsequent developer edits. Reload the Maven project after restoring it.
