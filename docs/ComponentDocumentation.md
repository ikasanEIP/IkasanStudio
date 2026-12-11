# Component documentation (generator API 7)

Meta-pack authors can ship full component documentation alongside the component descriptor.
Studio keeps the short description and property guidance visible while designing a flow.
Use the double up-chevron in the Summary header to expand it to fit the text (where space permits), and the double down-chevron to restore the previous splitter position.
Right-click a property label or input and choose **Property description…** for its
meta-pack help, including in the first-time mandatory properties dialog. Validation
feedback does not replace the description; normal text editing actions remain available.
For a documented component, **Full description…** in the palette Summary,
properties Summary or canvas context menu opens a separate read-only editor tab.

The tab supports Markdown headings, lists, tables, fenced code (with syntax highlighting
for recognised languages), local images, links, text selection/copy and search. It works
offline and does not create files in the application project.

## Bundled reference examples

All three official packs include guides for 32 core components and model elements. Start with Generic Consumer, Scheduled Consumer, Default List Splitter, Converter or Spring JMS Consumer to see the pattern. Read their component-local `Readme.md` files and descriptors in the selected pack. The guides preserve version-specific guidance (including the V3 logging limitation and JMS/JAXB namespace). Compact descriptions and critical warnings remain in the properties panel.

## Authoring contract

Add an optional component descriptor field:

```json
{
  "helpText": "Filters payloads using a configured field or expression.",
  "documentation": "Readme.md",
  "paletteGroup": "Shared",
  "webHelpURL": ""
}
```

This is a fragment of a normal component descriptor, not a complete descriptor.
Keep the existing required metadata, properties, icons and generation contract.
Keep `helpText` concise and use property-level help for individual settings.
The optional existing `webHelpURL` remains available for a genuine external reference;
set it to an empty string when no external link is intended.

Place the documentation under the same component resource directory as its JSON
descriptor; for example, within a complete external pack:

```text
src/main/resources/studio/metapack/SharedIkasan5/
  metapack.json
  library/
    .../PayloadFilter/
      <existing component descriptor>.json
      Readme.md
      Details.md
      images/
        example.png
      <existing icons>
```

Paths are case-sensitive, relative to the component directory, and use forward
slashes. The entry document must be a non-empty UTF-8 `.md` file of at most
512 KiB. Windows (CRLF), Unix (LF) and legacy CR line endings are accepted; an
optional UTF-8 byte-order mark is also accepted. Studio normalises them for
rendering without modifying the bundled file. Subdirectories are supported.
Use relative Markdown links such as
`[More details](Details.md)` and `![Example](images/example.png)`. Links and
images must remain within the component directory; parent traversal, absolute
paths and filesystem references are not supported. Relative links resolve from
the current document. PNG and JPEG images are supported, with a maximum of
4 MiB per image, 4 million pixels per image, 16 images and 8 million total pixels
per rendered page. Remote images are not loaded. External HTTP(S) links open
only on deliberate user activation. Raw HTML is restricted to safe document
formatting; scripts, embedded web content and author-defined styles are not
supported.

Set `generatorApiVersion` to 7 in `metapack.json` and advance the pack revision
(and matching Maven artifact version where applicable). Use a new, unused revision
for every changed JAR you intend to install, even during SNAPSHOT development.
For example, use 0.3.1-SNAPSHOT rather than overwriting 0.3.0-SNAPSHOT.
Missing, invalid or
unreadable entry documentation fails pack validation. API 1–6 packs without
this field continue to work unchanged. The field has no effect on generated
application code, runtime configuration, component identity or dependencies.

## Instructions for an AI-assisted shared-component meta-pack

1. Read this guide, METAPACK.md and METAPACK_COMPLIANCE.md in the newly pulled
   Studio source. Use the current API 7 generator and test-kit, not previously
   published API 6 SNAPSHOT artifacts. The captured Ikasan 5/API 6 authoring kit
   can supply cached dependencies, but its engine is not the API 7 engine.
2. From the Studio checkout, using JDK 17 and the approved local repositories
   and proxy settings, republish the headless artifacts. On Windows, for
   example (if all Gradle dependencies are already cached):

   ```powershell
   .\gradlew.bat -p headless --offline :studio-generator:publishToMavenLocal :studio-test-kit:publishToMavenLocal
   ```

   Use the same Maven local repository that the pack build uses; if configured
   elsewhere, pass the appropriate `-Dmaven.repo.local` setting. If offline
   dependencies are missing, resolve them through the approved repositories;
   do not downgrade the generator or dependencies to make validation pass.
3. Audit original component Markdown before writing descriptors. For each
   factory, compare documentation with the real source, tests, Spring property
   binding and runtime dependency revision. Preserve the approved original
   documentation rather than summarising away usage examples, tables, caveats
   and configuration examples. Report documentation/source discrepancies.
4. Start with PayloadFilter and AddEventIdBroker. Copy each existing approved
   Markdown file and any permitted local assets into its component resource
   directory, adapting relative links as necessary. Set `documentation` to its
   actual filename. If no documentation exists, retain concise verified help
   and explicitly record that absence; do not invent documentation.
5. Keep the SharedIkasan5 ID, schema 2, Ikasan 5.1.0 runtime, JDK 25 application
   baseline, dependency/BOM decisions, palette grouping and factory generation
   behaviour intact. Advance the external pack revision and matching POM
   version; declare API 7. Do not change Studio itself to accommodate a private
   component. Keep private docs and assets inside the private environment.
6. Run the pack's `mvn clean verify` with JDK 17 and the refreshed API 7
   generator/test-kit. Inspect the produced JAR to confirm the Markdown and
   assets are present. Repeat existing JDK 25 generated application/runtime
   checks. Report exact test outcomes and any unresolved dependencies.
7. Use a newly built API 7 Studio plugin. In Manage Meta-Packs choose
   **Update from JAR…** for SharedIkasan5, restart the IDE and adopt the
   installed revision in an existing locked project if needed. Check the
   Shared palette, open both component documents from palette/properties/canvas,
   verify tables, examples, local links and images, search and copy, and check
   that standard components are unaffected. Test in light and dark themes.
8. Only after the pilot passes, apply the same source-first documentation
   approach to the remaining component inventory and track coverage in the
   private project context file.
