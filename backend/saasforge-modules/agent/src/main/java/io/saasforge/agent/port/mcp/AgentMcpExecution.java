package io.saasforge.agent.port.mcp;

import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.mcp.AgentMcpResourceTemplates;
import io.saasforge.agent.core.skill.AgentSkillExternalReference;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.metadata.installation.NativeExecutionFence;
import io.saasforge.security.SecurityContext;

import java.util.Map;
import java.util.Objects;

/** Trusted JVM-only provenance from the owner that admitted the operation. */
public sealed interface AgentMcpExecution {
    record Discovery(SecurityContext context, String credentialRevision) implements AgentMcpExecution {
        public Discovery(SecurityContext context) { this(context, null); }
    }

    record Installation(SecurityContext context, NativeExecutionFence fence, String credentialRevision) implements AgentMcpExecution { }

    record Tool(CapabilityExecutionCommand command, String credentialRevision) implements AgentMcpExecution { }

    record Skill(AgentScopeInvocation invocation, AgentSourceReference source, String credentialRevision,
            SkillMember member) implements AgentMcpExecution {
        public Skill {
            Objects.requireNonNull(invocation);
            Objects.requireNonNull(source);
            Objects.requireNonNull(credentialRevision);
            Objects.requireNonNull(member);
        }

        public boolean matchesRegisteredMember() {
            String version = source.version();
            return "MCP_CONTEXT".equals(source.kind()) && version.length() == 129 && version.charAt(64) == ':'
                    && version.substring(65).equals(member.fingerprint());
        }

        public boolean matches(AgentMcpResourceReadCommand command) {
            return matchesRegisteredMember() && invocation.run().scope().equals(command.scope())
                    && invocation.run().identitySnapshot().equals(command.identitySnapshot())
                    && member.kind() != AgentSkillExternalReference.Kind.MCP_PROMPT
                    && member.resourceUri().equals(command.uri())
                    && Objects.equals(member.resourceTemplate(), command.expectedTemplate())
                    && member.descriptorDigest().equals(command.expectedDescriptorDigest());
        }

        public boolean matches(AgentMcpPromptGetCommand command) {
            return matchesRegisteredMember() && invocation.run().scope().equals(command.scope())
                    && invocation.run().identitySnapshot().equals(command.identitySnapshot())
                    && member.kind() == AgentSkillExternalReference.Kind.MCP_PROMPT
                    && member.target().equals(command.name()) && member.arguments().equals(command.arguments())
                    && member.descriptorDigest().equals(command.expectedDescriptorDigest());
        }
    }

    record SkillMember(AgentSkillExternalReference.Kind kind, String target, String descriptorDigest,
            Map<String, String> arguments) {
        public SkillMember {
            Objects.requireNonNull(kind);
            target = AgentContracts.requireNonBlank(target, "target");
            descriptorDigest = AgentContracts.requireLowercaseHex64(descriptorDigest, "descriptorDigest");
            arguments = Map.copyOf(arguments);
        }

        public String fingerprint() { return AgentCanonicalJson.sha256Value(this); }

        public String resourceUri() {
            return kind == AgentSkillExternalReference.Kind.MCP_RESOURCE_TEMPLATE
                    ? AgentMcpResourceTemplates.expand(target, arguments) : target;
        }

        public String resourceTemplate() {
            return kind == AgentSkillExternalReference.Kind.MCP_RESOURCE_TEMPLATE ? target : null;
        }

        @Override public String toString() { return "AgentMcpSkillMember[kind=" + kind + "]"; }
    }
}
