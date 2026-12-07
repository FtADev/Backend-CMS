package com.cms.integration;

import com.cms.security.ratelimit.RateLimiter;
import com.cms.support.AbstractPhase8IT;
import com.cms.support.TestImages;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A dedicated context with small limits: three public calls and two uploads per window. */
@TestPropertySource(properties = {
        "cms.rate-limit.public-per-ip=3",
        "cms.rate-limit.public-per-client=3",
        "cms.rate-limit.media-upload-per-user=2"
})
class RateLimitIT extends AbstractPhase8IT {

    @Autowired
    private RateLimiter rateLimiter;

    @BeforeEach
    void clearBuckets() {
        rateLimiter.clear();
    }

    @Test
    void limitsAnonymousPublicCallsAndLeavesAdminRoutesAlone() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(get("/api/v1/public/settings")).andExpect(status().isOk());
        }
        mockMvc.perform(get("/api/v1/public/settings"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));

        Session admin = superAdmin();
        mockMvc.perform(as(get("/api/v1/admin/settings"), admin)).andExpect(status().isOk());
    }

    @Test
    void limitsMediaUploadsPerUser() throws Exception {
        Session admin = superAdmin();
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png",
                TestImages.png(2, 2));

        for (int i = 0; i < 2; i++) {
            mockMvc.perform(as(multipart("/api/v1/admin/media").file(file), admin)
                            .header("X-XSRF-TOKEN", admin.csrfToken()))
                    .andExpect(status().isCreated());
        }
        mockMvc.perform(as(multipart("/api/v1/admin/media").file(file), admin)
                        .header("X-XSRF-TOKEN", admin.csrfToken()))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(status().isTooManyRequests());
        assertThat(rateLimiter.size()).isGreaterThan(0);
    }
}
