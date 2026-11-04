package com.gopitch.GoPitch.controller.client;
import com.gopitch.GoPitch.service.*;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController @RequestMapping("/api/v1/ai")
public class AIController {
    private final ChatService chat;private final InternalAIClient ai;
    public AIController(ChatService c,InternalAIClient a){chat=c;ai=a;}
    @PostMapping("/chat") public Map<String,Object> chat(@RequestBody ChatService.Request r){return chat.chat(r);}
    @PostMapping("/predict") public Map<String,Object> predict(@RequestBody Map<String,Object> r){return ai.call("/predict",r);}
}
