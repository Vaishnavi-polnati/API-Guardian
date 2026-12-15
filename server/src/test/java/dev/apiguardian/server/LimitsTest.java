package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.server.security.LimitFilter;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

class LimitsTest extends IntegrationTest {

    private static final String ORIGIN = "http://localhost:5173";
    private static final int OVER = LimitFilter.MAX_BODY_BYTES + 1;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void oversizedBodyWithContentLengthIs413WithCors() throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/projects").header("X-API-Key", ADMIN_KEY)
                        .header("Origin", ORIGIN).contentType(MediaType.APPLICATION_JSON).content(new byte[OVER]))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(413);
        assertThat(result.getResponse().getHeader("Access-Control-Allow-Origin")).isEqualTo(ORIGIN);
        assertThat(json.readTree(result.getResponse().getContentAsString()).get("error").asText())
                .isEqualTo("PAYLOAD_TOO_LARGE");
    }

    @Test
    void bodyAtTheLimitIsNotRejectedAsTooLarge() throws Exception {
        int status = mvc.perform(post("/api/v1/projects").header("X-API-Key", ADMIN_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(new byte[LimitFilter.MAX_BODY_BYTES]))
                .andReturn().getResponse().getStatus();
        assertThat(status).isEqualTo(400); // not valid JSON, but the size is accepted
    }

    @Test
    void chunkedBodyIsCountedAsItIsReadAndOnlyForAuthenticatedCallers() throws Exception {
        LimitFilter filter = new LimitFilter(100, json);
        // anonymous: passed through untouched, never read
        MockFilterChain anonymousChain = new MockFilterChain();
        MockHttpServletRequest anonymous = unknownLength(new byte[OVER]);
        filter.doFilter(anonymous, new MockHttpServletResponse(), anonymousChain);
        assertThat(anonymousChain.getRequest()).isSameAs(anonymous);

        authenticate();
        try {
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(unknownLength(new byte[OVER]), new MockHttpServletResponse(), chain);
            assertThatThrownBy(() -> ((HttpServletRequest) chain.getRequest()).getInputStream().readAllBytes())
                    .isInstanceOf(LimitFilter.BodyTooLargeException.class);

            // a conflicting Content-Length next to Transfer-Encoding does not switch the counting off
            MockFilterChain conflictChain = new MockFilterChain();
            filter.doFilter(new WithLength(unknownLength(new byte[OVER]), 5), new MockHttpServletResponse(),
                    conflictChain);
            assertThatThrownBy(() -> ((HttpServletRequest) conflictChain.getRequest()).getInputStream().readAllBytes())
                    .isInstanceOf(LimitFilter.BodyTooLargeException.class);

            // at the limit the body arrives whole
            MockFilterChain okChain = new MockFilterChain();
            filter.doFilter(unknownLength(new byte[LimitFilter.MAX_BODY_BYTES]), new MockHttpServletResponse(),
                    okChain);
            assertThat(((HttpServletRequest) okChain.getRequest()).getInputStream().readAllBytes())
                    .hasSize(LimitFilter.MAX_BODY_BYTES);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void rateLimitBelowOneFailsAtStartup() {
        assertThatThrownBy(() -> new LimitFilter(0, json)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("per-minute");
    }

    @Test
    void bucketsAreOnlyKeptForAuthenticatedCallersAndAreBounded() throws Exception {
        LimitFilter filter = new LimitFilter(100, json);
        filter.doFilter(request("random"), new MockHttpServletResponse(), new MockFilterChain());
        assertThat(filter.buckets()).isZero(); // anonymous: nothing is stored

        authenticate();
        try {
            for (int i = 0; i < LimitFilter.MAX_BUCKETS + 50; i++) {
                filter.doFilter(request("key-" + i), new MockHttpServletResponse(), new MockFilterChain());
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(filter.buckets()).isEqualTo(LimitFilter.MAX_BUCKETS);
    }

    @Test
    void apiDocsAreOpenAndDescribeTheApiKey() throws Exception {
        MvcResult docs = mvc.perform(get("/v3/api-docs")).andReturn();
        assertThat(docs.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(docs.getResponse().getContentAsString());
        assertThat(body.get("paths").has("/api/v1/projects")).isTrue();
        assertThat(body.at("/components/securitySchemes/ApiKey/name").asText()).isEqualTo("X-API-Key");
        MvcResult yaml = mvc.perform(get("/v3/api-docs.yaml")).andReturn();
        assertThat(yaml.getResponse().getStatus()).isEqualTo(200);
        assertThat(yaml.getResponse().getContentAsString()).contains("/api/v1/projects");
        MvcResult redirect = mvc.perform(get("/swagger-ui.html")).andReturn();
        assertThat(redirect.getResponse().getStatus()).isEqualTo(302);
        String page = redirect.getResponse().getRedirectedUrl();
        assertThat(page).endsWith("/swagger-ui/index.html");
        MvcResult ui = mvc.perform(get(page)).andReturn();
        assertThat(ui.getResponse().getStatus()).isEqualTo(200);
        assertThat(ui.getResponse().getContentAsString()).contains("Swagger UI");
    }

    private static void authenticate() {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("caller", null, java.util.List.of()));
        SecurityContextHolder.setContext(context);
    }

    /** What Tomcat could show: a small Content-Length next to Transfer-Encoding: chunked. */
    private static final class WithLength extends jakarta.servlet.http.HttpServletRequestWrapper {
        private final long length;

        WithLength(HttpServletRequest request, long length) {
            super(request);
            this.length = length;
        }

        @Override
        public long getContentLengthLong() {
            return length;
        }
    }

    private static MockHttpServletRequest request(String key) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/projects");
        request.addHeader("X-API-Key", key);
        return request;
    }

    private static MockHttpServletRequest unknownLength(byte[] body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/projects") {
            @Override
            public long getContentLengthLong() {
                return -1;
            }

            @Override
            public ServletInputStream getInputStream() {
                InputStream in = new java.io.ByteArrayInputStream(body);
                return new ServletInputStream() {
                    @Override public int read() throws IOException {
                        return in.read();
                    }

                    @Override public int read(byte[] b, int off, int len) throws IOException {
                        return in.read(b, off, len);
                    }

                    @Override public boolean isFinished() {
                        return false;
                    }

                    @Override public boolean isReady() {
                        return true;
                    }

                    @Override public void setReadListener(ReadListener listener) {
                    }
                };
            }
        };
        request.addHeader("Transfer-Encoding", "chunked");
        request.addHeader("X-API-Key", "some-key");
        return request;
    }
}
