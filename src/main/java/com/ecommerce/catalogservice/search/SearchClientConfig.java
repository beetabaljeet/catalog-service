package com.ecommerce.catalogservice.search;

import com.ecommerce.catalogservice.config.AppProperties;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
public class SearchClientConfig {

    /** RestClient for OpenSearch with short timeouts, so a slow search cluster falls back to the database quickly. */
    @Bean
    RestClient searchRestClient(RestClient.Builder builder, AppProperties properties) {
        AppProperties.Search search = properties.search();
        ClientHttpRequestFactorySettings settings = ClientHttpRequestFactorySettings.defaults()
                .withConnectTimeout(search.connectTimeout())
                .withReadTimeout(search.readTimeout());
        return builder
                .baseUrl(search.baseUrl())
                .requestFactory(ClientHttpRequestFactoryBuilder.detect().build(settings))
                .build();
    }
}
