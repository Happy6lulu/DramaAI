package com.dramaai.media;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.config.annotation.ContentNegotiationConfigurer;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

@Configuration(proxyBeanMethods = false)
public class MediaResourceConfig implements WebMvcConfigurer {
    private final MediaStorageService storage;

    public MediaResourceConfig(MediaStorageService storage) {
        this.storage = storage;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String location = storage.root().toUri().toASCIIString();
        registry.addResourceHandler("/media/**")
                .addResourceLocations(location.endsWith("/") ? location : location + "/")
                .setCacheControl(CacheControl.noCache())
                .resourceChain(false)
                .addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String resourcePath, Resource ignored) {
                        try {
                            return new FileSystemResource(storage.resolve(MediaStorageService.URL_PREFIX + resourcePath));
                        } catch (IllegalArgumentException exception) {
                            return null;
                        }
                    }
                });
    }

    @Override
    public void configureContentNegotiation(ContentNegotiationConfigurer configurer) {
        configurer.mediaType("mp3", MediaType.parseMediaType("audio/mpeg"))
                .mediaType("png", MediaType.IMAGE_PNG)
                .mediaType("mp4", MediaType.parseMediaType("video/mp4"));
    }
}
