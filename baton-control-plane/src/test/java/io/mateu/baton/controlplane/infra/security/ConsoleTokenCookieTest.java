package io.mateu.baton.controlplane.infra.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class ConsoleTokenCookieTest {

    private static MockHttpServletRequest request(String method, String uri) {
        var request = new MockHttpServletRequest(method, uri);
        request.setCookies(new Cookie("__mateu_auth_token", "cookie.token.value"));
        return request;
    }

    @Test
    void a_get_to_the_console_api_may_use_the_console_token_cookie() {
        assertThat(SecurityConfig.bearerToken(request("GET", "/api/workflow-agents"))).isEqualTo("cookie.token.value");
    }

    @Test
    void the_header_wins_when_there_is_one() {
        var request = request("GET", "/api/workflow-agents");
        request.addHeader("Authorization", "Bearer header.token.value");

        assertThat(SecurityConfig.bearerToken(request)).isEqualTo("header.token.value");
    }

    @Test
    void the_cookie_is_never_used_for_anything_else() {
        // Not for writes, and not for the console's own calls or the internal endpoints: those
        // keep requiring the header, which no other site can make a browser send.
        assertThat(SecurityConfig.bearerToken(request("POST", "/api/workflow-agents"))).isNull();
        assertThat(SecurityConfig.bearerToken(request("GET", "/mateu/v3/ui"))).isNull();
        assertThat(SecurityConfig.bearerToken(request("GET", "/internal/workflow-agents"))).isNull();
    }
}
