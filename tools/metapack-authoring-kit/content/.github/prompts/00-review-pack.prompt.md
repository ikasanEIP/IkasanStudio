Review the existing pack without editing it. Use the kit's `reference/MetaPackCopilotGuide.md`,
`build-receipt.json` and the pack's own instructions. The kit root may be one level above
`starter/`. Identify missing evidence if you cannot read those files.

Compare the exact runtime, JDK, generator API and tool versions. Trace one component through
its generated Java, Spring wiring, settings, regeneration and deployment. For each gap, give
the file, evidence, effect, owner, smallest fix and test. Separate pack changes from Studio,
application and CI work. Preserve the private pack ID and list intentional differences,
obsolete workarounds and checks still needed on site.
