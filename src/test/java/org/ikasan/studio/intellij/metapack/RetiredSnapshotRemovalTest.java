package org.ikasan.studio.intellij.metapack;

import java.nio.file.Path;
import java.util.List;
import org.ikasan.studio.core.metapack.loading.MetaPackStore.Entry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RetiredSnapshotRemovalTest {
    @Test void onlyTheRetiredSnapshotUsesTheFocusedRecovery() {
        assertThat(RetiredSnapshotRemoval.matchesProblemKey("V5.0.1-SNAPSHOT")).isTrue();
        assertThat(RetiredSnapshotRemoval.matchesProblemKey("C:\\settings\\V5.0.1-SNAPSHOT.jar")).isTrue();
        assertThat(RetiredSnapshotRemoval.matchesProblemKey("/settings/V5.0.1-SNAPSHOT.jar")).isTrue();
        assertThat(RetiredSnapshotRemoval.matchesProblemKey("V5.1.0")).isFalse();
        assertThat(RetiredSnapshotRemoval.matchesProblemKey("V5.2.0-SNAPSHOT")).isFalse();
        assertThat(RetiredSnapshotRemoval.matchesProblemKey("/settings/custom-V5.0.1-SNAPSHOT.jar")).isFalse();
    }

    @Test void removalRequiresAnUnambiguousInstalledPack() {
        Entry old = new Entry("V5.0.1-SNAPSHOT", "0.1.0-SNAPSHOT", Path.of("old.jar"), null, null, "hash");
        Entry custom = new Entry("CustomSnapshot", "1.0", Path.of("custom.jar"), null, null, "hash");
        assertThat(RetiredSnapshotRemoval.findInstalled(List.of(custom, old))).isEqualTo(old);
        assertThat(RetiredSnapshotRemoval.findInstalled(List.of(custom))).isNull();
        assertThat(RetiredSnapshotRemoval.findInstalled(List.of(old, old))).isNull();
    }
}
