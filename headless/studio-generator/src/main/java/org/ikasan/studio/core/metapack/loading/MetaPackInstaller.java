package org.ikasan.studio.core.metapack.loading;

import org.ikasan.studio.core.BuildContext;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.metapack.validation.MetaPackValidator;

import java.io.IOException;
import java.net.URL;
import java.nio.file.*;
import java.util.Set;
import freemarker.template.Configuration;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Stream;

/** Validates a private copy, then publishes it for the next IDE session. Existing IDs are never replaced. */
public final class MetaPackInstaller {
    private MetaPackInstaller() { }

    public enum Status { INSTALLED, ALREADY_INSTALLED, ALREADY_STAGED }
    public record Installation(MetaPackManifest manifest, Status status) { }

    /** Structured conflict information so callers can offer the appropriate recovery workflow. */
    public static final class PackIdConflictException extends IOException {
        public enum Kind { BUNDLED, ACTIVE_EXTERNAL, INSTALLED_EXTERNAL }
        private final String packId;
        private final Kind kind;

        public PackIdConflictException(String packId, Kind kind) {
            super(switch (kind) {
                case BUNDLED -> "Pack ID " + packId + " is bundled; choose a distinct ID or update Studio";
                case ACTIVE_EXTERNAL -> "Pack ID " + packId + " is already available; update the existing external pack instead";
                case INSTALLED_EXTERNAL -> "Pack ID " + packId + " is already installed; check its status and activate or update the existing pack";
            });
            this.packId = packId;
            this.kind = kind;
        }

        public String packId() { return packId; }
        public Kind kind() { return kind; }
    }

    public static MetaPackManifest validate(MetaPackArchive archive) throws Exception {
        return MetaPackResources.inspect(archive, () -> {
            ComponentLibraryLoader loader = new ComponentLibraryLoader();
            MetaPackManifest manifest = loader.loadManifest(archive.id());
            if (manifest.schemaVersion() != 2) throw new StudioBuildException("External packs require manifest schemaVersion 2");
            loader.validateSources(archive.id());
            Map<String,ComponentMeta> components = loader.load(archive.id());
            MetaPackValidator.validate(archive.id(), manifest, components);
            if (!components.keySet().containsAll(Set.of(ComponentMeta.MODULE_TYPE, ComponentMeta.FLOW_TYPE,
                    ComponentMeta.EXCEPTION_RESOLVER_TYPE))) {
                throw new StudioBuildException("External packs must include Module, Flow and Exception Resolver components");
            }
            // Parse every template, including includes not reached by the minimal rendering contract.
            Configuration configuration = BuildContext.getFreemarkerConfig(archive.id());
            String prefix = "studio/metapack/" + archive.id() + "/templates/org/ikasan/studio/generator/";
            for (String template : archive.templateNames(prefix)) configuration.getTemplate(template);
            for (String required : Set.of("applicationTemplate_en.ftl", "moduleConfigTemplate_en.ftl",
                    "flowTemplate_en.ftl", "componentFactory_en.ftl", "propertiesTemplate_en.ftl")) {
                configuration.getTemplate(required);
            }
            return manifest;
        });
    }

    public static synchronized MetaPackManifest install(Path source, Path directory, Runnable checkCancelled) throws Exception {
        return install(source, directory, checkCancelled, null);
    }

    public static MetaPackManifest install(Path source, Path directory, Runnable checkCancelled, MetaPackStore.Candidate reviewed) throws Exception {
        return installWithResult(source, directory, checkCancelled, reviewed).manifest();
    }

    /** A repeat install succeeds without scheduling a change or requesting another restart. */
    public static Installation installWithResult(Path source, Path directory, Runnable checkCancelled,
                                                 MetaPackStore.Candidate reviewed) throws Exception {
        MetaPackResources.initialize();
        return MetaPackStore.locked(directory, () -> installLocked(source, directory, checkCancelled, reviewed));
    }

    private static Installation installLocked(Path source, Path directory, Runnable checkCancelled, MetaPackStore.Candidate reviewed) throws Exception {
        Path staged = Files.createTempFile(directory, ".install-", ".tmp");
        try {
            checkCancelled.run();
            Files.copy(source, staged, StandardCopyOption.REPLACE_EXISTING);
            MetaPackArchive archive = MetaPackArchive.open(staged);
            MetaPackManifest manifest = validate(archive);
            String hash = MetaPackStore.sha256(staged);
            if (reviewed != null && (!manifest.equals(reviewed.manifest()) || !hash.equals(reviewed.sha256())))
                throw new IOException("The candidate changed after review; review again");
            if (MetaPackResources.isBundled(archive.id()))
                throw new PackIdConflictException(archive.id(), PackIdConflictException.Kind.BUNDLED);
            MetaPackStore.requireImmutableRevision(directory, manifest, hash);
            URL active = MetaPackResources.resource("studio/metapack/" + archive.id() + "/metapack.json");
            Path destination = directory.resolve(archive.id() + ".jar");
            if (active != null && (!Files.isRegularFile(destination, LinkOption.NOFOLLOW_LINKS)
                    || !Files.isSameFile(destination, MetaPackArchive.sourceFile(active)))) {
                throw new PackIdConflictException(archive.id(), PackIdConflictException.Kind.ACTIVE_EXTERNAL);
            }
            // An installation awaiting its first restart is absent from the session-fixed index.
            boolean installed = false;
            try (Stream<Path> files = Files.list(directory)) {
                for (Path file : files.filter(p -> p.getFileName().toString().endsWith(".jar")).toList()) {
                    if (MetaPackArchive.open(file).id().equals(archive.id())) {
                        if (!file.equals(destination) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                            throw new PackIdConflictException(archive.id(), PackIdConflictException.Kind.INSTALLED_EXTERNAL);
                        installed = true;
                    }
                }
            }
            checkCancelled.run();
            if (installed) {
                String current = MetaPackStore.sha256(destination);
                if (MetaPackStore.alreadyStaged(directory, archive.id(), current, hash))
                    return new Installation(manifest, Status.ALREADY_STAGED);
                if (current.equals(hash)) return new Installation(manifest, Status.ALREADY_INSTALLED);
                if (manifest.packVersion().equals(MetaPackStore.manifest(destination).packVersion()))
                    throw new MetaPackStore.RevisionConflictException(archive.id(), manifest.packVersion(),
                            MetaPackStore.RevisionConflictException.Kind.CURRENT);
                throw new PackIdConflictException(archive.id(), active == null
                        ? PackIdConflictException.Kind.INSTALLED_EXTERNAL : PackIdConflictException.Kind.ACTIVE_EXTERNAL);
            }
            // Same-filesystem move publishes only the fully validated file. No REPLACE_EXISTING.
            Path installationDirectory = directory.toAbsolutePath().normalize();
            destination = destination.toAbsolutePath().normalize();
            if (!destination.startsWith(installationDirectory) || !installationDirectory.equals(destination.getParent())) {
                throw new IOException("Pack destination must be directly inside the installation directory");
            }
            Files.move(staged, destination);
            return new Installation(manifest, Status.INSTALLED);
        } finally { Files.deleteIfExists(staged); }
    }
}
