package io.saasforge.sandbox.application.execution;

import io.saasforge.common.id.InternalIdStrings;

/** Stable native source/purpose namespaces; an identifier alone never grants authority. */
public final class SandboxNativeExecutionReferences {
    private static final String PREFIX="sandbox-execution:";
    private SandboxNativeExecutionReferences() { }
    public static boolean owns(String reference) {return reference!=null && reference.startsWith(PREFIX);}
    public static Long nativeId(String reference) {
        if(!owns(reference))throw new IllegalArgumentException("not a native Sandbox execution reference");
        return InternalIdStrings.requirePositive(reference.substring(PREFIX.length()));
    }
    public static String execution(Long id) {return PREFIX+InternalIdStrings.requirePositive(id.toString());}
    public static String key(Long id) {return "native-sandbox:"+InternalIdStrings.requirePositive(id.toString());}
}
