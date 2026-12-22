package io.saasforge.app.auth.dingtalk;
import io.saasforge.app.web.security.PublicApi;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import static org.assertj.core.api.Assertions.assertThat;
class PublicAuthenticationRoutesContractTest {
    @Test void declaresOnlyThreeExplicitPublicDingtalkRoutesWithoutSyntheticAnonymousContext() {
        var handlers = Arrays.stream(DingtalkAuthController.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(PublicApi.class)).toList();
        assertThat(handlers).hasSize(3);
        Set<String> routes = handlers.stream().map(method -> {
            var post = method.getAnnotation(PostMapping.class);
            return post == null ? "GET " + method.getAnnotation(GetMapping.class).value()[0] : "POST " + post.value()[0];
        }).collect(Collectors.toSet());
        assertThat(routes).containsExactlyInAnyOrder("POST /start", "GET /callback/{attemptCode}", "POST /exchange");
        assertThat(DingtalkAuthController.class.isAnnotationPresent(PublicApi.class)).isFalse();
    }
}
