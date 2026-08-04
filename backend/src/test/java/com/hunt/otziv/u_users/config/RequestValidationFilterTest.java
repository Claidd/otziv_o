package com.hunt.otziv.u_users.config;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class RequestValidationFilterTest {

    private final RequestValidationFilter filter = new RequestValidationFilter();
    private final FilterChain chain = mock(FilterChain.class);

    @Test
    void rejectsChunkedLegacyMultipartBeforeServletMultipartParsing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/app/register;source=legacy");
        request.setContextPath("/app");
        request.setContentType("multipart/form-data; boundary=test");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(411);
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    void allowsBoundedLegacyMultipartWithKnownLength() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/register");
        request.setContentType("multipart/form-data; boundary=test");
        request.setContent(new byte[256]);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        verify(chain).doFilter(request, response);
    }

    @Test
    void rejectsOversizedLegacyMultipartBeforeServletMultipartParsing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/register");
        request.setContentType("multipart/form-data; boundary=test");
        request.setContent(new byte[5_242_881]);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    void rejectsOversizedExactAndMatrixClientPerformancePayloadsBeforeJsonParsing() throws Exception {
        for (String path : new String[]{
                "/api/client-performance",
                "/api/client-performance;source=matrix"
        }) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
            request.setContentType("application/json");
            request.setContent(new byte[2_049]);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, chain);

            assertThat(response.getStatus()).isEqualTo(413);
            verify(chain, never()).doFilter(request, response);
        }
    }
}
