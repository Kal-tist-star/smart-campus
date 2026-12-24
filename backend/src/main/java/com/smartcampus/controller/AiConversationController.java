package com.smartcampus.controller;

import com.smartcampus.common.Result;
import com.smartcampus.dto.ConversationView;
import com.smartcampus.dto.MessageView;
import com.smartcampus.entity.AiConversation;
import com.smartcampus.service.AiConversationService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/ai/conversations")
public class AiConversationController {

    private final AiConversationService conversationService;

    public AiConversationController(AiConversationService conversationService) {
        this.conversationService = conversationService;
    }

    @GetMapping
    public Result<List<ConversationView>> list(Authentication authentication) {
        return Result.ok(conversationService.list(authentication.getName()));
    }

    @PostMapping
    public Result<ConversationView> create(@RequestBody(required = false) Map<String, String> body,
                                           Authentication authentication) {
        String title = body == null ? "新对话" : body.get("title");
        AiConversation c = conversationService.create(authentication.getName(), title);
        ConversationView v = new ConversationView();
        v.setId(c.getId());
        v.setTitle(c.getTitle());
        v.setLastMessageAt(c.getLastMessageAt());
        v.setCreateTime(c.getCreateTime());
        return Result.ok(v);
    }

    @GetMapping("/{id}/messages")
    public Result<List<MessageView>> messages(@PathVariable Long id, Authentication authentication) {
        return Result.ok(conversationService.messages(id, authentication.getName()));
    }

    @PatchMapping("/{id}")
    public Result<Void> rename(@PathVariable Long id, @RequestBody Map<String, String> body,
                               Authentication authentication) {
        conversationService.rename(id, authentication.getName(), body.get("title"));
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id, Authentication authentication) {
        conversationService.delete(id, authentication.getName());
        return Result.ok();
    }
}
