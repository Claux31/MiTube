package com.liskovsoft.mediaserviceinterfaces.oauth;

public interface Account {
    int getId();
    String getName();
    String getEmail();
    String getAvatarImageUrl();
    boolean isSelected();
    boolean isEmpty();
    /** @handle del canal (p. ej. «@usuario»); null si no se conoce. Lo implementan las cuentas de YouTube. */
    default String getChannelName() { return null; }
}
