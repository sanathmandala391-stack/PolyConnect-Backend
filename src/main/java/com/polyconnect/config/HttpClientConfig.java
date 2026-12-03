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
 * to prevent external SBTET or Gemini API stalls from exhausting Tomcat/Hikari threads.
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

    @Bean
    public RestTemplate restTemplate(HttpClient sharedJavaHttpClient) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(sharedJavaHttpClient);
        factory.setReadTimeout(Duration.ofSeconds(15));
        return new RestTemplate(factory);
    }

    @Bean
    public RestClient.Builder pooledRestClientBuilder(HttpClient sharedJavaHttpClient) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(sharedJavaHttpClient);
        factory.setReadTimeout(Duration.ofSeconds(15));
        return RestClient.builder().requestFactory(factory);
    }

    @Bean("aiRestClientBuilder")
    public RestClient.Builder aiRestClientBuilder(HttpClient sharedJavaHttpClient) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(sharedJavaHttpClient);
        factory.setReadTimeout(Duration.ofSeconds(12));
        return RestClient.builder().requestFactory(factory);
    }
}
