package com.polyconnect.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * Shared pooled HTTP/2 client configuration with strict connect & read timeouts
 * to prevent external SBTET or AI API stalls from exhausting Tomcat/Hikari threads.
 */
@Configuration
public class HttpClientConfig {

    @Bean
    public HttpClient sharedJavaHttpClient() {
        return HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    }

    @Bean("sbtetJavaHttpClient")
    public HttpClient sbtetJavaHttpClient() {
        return HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    }

    private JdkClientHttpRequestFactory sbtetRequestFactory(HttpClient client) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(25));
        return factory;
    }

    @Bean
    public RestTemplate restTemplate(@org.springframework.beans.factory.annotation.Qualifier("sbtetJavaHttpClient") HttpClient sbtetJavaHttpClient) {
        return new RestTemplate(sbtetRequestFactory(sbtetJavaHttpClient));
    }

    @Bean
    public RestClient.Builder pooledRestClientBuilder(@org.springframework.beans.factory.annotation.Qualifier("sbtetJavaHttpClient") HttpClient sbtetJavaHttpClient) {
        return RestClient.builder().requestFactory(sbtetRequestFactory(sbtetJavaHttpClient));
    }

    @Bean("aiRestClientBuilder")
    public RestClient.Builder aiRestClientBuilder(HttpClient sharedJavaHttpClient) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(sharedJavaHttpClient);
        factory.setReadTimeout(Duration.ofSeconds(12));
        return RestClient.builder().requestFactory(factory);
    }
}
