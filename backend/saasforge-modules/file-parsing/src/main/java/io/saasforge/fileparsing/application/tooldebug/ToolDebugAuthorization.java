package io.saasforge.fileparsing.application.tooldebug;

import io.saasforge.fileparsing.core.tooldebug.ToolDebugScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

public final class ToolDebugAuthorization {
    public static final String EXECUTE="file-parsing:tool-debug:execute";
    public static final String READ="file-parsing:tool-debug:read";
    public static final String CATALOG="file-parsing:profile:read";
    private ToolDebugAuthorization() { }
    public static ToolDebugScope http(SecurityContext current,String permission) {
        var scope=identity(current);
        if(current.authMethod()!=AuthenticationMethod.BEARER || current.sessionId()==null || !current.hasPermission(permission)) throw denied();
        return scope;
    }
    public static ToolDebugScope execution(SecurityContext current) {
        var scope=identity(current);
        if(!current.hasPermission(EXECUTE)) throw denied();
        return scope;
    }
    private static ToolDebugScope identity(SecurityContext current) {
        if(current==null || current.actor().actorType()!=PrincipalType.SYS_USER || current.actor().actorId()==null) throw denied();
        return new ToolDebugScope(current.tenantId(),current.appId(),current.actor().actorId());
    }
    private static SecurityException denied(){return new SecurityException("TOOL_DEBUG_ACCESS_DENIED");}
}
