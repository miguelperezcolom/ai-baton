package io.mateu.baton.agent.identity;

import io.mateu.baton.commons.security.TokenVerifier;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Which addresses ask for a caller: the ones that reach the controllers, however they are written. */
class CallerAuthenticationFilterPathsTest {

    private final CallerAuthenticationFilter filter =
            new CallerAuthenticationFilter(mock(TokenVerifier.class), "");

    @ParameterizedTest
    @ValueSource(strings = {
            "/ai/api/agent/chat", "/ai/api/conversations", "/a2a/helper", "/%61i/api/agent/chat",
            "/ai/%61pi/conversations", "/%612a/helper", "/a2a/helper/x/.well-known/agent-card.json"})
    void asks_for_a_caller(String uri) {
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("POST", uri))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/a2a/helper/.well-known/agent-card.json", "/actuator/health", "/"})
    void open(String uri) {
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", uri))).isTrue();
    }
}
