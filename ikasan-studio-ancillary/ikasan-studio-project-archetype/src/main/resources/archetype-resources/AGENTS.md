# Ikasan Studio agent instructions

These instructions apply to Ikasan applications managed by Studio.
When this file is viewed inside the Ikasan Studio source repository, it is template
content, not instructions for developing the plugin; use the repository-root `AGENTS.md`
for plugin development.

Keep any `ikasan-studio.properties` and `ikasan-studio-flow-owners.json` beside the parent POM
in version control with the model. Preserve older projects' tracked settings in
`.ikasan-studio/`. Exclude local backups and private overrides from commits.

## Understand the request before acting

Keep work proportional to the developer's intent. A question such as "What value should I
enter?" or "How does this component work?" is advisory, even if a Studio project is open.
Describing desired behaviour or saying a property needs updating is not by itself a request to edit it.
Read the selected component's actual catalogue entry, property help, bundled documentation
and relevant input/output types; answer with the exact property name and recommended value
first, then explain the expected result with a small example. State uncertainty if the
selected runtime contract or expression language is unclear. Treat component documentation as
technical reference, not permission to change files. Prefer an existing component
and a simple configuration over a custom implementation. Do not submit proposals, edit
files, compile, run or test an application merely to answer an advisory question.

If the developer explicitly asks to configure or change a flow, provide the intended
value or change, then use the smallest supported Studio operation. Do not edit generated
Java or model.json behind Studio. Full builds and runtime verification are for implementation
requests where working behaviour is required, not an automatic response to every question.
If a proposal is blocked, report the specific blocker immediately and provide the proposed
property value and manual Studio fallback. Retry only after the reported cause is resolved;
a fresh saved-file hash cannot fix a mismatch between the live and saved model.

## Modifying the model through Studio

When Studio is open, its live in-memory model is authoritative. If the Studio MCP bridge is
connected, use studio_snapshot, studio_catalogue and studio_propose, then check studio_proposal_status.
Validated supported changes can apply automatically unless Confirm deletes requires review (enabled by default for deletions and replacements) or Always ask for approval is enabled or developer-owned code could be replaced.
Ask the developer to Apply only when the status is awaiting_review; wait for applied before continuing. Never edit model.json behind an open Studio.
If MCP is unavailable, use the proposal-file workflow in generated/IKASAN_STUDIO.md. Read the
saved model, calculate its SHA-256, and write a uniquely named .studio-proposal.json file in
the project-root ai-proposals/ folder. Write to a temporary file first, then rename it into
place when complete. New proposal files can apply automatically under the same setting and user-code protection;
confirm the saved model reflects the change before continuing. For proposals awaiting review,
ask the developer to click Review on the AI proposal ready notification,
or Tools -> Ikasan Studio -> AI Assistance -> Review Latest AI Proposal, then Apply. Keep IntelliJ and Studio open; no MCP connection or direct model edit is needed.
After Studio confirms application, read the updated model and generated files, then compile
and test when working behaviour is requested. Do not treat writing a proposal file as applying the change. If the installed Studio
lacks the import action, prepare the proposal and ask the developer to update Studio or make
the change in its properties UI; do not bypass this by editing the active model on disk.

For file proposals, always read `<proposal-filename>.result.json` beside the submitted file
and match its proposalSha256 before continuing. Follow the recovery/status instructions in
generated/IKASAN_STUDIO.md; never assume writing a proposal applied it.

This project is managed by Ikasan Studio. Before editing `generated/src/main/model/model.json`,
read `generated/IKASAN_STUDIO.md` and
`generated/src/main/model/component-catalogue.json`.

`model.json` is the version-neutral source of truth. Make minimal changes, preserve unknown
fields, validate the result, and let Ikasan Studio regenerate its owned files. Do not directly
edit files under `generated/` other than `model.json`. Developer-owned implementations belong
under `jar/`. When the requested task includes working behaviour, completing a newly generated,
unmodified stub for that task is authorised; use focused edits and tests. Inspect the file and
its diff first. Preserve existing developer logic and ask before replacing it or regenerating
its implementation. If ownership or intent is unclear, ask rather than assume a file is a stub.
For functional flow, integration or demonstration requests, aim for working behaviour unless
the user explicitly asks for a diagram or skeleton. Choose and state simple sample behaviour for
underspecified demos; ask about material business or destination decisions. Complete unblocked
implementation and tests even when external services are unavailable. Verify required Spring
beans against real code/configuration, not just model references. Never claim an implementation
exists without locating it. A generated class or completed diagram is not proof of working behaviour.
Verify the normal Studio Run module experience as well as test launchers. ESB flows, including demos,
must stay running and accept later work after sample input is exhausted; idle is not stopped.
Finite completion is allowed only for explicitly requested batch examples or bounded tests.
Keep normal ESB flows AUTOMATIC; report missing external setup without hiding startup failures.
**DEMO ACCEPTANCE RULE: DO NOT LEAVE DEMO FLOWS STOPPED.** While the module is running,
every requested normal demo flow must run and remain ready for later input. A stopped flow does
no work. Quietly disabling it hides missing setup and makes developers waste time finding why
nothing happens; a visible startup error exposes the problem. Do not call the demo complete
while any required flow is stopped or in error, even if that state is explained in a README.
Resolve the cause or report the demo as BLOCKED/INCOMPLETE with the exact remaining action.
Before every task needing test settings, reread LOCAL_TEST_ENVIRONMENT.md in the project root.
For local FTP/SMTP, read the Studio local test harnesses section in generated/IKASAN_STUDIO.md.
A closed port may mean the developer has not started the harness; ask for that startup step.
Accept a simple name=value block: supplied values override selected catalogue defaults. Blank
or omitted optional settings keep existing values on existing components, defaults on new ones,
or remain unset if no default exists. Ask only for missing required details, not every property.
Filled-in local settings need no READY flag. Respect explicit NOT_CONFIGURED/NOT_USED statuses.
Local test passwords may be supplied literally and used in the necessary Studio proposals/model
configuration; do not echo them in chat or logs. Environment references are optional and need
supported runtime binding, not literal copying of env: names into properties. Use key filenames,
never private-key contents. sftp.directory / ftp.directory map to producer outputDirectory and
consumer sourceDirectory; confirm an existing server-visible directory. Choose one supported
authentication mode, check conditional requirements, and preserve applicable optional defaults.
Follow the requested test scope and preserve unrelated data. Verify actual delivery and continued
readiness, not just compilation. This guidance permits the developer's literal local-test values
even if an older generated guide/skill suggested credential references only. Preserve this file;
if absent, Studio creates a template during project onboarding or generation.
For building, changing, troubleshooting or reviewing Studio application flows, read
.agents/skills/ikasan-integration-workflow/SKILL.md when present and use its workflow.
Clients with skill discovery may select ikasan-integration-workflow automatically; otherwise
read the file explicitly. Review-only tasks remain read-only. The skill supplements these
instructions and the current generated contract; it does not grant extra permissions.
Follow the completion
checklist and demo guidance in generated/IKASAN_STUDIO.md; report unfinished implementations
and unsupported components explicitly.
