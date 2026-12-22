package io.saasforge.fileparsing.core.flow;

/** Execution roles are frozen and never inferred from historical plan shape. */
public enum FileParseUnitKind { ROOT, STRATEGY, REPAIR }
