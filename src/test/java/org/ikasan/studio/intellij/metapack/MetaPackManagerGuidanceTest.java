package org.ikasan.studio.intellij.metapack;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import org.ikasan.studio.core.metapack.loading.MetaPackStore.Entry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MetaPackManagerGuidanceTest {
    private static Entry entry(String id, String pending, String problem) {
        return new Entry(id, "1.0.0", Path.of(id + ".jar"), pending, problem, "checksum");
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

    @Test void invalidPackDoesNotOfferAnUnavailableRemoveAction() {
        assertThat(MetaPackManagerDialog.noteKey(entry("CustomPack", null, "invalid"), Map.of()))
                .isEqualTo("metaPack.ManageInvalidNote");
        assertThat(MetaPackManagerDialog.noteKey(null, Map.of())).isEqualTo("metaPack.ManageNote");
    }
}
