package io.saasforge.im.core;

/** Snapshot of currently visible rows above the persisted member watermark, including own rows. */
public record ImReadState(Long conversationId, long readSequence, long latestVisibleSequence,
                          long unreadCount) { }
