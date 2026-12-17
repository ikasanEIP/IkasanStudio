Review the existing pack without editing it. Start with its HANDOVER.md, README.md,
AGENTS.md and .github/copilot-instructions.md. Check that a new developer can reproduce
the reference test with a clean clone and approved artifacts. Flag reliance on a previous
chat, local build, personal path or cached credentials. Follow the pack's rules and read
`docs/MetaPackCopilotGuide.md` and `docs/CustomMetaPackHandover.md` in the local IkasanStudio
checkout. Record the Studio commit. If only the kit is available, use the manuals under
`reference/` and `build-receipt.json` in the kit root, one level above `starter/`.
Identify any missing evidence or differences between the checkout and the kit.

Compare the exact runtime, JDK, generator API and tool versions. Trace one component through
its generated Java, Spring wiring, settings, regeneration and deployment. For each gap, give
the file, evidence, effect, owner, smallest fix and test. Separate pack changes from Studio,
application and CI work. Preserve the private pack ID and list intentional differences,
obsolete workarounds and checks still needed on site.
