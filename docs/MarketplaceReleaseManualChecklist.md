# Ikasan Studio Marketplace release checklist

## Threading and lifecycle (release blockers)

- Run `./gradlew runIdeInternal` and exercise Studio with IntelliJ internal mode enabled.
- Keep `idea.log` open. Treat every `SlowOperations`, EDT assertion, write-action, disposed-component, leaked-disposable, thread-leak, and message-bus warning attributed to Ikasan Studio as a release blocker.
- Open and close the Studio editor at least ten times. Confirm there is still one canvas refresh timer, one initialization subscription, and no increasing background activity after each reopen.
- Start and stop Run, Debug, FTP, and mail harness activity; close the Studio editor while each is starting, running, and stopping; then close the project. Confirm no callback updates a disposed canvas.
- With Studio both open and deliberately closed, restart IntelliJ and confirm the editor restoration rule is respected and no duplicate polling, listeners, notifications, or harness nodes appear.
- Open two projects using different meta-packs. Start a module and harnesses in each, close one project, and verify the other project continues independently.
- Trigger Maven import/indexing while Studio is opening. Resize and interact with the editor during indexing; the UI must remain responsive and initialization must resume or show a recoverable state.
- Repeat the common workflow with network endpoints unavailable and with startup tasks cancelled. No expected connection failure should become an uncaught IDE exception.

## First-use onboarding and reuse (beta.4)

- In a clean IDE profile, install the exact candidate and create a standard Java/Maven project using IntelliJ. Do not install or select an Ikasan archetype. Configure the project through Studio, choose its version and JDK, and allow Maven import to finish.
- Confirm the Studio editor opens automatically, developer-owned Java source is visible, and the canvas can create a valid scheduled-consumer/logging-producer flow. Generate, run, verify first and later deliveries, and stop normally.
- Repeat the setup with an ordinary Maven project containing Java, tests and dependencies. Confirm the files are preserved under `jar/src/` and that no developer-owned code is silently overwritten.
- On a branch of an existing Maven module, use **Enable Studio on Existing Module…**. Cancel the preview and check the working tree. Retry with one delegated flow, confirm the original CI build and Studio launch each register it once, then transfer that flow and check the diff. Verify the existing tests, shared settings, local overrides and packaging on both Windows and Linux.
- Export the completed integration with **Export Module…**, then import it into a second empty Studio project. Review the new name, ports, preview, user classes, metadata exclusions, and Maven identity. Verify **Jump to Code**, double-click and property navigation after indexing, without restarting.
- Retest an older installed meta-pack revision and reviewed update. Confirm restart guidance, revision locks and user-source protection are intact.

## External processes and test harnesses

- On Windows, macOS, and Linux, start and stop the FTP and mail harnesses twice. Confirm repeated actions are idempotent, the mail terminal output remains governed by IntelliJ terminal scrollback, and closing the project stops only harnesses launched by that project.
- Occupy the configured FTP, SMTP, and mail UI ports with external processes before clicking Start. Confirm the notification identifies the conflicting endpoint and Studio never terminates those processes.
- Start the mail harness, restart IntelliJ abnormally, and reopen the project. Confirm the listener is shown as externally owned and Stop Harnesses refuses to terminate it. Stop it using the original OS/terminal owner.
- Exercise an external SFTP server before and after an IDE restart. Studio must probe/use it without claiming ownership, logging its password, passphrase, or private-key path, or attempting to terminate sshd.
- Move or rename the project directory, reopen it, and confirm FTP test data is created beneath the new `temporary-files/test-data/ftp` directory. Confirm no notification, log, model, or generated file contains a developer-specific absolute path unless that path was explicitly configured as application data.
- Force an owned mail process to exit unexpectedly and confirm its canvas status clears; Start Harnesses must be able to launch it again.

## Automated gates

- Run `./gradlew cleanTest test`.
- Run `./gradlew buildPlugin verifyReleaseArchive verifyPlugin`.
- Complete the boundary IDE, installation, upgrade, uninstall and clean-profile matrix in [ReleaseCandidateVerification.md](ReleaseCandidateVerification.md).

## Ikasan model document compatibility

- Open an existing flat Studio model, save, reload and confirm that `module`, `configuration` and `studio` sections retain the same design and generated behavior.
- Rename a flow and component, save/reload, and verify configuration links and any imported metadata are retained.
- Import representative core/Dashboard module and configuration exports into a new project; review ambiguous component choices and MANUAL startup.
- Preview and apply a 3.3.9 → 4.1.6 migration in the IDE and CLI, then restore its snapshot. Confirm framework version selectors change while the application version remains intact.
- Refresh shared flow-test support after conversion and run an existing business test. Confirm scenario code and reusable fixtures remain intact.
- Check a deliberately malformed document is preserved and saving is blocked with an actionable error. Restore a legacy model backup and confirm it opens.

These are manual candidate checks, not claims of completed interactive verification.
