# Testing with harnesses

Open the **Harness** cog on the canvas to see the tests available for each flow and component.
It appears as soon as the module supports a component test or harness override, including
on an imported module before you create a JMS reader or start the module.

- **Component tests** lists actions such as **Send Test Message**, **Trigger Now** and
  **Check for files**. Start **Debug module** to enable consumer tests.
- **Create test JMS consumer flow** is available for supported producers while the module
  is stopped as well as while it is running. Review the [diversion behaviour](#jms-readers)
  before enabling a reader.
- **Harness overrides** appears when there are connections to configure for the next launch.
  Opening the cog alone leaves those selections unchanged.

Use test endpoints and restart the module whenever generated configuration changes.
The toolbar shows Harness Start and Stop for FTP, local SFTP and mail servers.
JMS readers use the module's configured broker.

The Harness group distinguishes ownership from availability. A green badge and **running here** mean this project owns running servers. An amber badge and **shared only** mean its own servers are stopped but a shared/external SMTP listener is available. **Stopped here** means neither is reported. Hover over Stop for ownership details. Stop remains available for recovery of an untracked local mail harness; a shared server does not become owned by this project.

## Mix harness and configured connections

Open the **Harness** cog and select components under **Harness overrides**.
Each checkbox enables harness-owned connection settings for one
component while preserving that component's configured properties. For example, use the
local SFTP harness for one consumer and the local email inbox for one producer while
another SFTP connection and JMS connection retain their development-region settings.

The choice is saved in the selected IntelliJ Application Run/Debug configuration. Studio
Run/Debug carries the current selection across when switching between its Run and Debug
variants. Separate saved configurations can hold different combinations. The generated
`generated/src/main/resources/studio-harness.properties` and `StudioHarnessOverrides.java`
are Studio-owned output; regenerate them rather than editing them. The properties file
uses a separate namespace and cannot enable connections merely by being packaged.
Imported local properties continue to provide baseline values. Enabled harness connection
settings take precedence for the selected component only.

The cog tooltip shows the next-launch override count and, while a module runs, the
running override count, together with the component names. An **H** on a component marks a selected
or active override; its tooltip and properties-panel status distinguish running use from
next-launch selection. Component fields continue to show configured values. **Manage
harness overrides…** opens the same selection dialog without an override-value editor.

Changes apply on the next application launch. Existing processes retain their original
selection. Each overridden endpoint uses a distinct runtime configuration resource ID, so
saved development configuration cannot replace harness values or be overwritten by them.
Disabling an override restores the normal configured resource ID on the next launch.
No launch selection or generated file contains ephemeral SFTP credentials; those are supplied
in memory by the project-owned server at launch.

Start selected file/mail harnesses with **Harness Start**, then Run or Debug the module.
FTP and SFTP overrides use separate project-owned servers on allocated loopback ports;
email overrides use the local SMTP inbox on port 1025, which may be shared. A selected file harness
must be running before launch. Port conflicts are reported rather than selecting a different
external endpoint. JMS selection diverts to its existing reader's private test destination;
it continues using the configured broker and does not start a broker.

Selecting overrides chooses the connection settings; use **Harness Start** to start the
local services. Each project's FTP server binds directly to an OS-allocated port and
uses that project's `temporary-files/test-data/ftp` directory. Studio injects the actual
host, port, credentials and data root into selected Application Run/Debug launches.
Two projects can run FTP harnesses concurrently; stopping one does not stop the other.
The canvas and FTP server details use the allocated endpoint. Changing a component's
`remotePort` changes its normal endpoint, not the selected local override. FTP servers
started without overrides continue to honour their configured address and port.
Stop an explicitly configured FTP server before switching that project to local overrides.
Stopping a module does not stop its IDE-owned harness. If you stop/restart a harness,
relaunch its module to pick up the new port. Existing generated harness adapters that
read `studio.harness.ftp.*` properties work with the launch-injected endpoint without
regeneration; the static generated port default is superseded only for selected launches.

Regenerate existing projects before first use. For a V5.1.0 project locked to an older
adapter revision, explicitly adopt revision **1.0.8** first. The generated inventory permits
normal IntelliJ Application launches when the Studio editor is closed. Maven, JUnit and
command-line launches do not automatically enable Studio harness overrides.

## AI-assisted demonstrations

The generated `IKASAN_STUDIO.md` and new `LOCAL_TEST_ENVIRONMENT.md` templates explain
that these servers are started explicitly in Studio. A closed port during implementation is not
proof of missing infrastructure. Agents should ask the developer to start the appropriate harness,
confirm its details, keep flows AUTOMATIC, and verify delivery afterwards. A demo awaiting a
harness is incomplete; disabling its flows hides the outstanding setup.

## Email

Right-click an Email Producer or its endpoint and choose **Start Test Mail Server**.
Enable its local harness override to use MailHog while retaining the producer's configured
SMTP connection. Studio no longer rewrites other producers to align them with the inbox.
If a producer has incompatible configured settings and no override, Start opens the
selection dialog. Apply the selection, then start the harness. **Show Test Mail Server
Details** shows the effective local address and inbox.

The web inbox is at `http://127.0.0.1:8025`. Use **Stop Test Mail Server**, or stop the process in its Terminal tab. Studio will not replace or stop an unrelated listener it cannot establish ownership of.

MailHog captures mail locally. Producers still configured for a real SMTP server continue using that server. The first start downloads MailHog v1.0.1 from GitHub and caches its executable in IntelliJ's system directory. Platform support follows the available MailHog binaries; macOS uses the Intel binary and Apple Silicon requires an appropriate translation environment. A download, execution or port failure appears in notifications or the Terminal output.

## FTP and SFTP

For a supported local FTP Consumer or Producer, choose **Start Test FTP Server**, then **Show Test FTP Server Details**. The details provide the configured address, credentials and test-file location. The server includes `test-file.txt`; use **Show Test FTP Directory** to add test files, or **Open Test FTP File** to inspect the example. A consumer's source directory is `/` within the harness root. Configure producer output paths to match the test server's directories.

For a paired demonstration, use `/` for both the producer output and consumer source unless you have created a subdirectory through **Show Test FTP Directory**. A remote `/studio-demo` means `studio-demo` inside the harness root, not a directory in your source project. Verify it exists and the account can list, read, write and rename there before starting either flow. A producer's create-parent-directory option does not guarantee the directory exists before a consumer polls. `ClientCommandCdException` means directory access failed; check the path and permissions.

Use **Stop Test FTP Server** when finished. The server is project-owned and stops on project disposal. Its files use the configured test directory, by default `temporary-files/test-data/ftp` under the project; see Local working files below. Only one FTP server configuration is active per project. TCP ports remain shared across projects.

### Local or external SFTP

Right-click an SFTP Consumer or Producer and choose **SFTP test harness…** to open
the component selection dialog. Enable each connection that should use Studio's local
Apache MINA SSHD server. Other SFTP connections retain their configured external server.
No installed SSH service or Docker is needed.

Use **Harness Start** before launching and start it again after **Harness Stop**. Closing
the project stops its owned server. The canvas server node links only the components using
the local harness for the running launch, or the next selection when no module is running.
Changing a next-launch selection does not change the running module's connections.

Use **Show local test SFTP files** to inspect `temporary-files/test-data/sftp/home`.
Each selected component uses a stable `component-<encoded identity>` directory; **Browse
remote files…** opens the appropriate component directory. Files remain across stops.
Use fresh filenames when duplicate detection or overwrite protection is enabled. Local
consumers use minimum file age zero; filename patterns, schedules and other processing
settings still apply. Consumers and producers have separate directories.

The server supplies its host key and ephemeral credentials. The browser verifies that key;
the Ikasan connector retains its version-specific host-key behavior. External browsing
uses the component's configured connection. Local endpoints use separate runtime IDs;
local records may remain in the module's development database.

Generated JUnit flow tests retain their separate self-contained SFTP fixtures; see [Flow testing](IkasanFlowTesting.md). Both harnesses use Apache MINA SSHD, but runtime files and lifecycle are project-owned, while JUnit owns its temporary directories. Sending a synthetic payload downstream does not test SFTP connectivity, authentication or scanning.

## JMS readers

Open the **Harness** cog or right-click the JMS producer and choose **Create test JMS consumer flow**.
Studio checks the producer's model settings for an ActiveMQ JNDI factory and a `vm://` provider URL.
The reader has its own configuration ID, including when the producer was imported with an explicit ID.
Before launching, check the producer's selection under **Harness overrides**. Enabling it diverts
messages to the reader's private test destination on the next launch. Disable it to restore the
configured destination without deleting the reader. Run in Debug mode and use **Jump to Debug Component**
on the harness node to place a breakpoint and inspect messages.

Messages are consumed, not copied, forwarded or replayed. Messages already on the original destination can still reach its normal consumers. Older readers created without diversion share the original destination. Use **Message Consumption Warning...** for the relevant warning. Remove the reader using **Remove test harness**, then regenerate/restart to restore the producer's configured destination. The reader still needs a functioning JMS provider; it is not an embedded broker. See [JMS object messages](JmsObjectMessages.md) for serialization and trusted-package requirements.

## Send a message or trigger a real scan

Start **Debug module**, wait for startup, then use **Send Test Message** on a supported Consumer. This sends a chosen payload into downstream processing through the running module's local Studio endpoint. Selected FTP/SFTP payloads bypass remote scanning and duplicate detection. Selected local files bypass scheduled discovery, filename matching and post-processing, and must be readable by the module process.

Use **Check for files** to exercise the real scheduled consumer acquisition path. For local files, **Show scan directory** identifies the running configuration. Normal minimum file age, filename patterns and duplicate detection still apply; FTP/SFTP defaults can ignore files younger than 120 seconds. Confirmation means the asynchronous scan was requested, not that a file was delivered. Default and custom Scheduled Consumer message providers still determine the event produced by a real trigger.

Harness success checks the exercised path only. Test error handling, retries, credentials, TLS, transport semantics and business transformations against representative external systems before deployment. Debug copy helpers do not guarantee isolation of mutable payloads.

### Two different test paths

For supported file consumers, a real scan exercises acquisition rules. Synthetic injection starts downstream processing with a selected payload.

```mermaid
flowchart TB
    S["Check for files"] --> C["Consumer acquisition<br/>Configured scanning rules"]
    F["Configured source<br/>Local files or FTP/SFTP server"] --> C
    C -->|"Accepted event"| D["Downstream flow components"]
    I["Send Test Message"] --> E["Module's local test endpoint"]
    E -->|"Selected payload: bypass acquisition"| D
    D --> P["Producer"]
    P --> O["Configured destination<br/>May receive real writes or sends"]
```

A successful injected message does not verify source connectivity, filename filters, duplicate detection or post-processing. Neither path substitutes for checking the received result.

### SFTP identities

Existing private keys commonly live under the user home in `.ssh` (for example `id_rsa` or `id_ed25519`), and trusted host entries in `.ssh/known_hosts`. Confirm the actual identity, connector format support and server authorization; filenames are not guarantees. Use resolved absolute paths readable by the module process, not an unexpanded `~` or an invented project-local key. Keep private keys out of source control and AI messages. Verify server fingerprints through a trusted source; collecting a key with `ssh-keyscan` alone does not authenticate it.

### Browse SFTP directories

Right-click an SFTP Producer or Consumer, or its external endpoint icon, and choose **Browse remote files…**.
The browser starts with the producer's `outputDirectory` or consumer's `sourceDirectory`,
using that component's host, port, username and authentication settings. It connects directly
from the IDE; the module does not need to be running, and directories can be outside the project
or on another machine.

Review the connection dialog before connecting. Overrides apply only to that browser and are
not saved to the model. Replace `${…}` placeholders with actual values: the browser does not
load the module's runtime environment, Spring profiles, or custom directory URL factories.
A password takes precedence over a private key; clear it to use the key, and enter its
passphrase if necessary. Local key and known-host paths accept `~/` and project-relative paths.
The server must already have a trusted entry in the selected `known_hosts` file (default
`~/.ssh/known_hosts`). Unknown or changed host keys are rejected; verify fingerprints through
a trusted channel before updating that file. SSH agent and jump-host configuration are not
imported from OpenSSH configuration.

- Double-click a directory, enter a path and choose **Go**, or use **Up** and **Refresh**.
- Select a regular file and choose **Download…**, then a local folder. Existing local files
  are never overwritten.
- Select regular files and choose **Delete Files…**. Confirm the server, directory and filenames
  before deletion. This is permanent and cannot be undone. Directories and symbolic links
  cannot be downloaded or deleted through this browser.

Network operations run in the background; closing the browser cancels its current request.
Listings are limited to 10,000 entries, with a visible message when truncated. Refresh after
external changes or a failed operation. A batch deletion can partially succeed; review its
reported count and refresh the listing before retrying. Files may also be consumed, moved or
recreated by a running flow while the browser is open.

Deleting remote files does **not** clear persisted duplicate-detection records. Use
**View File Duplicate History…** separately when investigating why a consumer ignores a file.
Browsing verifies access with the browser's settings; it does not prove delivery by the module.

### Event-generating sources

Flows normally remain running while idle and accept later input. Verify first delivery, idle
readiness and later delivery in the same running flow. Unexpected **Stopped** or error states
need investigation even if the first message arrived. A custom finite provider may end a flow;
reserve that behaviour for explicitly bounded batch scenarios. Sources need pacing and
cancellation, not a busy loop to keep a Running label.

Generated business flow tests provide controllable fixtures, including `submitNow` for the
sample generic consumer and scheduled-event triggers. See [Flow testing](IkasanFlowTesting.md).

## Inspect locally excluded events

With the module running, right-click the module or a flow in Studio and choose **View Excluded
Events...**. A flow action pre-fills its name; clear the filter to search all flows. Refresh,
Previous and Next browse 20 records per page. Optional date filters use
`yyyy-MM-dd'T'HH:mm:ss` in the module server's timezone.

The read-only viewer queries the module's `/rest/exclusion/` API, not H2 directly or the
Dashboard. It shows time, flow, event identifier and harvested status for records still retained
locally. Selecting a row shows its error URI and stored event. Readable UTF-8 is previewed;
binary/serialized events are shown as Base64 without deserializing application objects.
Previews are limited to 32,768 characters and responses to 4 MiB. Narrow the search if a response
is too large. The viewer does not replay, delete or mark events harvested.

Like Studio's existing runtime controls, this uses localhost, the configured module HTTP port
and generated context path, with the seeded `admin/admin` account. Changed credentials or
missing `ALL`/`WebServiceAdmin` authority produce an access-denied message; custom credentials
are not currently configurable in this viewer. Start the module and wait for startup before
refreshing. Local retention/housekeeping determines what remains visible after harvesting.

## Inspect file duplicate history

Right-click the module and choose **View File Duplicate History...** while it is running.
Alternatively, right-click an FTP or SFTP consumer to open the same viewer with its configured
`clientID` already filled in. The filter remains editable: runtime configuration overrides can
make the running value differ from the Studio model. The module action starts with all clients.
The read-only viewer uses `/rest/filefilter/search`, available in the supported Ikasan 3/4
sources, to show retained FTP/SFTP file-transfer filter records. Search by client ID or file
path/criteria, with `%` for any text and `_` for one character; leave filters blank for all.
Pagination displays 20 records at a time, with size, last-modified and record-created timestamps.
Select a row for its ID, last-accessed value and an explanation of duplicate matching.

When duplicate filtering is enabled, the connector checks client ID and size, plus path and
last-modified time according to its configured matching flags. These are retained filter
records, not failed-event exclusions, proof of final delivery, or an audit of every skipped scan.
The API does not provide a flow-name mapping or a live explanation for a particular remote file;
use the consumer configuration and stored values together. Filename patterns and minimum age
can also prevent pickup. Local-file consumers may use different acquisition state and are not
covered by this FTP/SFTP store viewer.

Like the exclusion viewer, this uses the module-local runtime connection and seeded admin
credentials, and is bounded to a 4 MiB response. It cannot delete records or reset duplicate
protection. No direct H2 access or Dashboard is required. The framework owns retention and
paging order, so refresh from the first page if records change while browsing.

## Inspect wiretap captures

Right-click the module, a flow or a component and choose **View Wiretap Events...**.
Flow and component actions prefill the corresponding filters. Enable wiretap capture using
Studio's wiretap controls and process events, then click **Refresh**. An empty page can mean
capture was not enabled, filters do not match, or records have expired/been removed.

The read-only viewer uses the module-local `/rest/wiretap/` API supported by Ikasan 3/4.
It displays the newest captures first, 20 per page, with flow, component, event ID and harvested
status. Select a row for its record ID, related event ID and stored text payload (up to 32,768
characters). Payloads are displayed as plain text, never executed or deserialized.
Optional date filters use the module server's timezone. Existing runtime-viewer credentials,
timeouts and the 4 MiB response limit apply. The module must be running; Dashboard and direct
H2 access are not required. The viewer does not create triggers, replay or delete events.

### Local working files

The default FTP harness root is `temporary-files/test-data/ftp` beneath the project.
Generated application properties set `narayana.log-dir=./temporary-files/transaction-logs`
(relative to the application's working directory). Override it in external configuration
when a deployment requires another location. New projects ignore `/temporary-files/` in Git;
add that rule to existing projects too.

For an existing project, stop the module and harness before relocating data. Preserve the
old transaction-log directory and move its entire contents to the configured new directory
before restarting; do not merge two transaction stores or delete unresolved recovery records.
Move wanted FTP fixture files from `test-data/ftp` to `temporary-files/test-data/ftp` and update
any endpoints explicitly configured with the old path. Studio does not move existing data.

Despite the name, `temporary-files` is not automatically disposable: transaction logs contain
recovery state. Ikasan 3.3.9 and 4.1.6 currently hard-code `./scheduler-recovery` in their
scheduled-consumer factory. That directory remains in the working directory until Ikasan
provides a configurable factory/builder option; Studio does not change the process working
directory and thereby alter all relative application paths.

### Stopping servers used by another project

FTP and SFTP harness overrides use project-owned ports. Mail harnesses may share an
SMTP endpoint. Before a user-requested stop, Studio checks whether another open
project in the same IDE is configured to use the server address being stopped.
If so, a confirmation lists the project names and affected endpoints. **Keep running**
is the default; cancelling the main Harness Stop action leaves all its servers running.
The same check applies to individual server stop actions. The check uses cached
ownership and effective model/override settings, without probing ports. It cannot
identify clients in separate IDE processes or external applications. Closing a project
still performs its normal owned-server cleanup.
