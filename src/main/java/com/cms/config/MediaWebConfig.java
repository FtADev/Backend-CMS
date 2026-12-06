package com.cms.config;

import com.cms.media.service.FileStorage;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Development convenience for the public URL tree. Production serves this through Nginx
 * from {@code MEDIA_ROOT/public}; the private subtree is never mapped here.
 */
@Configuration
public class MediaWebConfig implements WebMvcConfigurer {

    private final FileStorage storage;

    public MediaWebConfig(FileStorage storage) {
        this.storage = storage;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/media/**")
                .addResourceLocations(storage.root().resolve("public").toUri().toString());
    }
}
