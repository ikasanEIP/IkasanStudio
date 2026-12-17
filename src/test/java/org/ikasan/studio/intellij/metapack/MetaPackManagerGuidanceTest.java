package org.ikasan.studio.intellij.metapack;

import java.io.IOException;
import java.nio.file.Path;
import org.ikasan.studio.core.metapack.loading.MetaPackInstaller.PackIdConflictException;
import org.ikasan.studio.core.metapack.loading.MetaPackInstaller.Status;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.ikasan.studio.core.metapack.loading.MetaPackStore.Entry;
import org.ikasan.studio.core.metapack.loading.MetaPackStore.RevisionConflictException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MetaPackManagerGuidanceTest {
    private static Entry entry(String id, String pending, String problem) {
        return new Entry(id, "1.0.0", Path.of(id + ".jar"), pending, problem, "checksum");
    }

    @Test void identicalJarMessagesDistinguishInstalledFromPendingWithoutAskingForAction() {
        assertThat(MetaPackInstallWorkflow.unchangedMessage(Status.ALREADY_INSTALLED, "Example", "1.2.3"))
                .contains("Example", "1.2.3", "already installed", "Nothing changed").doesNotContain("restart");
        assertThat(MetaPackInstallWorkflow.unchangedMessage(Status.ALREADY_STAGED, "Example", "1.2.4"))
                .contains("Example", "1.2.4", "already scheduled", "Nothing changed");
    }

    @Test void installedPackConflictExplainsUpdateWithoutUninstalling() {
        String message = MetaPackInstallWorkflow.failureMessage(new PackIdConflictException("SharedIkasan5", PackIdConflictException.Kind.ACTIVE_EXTERNAL));
        assertThat(message).contains("SharedIkasan5", "Manage Meta-Packs", "Update from JAR", "Confirm", "restart", "do not need to uninstall");
    }

    @Test void onDiskConflictExplainsActivationAndUpdate() {
        String message = MetaPackInstallWorkflow.failureMessage(new PackIdConflictException("CustomPack", PackIdConflictException.Kind.INSTALLED_EXTERNAL));
        assertThat(message).contains("CustomPack", "Manage Meta-Packs", "activation is pending", "restart", "Update from JAR");
    }

    @Test void bundledConflictDoesNotOfferAnExternalUpdate() {
        String message = MetaPackInstallWorkflow.failureMessage(new PackIdConflictException("V5.1.0", PackIdConflictException.Kind.BUNDLED));
        assertThat(message).contains("V5.1.0", "updating the Studio plugin", "distinct pack ID").doesNotContain("Update from JAR");
    }

    @Test void sameRevisionExplainsHowToRebuildAndUpdateWithoutUninstalling() {
        String message = MetaPackInstallWorkflow.failureMessage(new RevisionConflictException(
                "SharedIkasan5", "0.3.0-SNAPSHOT", RevisionConflictException.Kind.CURRENT));
        assertThat(message).contains("SharedIkasan5", "0.3.0-SNAPSHOT", "SNAPSHOT",
                "packVersion", "metapack.json", "Maven POM", "rebuild", "Update from JAR", "restart",
                "do not need to uninstall");
    }

    @Test void retainedRevisionExplainsHowToPublishAnUnusedRevision() {
        String message = MetaPackInstallWorkflow.failureMessage(new RevisionConflictException(
                "SharedIkasan5", "0.3.0-SNAPSHOT", RevisionConflictException.Kind.HISTORY));
        assertThat(message).contains("SharedIkasan5", "0.3.0-SNAPSHOT", "retained history",
                "unused revision", "packVersion", "Maven POM", "rebuild", "restart");
    }

    @Test void unrelatedInstallFailurePreservesDiagnostic() {
        assertThat(MetaPackInstallWorkflow.failureMessage(new IOException("invalid manifest"))).contains("invalid manifest");
    }

    @Test void retiredSnapshotGetsClearRemovalGuidance() {
        assertThat(MetaPackManagerDialog.noteKey(entry("V5.0.1-SNAPSHOT", null, null), Map.of()))
                .isEqualTo("metaPack.ManageOutdatedNote");
    }

    @Test void healthyExternalPacksAreNotDescribedAsOutdated() {
        assertThat(MetaPackManagerDialog.noteKey(entry("CustomPack", null, null), Map.of()))
                .isEqualTo("metaPack.ManageNote");
    }

    @Test void unavailablePacksGetRemovalGuidanceByIdOrPath() {
        Entry selected = entry("CustomPack", null, null);
        assertThat(MetaPackManagerDialog.noteKey(selected, Map.of("CustomPack", "invalid")))
                .isEqualTo("metaPack.ManageUnavailableNote");
        assertThat(MetaPackManagerDialog.noteKey(selected, Map.of(selected.file().toString(), "invalid")))
                .isEqualTo("metaPack.ManageUnavailableNote");
    }

    @Test void alreadyScheduledOrRemovedPacksGetRelevantNextStep() {
        assertThat(MetaPackManagerDialog.noteKey(entry("V5.0.1-SNAPSHOT", "remove", null), Map.of()))
                .isEqualTo("metaPack.ManagePendingNote");
        assertThat(MetaPackManagerDialog.noteKey(entry("V5.0.1-SNAPSHOT", "removed", null), Map.of()))
                .isEqualTo("metaPack.ManageRemovedNote");
    }

    @Test void newlyInstalledPackIsDistinguishedFromActiveAndRejectedPacks() {
        Entry selected = entry("CustomPack", null, null);
        assertThat(MetaPackManagerDialog.awaitingActivation(selected, Map.of(), Set.of())).isTrue();
        assertThat(MetaPackManagerDialog.awaitingActivation(selected, Map.of(), Set.of("CustomPack"))).isFalse();
        assertThat(MetaPackManagerDialog.awaitingActivation(selected, Map.of("CustomPack", "invalid"), Set.of())).isFalse();
        assertThat(MetaPackManagerDialog.awaitingActivation(entry("CustomPack", "remove", null), Map.of(), Set.of())).isFalse();
    }

    @Test void restartAppliesAllValidPendingChangesIndependentlyOfSelection() {
        Entry active = entry("Active", null, null);
        Set<String> activePacks = Set.of("Active", "Updating", "Removing");
        assertThat(MetaPackManagerDialog.hasPendingRestart(List.of(active), Map.of(), activePacks)).isFalse();
        assertThat(MetaPackManagerDialog.hasPendingRestart(List.of(active, entry("Updating", "update", null)), Map.of(), activePacks)).isTrue();
        assertThat(MetaPackManagerDialog.hasPendingRestart(List.of(active, entry("Removing", "remove", null)), Map.of("Removing", "unavailable"), activePacks)).isTrue();
        assertThat(MetaPackManagerDialog.hasPendingRestart(List.of(active, entry("New", null, null)), Map.of(), activePacks)).isTrue();
        assertThat(MetaPackManagerDialog.hasPendingRestart(List.of(active, entry("Removed", "removed", null)), Map.of(), activePacks)).isFalse();
        assertThat(MetaPackManagerDialog.hasPendingRestart(List.of(active, entry("Invalid", "invalid", "broken")), Map.of(), activePacks)).isFalse();
        assertThat(MetaPackManagerDialog.hasPendingRestart(List.of(active, entry("Unavailable", null, null)), Map.of("Unavailable", "broken"), activePacks)).isFalse();
        assertThat(MetaPackManagerDialog.hasPendingRestart(List.of(), Map.of(), Set.of())).isFalse();
    }

    @Test void invalidPackDoesNotOfferAnUnavailableRemoveAction() {
        assertThat(MetaPackManagerDialog.noteKey(entry("CustomPack", null, "invalid"), Map.of()))
                .isEqualTo("metaPack.ManageInvalidNote");
        assertThat(MetaPackManagerDialog.noteKey(null, Map.of())).isEqualTo("metaPack.ManageNote");
    }
}
