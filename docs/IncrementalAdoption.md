# Incremental adoption of Ikasan Studio

**Design and delivery plan, 21 December 2026.** See [Enable Studio on an existing module](ExistingModuleAdoption.md) for the features available in this checkout.

## Goal

A team should be able to use Studio for its next change while keeping its current Ikasan version, Java baseline, source layout, tests and deployment process. Enabling Studio, handing over a flow and upgrading Ikasan are three separate decisions. A team can keep some Java builders indefinitely.

The first useful outcome is to see what is running and where its Java builders live, even if the installed palette cannot describe every component. The next is to change a single flow and prove that all the others still work.

## Ownership

| Scope | Authority | What Studio should do |
| --- | --- | --- |
| Existing flow | Original Java builder | Display the observed topology, identify the builder and delegate to exactly one original Spring bean. Keep the flow read-only until an explicit transfer. |
| Transferred flow | Saved Studio model | Generate module and flow wiring. Reuse reviewed component references alongside native components. |
| Existing component | Application or library | Retain its implementation, tests, registration and configuration identity. Navigate to the declaration when available. |
| Native component | Model and selected meta-pack | Generate normal Studio wiring and respect developer ownership of implementation code. |
| Application build | Existing project | Keep the original entry point, Maven settings and assembly under team control. Review any build integration separately from the decision to deploy a new launcher. |

There must be one active builder per flow in each launch. A read-only inventory is evidence from a point in time. It cannot be applied as a generation plan. Recheck the checkout, model and library versions before writing. Never infer a factory from an interface, a display name or the order of components alone.

## Delivery sequence

1. **Inspect and protect the existing project.** Offer local discovery before model conversion. Compare observed flows with Java candidates, including ambiguous and unmatched cases. Keep the first change small and previewable. Preserve existing dependency management during ordinary regeneration. Exercise the original Maven commands before and after adoption.
2. **Transfer one flow at a time.** Extend today's whole-flow delegation with typed references to existing beans and factory calls. Show ownership and navigation on the canvas. Preserve qualifiers, argument order, configuration IDs and prefixes. Block transfer if the evidence is insufficient. Support retaining a whole original flow when its individual components cannot be represented. Do not invent placeholder implementations.
3. **Support organisation-specific analysis outside Studio.** Use the module metadata for topology, application source for construction, and the matching library checkout and resolved artifacts for the factory contract. Private tools can correlate these with the installed pack and propose mappings. An optional assistant can guide this review. Keep the analysis repeatable without an assistant, and keep private rules, fixtures, source, paths and credentials in the organisation's own repository. Public tests use synthetic examples.
4. **Compare behaviour.** Extend the existing [verification tools](CommandLineMigration.md) to compare pre-adoption and adopted projects. Record the actual launcher, dependency versions, test identities and outcomes, flow registrations, configuration sources and distribution contents. Distinguish failed checks from missing evidence. Test rollback and repeated generation.

## Current implementation

Step 1 builds on Studio's whole-flow delegation for Maven reactors with a `jar/` application. Use [Inspect Existing Flows](ExistingModuleAdoption.md#inspect-without-changing-the-checkout) in IntelliJ or [inspect-adoption](CommandLineMigration.md#inspect-an-existing-module) in an external tool. The report can show a component whose implementation is unavailable. The current adoption review still needs a valid Studio model for the entire module. Transferring a flow containing an arbitrary external factory call remains future work.

The [canvas shows which flows are Java managed](ExistingModuleAdoption.md#work-with-java-managed-flows). Developers can inspect a retained flow, jump to the original Java builder or review a single transfer. Other flows keep their owners. This part of step 2 works at the whole-flow level.

The default for new adoptions is to keep the application's Maven settings. The initial preview adds build integration for generated sources and resources and can pin the original launcher. Subsequent generation leaves the application POM with the team. Existing projects keep their recorded behaviour. Spring registration and factory edits require an explicit choice.

To reproduce the automated example from the Studio checkout, use Maven on the path and JDK 17 for the example application. The command runs the adoption tests including the Maven integration test.

```sh
./gradlew test -PstudioDistributionMaven=V4.1.6 --tests '*ExistingModuleAdoptionTest'
```

The example runs `mvn clean verify` three times in the same temporary reactor. It starts with two original Java flows, delegates both, then transfers **Orders** while **Audit** remains delegated. The original Spring test stays unchanged. A separate test checks registration and injection through the Studio module after adoption. It uses mocked Ikasan builders. Actual delivery, configuration binding and deployment require the pilot below.

## Boundary for an optional private tool

The organisation can keep its own rules and assistant instructions alongside its private pack. A local tool can read the JSON report, follow each candidate to the application source, and check the calls against a library checkout matching the resolved JAR. For each proposed mapping record the file and line, declared and concrete types, factory method and arguments, bean qualifier, configuration identity, library revision and any unresolved evidence. Show conflicting matches to a developer. Keep the original flow in Java when the mapping cannot be established. The public plugin does not need to run private scripts or receive private examples.

## Pilot acceptance

Try one application using standard Ikasan components and one using an external component library. Choose modules with several flows and meaningful existing tests. Start each comparison from the same source revision, runtime, JDK and repository settings. Work on a branch.

- Record the unmodified project's `mvn clean package` and `mvn clean verify` results and the tests actually run. Capture representative input, output, routing and error behaviour.
- Inspect the project without changing it. Review the proposed file changes and retain the existing builders first. Confirm the original code, tests, scripts, parent POM and distribution remain intact.
- Transfer one flow, add one native component, and leave another flow delegated. Run both Maven commands without IntelliJ or an assistant. Check that every original test still runs and that a separate test exercises the generated wiring.
- Exercise the original and proposed launchers in isolated environments. Keep competing consumers away from live endpoints. Check exactly one registration per flow, correct output, idle readiness and a later delivery on the same instance without restart. Check the intended behaviour change separately.
- Confirm a second generation with unchanged inputs leaves no additional tracked changes. Verify the actual packaged launcher and assembly through the team's normal deployment process before switching over. Demonstrate recovery of the original application.

The pilot remains incomplete until there is evidence for these checks. A passing legacy suite alone can miss a broken generated builder.
