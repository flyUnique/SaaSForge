package io.saasforge.sharelink.application;

public record RevokeResourceShareLinkCommand(
        Long shareLinkId,
        Long expectedVersionNo
) {
}
