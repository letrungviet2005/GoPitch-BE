package com.gopitch.GoPitch.service;

import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class InternalAIClient {
    private final RestTemplate http;
    private final String url;
    private final String key;

    public InternalAIClient(
            @Value("${fourstars.ai.url:http://127.0.0.1:8000}") String url,
            @Value("${fourstars.ai.key:}") String key) {
        this.url = url;
        this.key = key;
        var f = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        f.setProxy(java.net.Proxy.NO_PROXY);
        f.setConnectTimeout(3000);
        f.setReadTimeout(45000);
        this.http = new RestTemplate(f);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> call(String path, Object body) {
        return call(path, body, null);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> call(String path, Object body, String userAuthorization) {
        if (key.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Dịch vụ AI chưa cấu hình");
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Internal-Key", key);
        if (userAuthorization != null && !userAuthorization.isBlank()) {
            headers.set("X-User-Authorization", userAuthorization);
        }
        try {
            return http.postForObject(url + path, new HttpEntity<>(body, headers), Map.class);
        } catch (RestClientException e) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AI chưa sẵn sàng. Bạn vẫn có thể đặt sân trên trang lịch.");
        }
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> get(String path) {
        if (key.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Dịch vụ AI chưa cấu hình");
        }
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Internal-Key", key);
        try {
            return http.exchange(url + path, HttpMethod.GET, new HttpEntity<>(headers), Map.class).getBody();
        } catch (RestClientException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Không thể kết nối AI Service.");
        }
    }
}
