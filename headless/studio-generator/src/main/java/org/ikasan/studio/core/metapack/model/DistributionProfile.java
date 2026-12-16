package org.ikasan.studio.core.metapack.model;

/** The deployment contract is independent of the components a module uses. */
public enum DistributionProfile {
    STUDIO_STANDALONE, IKASAN_SHELL, IKASAN_SHELL_CONFIG_SERVICE;

    public boolean shell() { return this != STUDIO_STANDALONE; }
    public boolean configService() { return this == IKASAN_SHELL_CONFIG_SERVICE; }
}
