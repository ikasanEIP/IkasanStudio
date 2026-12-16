# Copy an Ikasan module into a new project

A portable module bundle (`.ikasan.zip`) is a copy of a Studio integration, not a deployed
application, and not a meta-pack. Use it to start Project B with the flows and implementations
from Project A while keeping Project B independent.

1. Save Project A's Java and configuration files and finish any Studio generation.
2. Choose **Tools → Ikasan Studio → Import & Export → Export Module…**. Review the
   sharing warning and choose a folder. Studio creates a new ZIP, named after the module.
   It does not replace an existing archive.
3. Create Project B as a new Maven project. Set it up in Studio with the same meta-pack
   (including the same installed revision) and suitable JDK. Leave its canvas empty.
4. Choose **Import a module…** on the blank canvas, or **Tools → Ikasan Studio →
   Import & Export → Import Module…**. Select **Import Module Bundle…** and choose the ZIP.
5. Review the source identity, keep or edit Project B's module name and HTTP/H2 ports, and
   review the application package. Studio retains the source package when custom component
   implementations or source references require it; use a separate Java refactoring after
   import if necessary.
6. Review the list of files and dependencies, then confirm. Studio renders the new application
   from the model, writes the user files, retains Project B's Maven coordinates, refreshes the
   canvas and reloads Maven. Once indexing finishes, use double-click or **Jump to Code** to open imported source without restarting the IDE. Review configuration and run the imported tests before running
   against real endpoints.

If the bundle was exported with an earlier meta-pack revision, Studio looks for that
exact revision in **Manage Meta-Packs** history. It validates and renders using both
revisions, then lists the generated files that differ. Choose **Import and upgrade**
to import the bundle with the installed revision. This requires the same Ikasan runtime
and Java version, and leaves the active meta-pack and other projects alone. If the
older revision is unavailable, restore it from the original JAR or re-export the source
project under the active revision.

## What travels

- The authoritative model snapshot, including its external meta-pack ID and revision lock.
- Developer Java, resources and tests from `jar/src/` (`user/src/` in older layouts) and any `user-flow-tests/src/`.
  The archive retains the `user/src/` paths for compatibility. The destination layout determines their placement.
  The shared `config/` directory and the matching `<name>-override.properties` test file in a new project stay behind.
  Review the destination configuration separately. Transfer any original flow builders to Studio before exporting an adopted module.
- Maven dependency, dependency-management and property declarations from the application,
  workspace and user modules; optional flow-test module dependencies are reconnected to
  Project B's application artifacts.
- A versioned manifest identifying the module and required pack.

The archive does not include generated Java, compiled artifacts, IDE settings, local environment
instructions, deployment scripts, Maven project-creation archetype descriptors at `user/src/main/resources/META-INF/maven/archetype.xml` or `archetype-metadata.xml` and the reserved `user/src/main/resources/archetype-resources/` template tree, or the external meta-pack JAR. Older bundles containing those files ignore them at import and preserve Project B’s own files. Install the correct meta-pack
separately. Maven repositories, custom build plugin executions and profiles are not imported;
review those separately where your original project requires them. Project B's existing build
configuration and deployment structure remain in place.

**Treat bundles as source code, not as sanitized data.** Model properties, user source, resources,
tests and Maven declarations can contain passwords, tokens, personal data or machine-specific
values. Review the source and archive before sharing, and only import bundles from a source you
trust. Nothing is automatically run or tested by Studio after import. The ordinary Maven reload
still requires access to the appropriate artifact repositories.

## Safety and limits

Imports require an initialized destination with no flows and the same pack. Existing user-file
collisions with differing content are rejected with a persistent, selectable inline error below the import button and can be retried; unrelated starter files are retained. No flow
merge is performed. The preview is read-only; committing compares each affected file against
its preview and writes an exact-byte recovery snapshot under
`.ikasan-studio/module-imports/`. Failed writes restore the affected original files; a retained
snapshot provides recovery evidence if automatic restoration is incomplete. This history is
separate from version-migration history.

The import does not automatically rewrite arbitrary Java strings, external configuration names,
bean property references, or assertions containing the old module name. Review them after
renaming the module. Full package refactoring and selective flow merging are separate features.

Both nested and legacy root-level Studio project layouts are supported. The bundle reader
accepts only its versioned model/POM/source entry types and bounds file count and uncompressed
size (5,000 entries, 16 MiB per file, 64 MiB total). Symbolic links, duplicate names and invalid
portable paths are rejected.
