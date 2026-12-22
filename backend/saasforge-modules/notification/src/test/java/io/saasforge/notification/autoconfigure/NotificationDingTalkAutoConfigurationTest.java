package io.saasforge.notification.autoconfigure;

import io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotMessageChannelPort;
import io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageChannelAccountMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageEventRuleMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageTemplateMapper;
import io.saasforge.notification.application.MarkdownMessageBodyRenderer;
import io.saasforge.notification.port.DingTalkRobotCredentialPort;
import io.saasforge.notification.port.MessageChannelCredentialCipher;
import io.saasforge.notification.port.NotificationRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class NotificationDingTalkAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NotificationDingTalkAutoConfiguration.class))
            .withBean(NotificationRepository.class, () -> mock(NotificationRepository.class));

    @Test
    void doesNotRegisterRealDingTalkPortByDefault() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean("dingtalkRobotMessageChannelPort");
            assertThat(context).doesNotHaveBean(MessageChannelCredentialCipher.class);
        });
    }

    @Test
    void registersDingTalkPortWhenEnabled() {
        contextRunner
                .withPropertyValues("saasforge.notification.dingtalk.robot.enabled=true")
                .run(context -> assertThat(context.getBean("dingtalkRobotMessageChannelPort"))
                        .isInstanceOf(DingTalkRobotMessageChannelPort.class));
    }

    @Test
    void registersDingTalkPortAfterPersistenceRepositoryWhenAutoConfigurationsAreUnordered() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        NotificationDingTalkAutoConfiguration.class,
                        NotificationPersistenceAutoConfiguration.class
                ))
                .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
                .withBean(io.saasforge.notification.adapter.persistence.mybatis.NotificationMqRuleReferenceMapper.class, () -> mock(io.saasforge.notification.adapter.persistence.mybatis.NotificationMqRuleReferenceMapper.class))
                .withBean(MessageTemplateMapper.class, () -> mock(MessageTemplateMapper.class))
                .withBean(MessageEventRuleMapper.class, () -> mock(MessageEventRuleMapper.class))
                .withBean(MessageRequestMapper.class, () -> mock(MessageRequestMapper.class))
                .withBean(MessageDeliveryMapper.class, () -> mock(MessageDeliveryMapper.class))
                .withBean(InboxMessageMapper.class, () -> mock(InboxMessageMapper.class))
                .withBean(MessageChannelAccountMapper.class, () -> mock(MessageChannelAccountMapper.class))
                .withPropertyValues("saasforge.notification.dingtalk.robot.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(NotificationRepository.class);
                    assertThat(context.getBean("dingtalkRobotMessageChannelPort"))
                            .isInstanceOf(DingTalkRobotMessageChannelPort.class);
                });
    }

    @Test
    void injectsConfiguredMarkdownRendererIntoDingTalkPort() {
        MarkdownMessageBodyRenderer renderer = mock(MarkdownMessageBodyRenderer.class);
        contextRunner
                .withBean(MarkdownMessageBodyRenderer.class, () -> renderer)
                .withPropertyValues("saasforge.notification.dingtalk.robot.enabled=true")
                .run(context -> assertThat(ReflectionTestUtils.getField(
                        context.getBean("dingtalkRobotMessageChannelPort"),
                        "markdownRenderer"
                )).isSameAs(renderer));
    }

    @Test
    void assemblesManagedPortAndNeverRegistersALiveLegacyCipher() {
        var credentials = mock(DingTalkRobotCredentialPort.class);
        contextRunner.withBean(DingTalkRobotCredentialPort.class, () -> credentials)
                .withPropertyValues("saasforge.notification.dingtalk.robot.enabled=true")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(MessageChannelCredentialCipher.class);
                    assertThat(ReflectionTestUtils.getField(context.getBean("dingtalkRobotMessageChannelPort"), "credentials"))
                            .isSameAs(credentials);
                });
    }
}
