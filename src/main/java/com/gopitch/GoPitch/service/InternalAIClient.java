package com.gopitch.GoPitch.service;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;
@Service
public class InternalAIClient {
    private final RestTemplate http; private final String url,key;
    public InternalAIClient(@Value("${fourstars.ai.url:http://127.0.0.1:8000}") String url,@Value("${fourstars.ai.key:}") String key) {
        this.url=url;this.key=key;
        var f=new org.springframework.http.client.SimpleClientHttpRequestFactory();f.setProxy(java.net.Proxy.NO_PROXY);f.setConnectTimeout(2000);f.setReadTimeout(5000);http=new RestTemplate(f);
    }
    @SuppressWarnings("unchecked")
    public Map<String,Object> call(String path,Object body) {
        if(key.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Dịch vụ AI chưa cấu hình");
        HttpHeaders headers=new HttpHeaders();headers.setContentType(MediaType.APPLICATION_JSON);headers.set("X-Internal-Key",key);
        try {return http.postForObject(url+path,new HttpEntity<>(body,headers),Map.class);}
        catch(org.springframework.web.client.RestClientException e) {throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"AI chưa sẵn sàng. Bạn vẫn có thể đặt sân trên trang lịch.");}
    }
}
