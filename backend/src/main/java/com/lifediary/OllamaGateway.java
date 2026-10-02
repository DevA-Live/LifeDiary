package com.lifediary;
import com.fasterxml.jackson.databind.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

@Component
public class OllamaGateway implements AiGateway {
    private final ObjectMapper mapper;
    private final URI endpoint;
    private final String model;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    public OllamaGateway(ObjectMapper mapper, @Value("${diary.ai.url:http://127.0.0.1:11434}") String url,
                         @Value("${diary.ai.model:gemma4:e4b}") String model) {
        this.mapper=mapper; this.model=model; this.endpoint=URI.create(url+"/api/chat");
        // This version guarantees no paid/cloud fallback. A future provider must be explicitly implemented.
        if (!List.of("127.0.0.1","localhost","[::1]").contains(endpoint.getHost()) || model.contains("cloud"))
            throw new IllegalArgumentException("Only a local AI endpoint/model is allowed");
    }
    @Override public String complete(List<Turn> messages, Format format) {
        try {
            var body=new LinkedHashMap<String,Object>();
            body.put("model",model); body.put("messages",messages); body.put("stream",false);
            body.put("think",false); body.put("keep_alive","2m");
            body.put("options",Map.of("temperature",0,"num_ctx",8192,"num_predict",1400));
            body.put("format",mapper.readTree(switch(format) {case TALK -> AiSchemas.TALK; case CHAT -> AiSchemas.CHAT; case DIARY -> AiSchemas.DIARY;}));
            var request=HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(150))
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build();
            var response=http.send(request,HttpResponse.BodyHandlers.ofString());
            if (response.statusCode()!=200) throw new IllegalStateException();
            var result=mapper.readTree(response.body()).path("message").path("content").asText().strip();
            if (result.isBlank() || result.length()>16000) throw new IllegalStateException();
            return result;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"AI 요청이 중단되었습니다.");
        } catch (Exception e) { throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"로컬 AI에 연결하지 못했습니다. PC의 AI 실행 상태를 확인하세요. 메모는 AI 없이 저장할 수 있습니다."); }
    }
}
