package com.dumate.agentscope.api;

import com.dumate.agentscope.agent.AgentSessionService;
import com.dumate.agentscope.api.AgentDtos.AgentResponse;
import com.dumate.agentscope.api.AgentDtos.ChatRequest;
import com.dumate.agentscope.api.AgentDtos.RegisterSkillRequest;
import com.dumate.agentscope.api.AgentDtos.ResetSessionRequest;
import com.dumate.agentscope.api.AgentDtos.ResumeRequest;
import com.dumate.agentscope.api.AgentDtos.SessionHistoryResponse;
import com.dumate.agentscope.api.AgentDtos.SessionSummary;
import com.dumate.agentscope.config.AgentProperties;
import com.dumate.agentscope.skill.SkillDefinition;
import com.dumate.agentscope.skill.SkillRegistryService;
import com.dumate.agentscope.tool.OrderTools;
import com.dumate.agentscope.tool.OrderTools.ToolMeta;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class AgentController {

    private final AgentSessionService sessionService;
    private final SkillRegistryService skillRegistry;
    private final OrderTools orderTools;
    private final AgentProperties properties;

    public AgentController(
            AgentSessionService sessionService,
            SkillRegistryService skillRegistry,
            OrderTools orderTools,
            AgentProperties properties
    ) {
        this.sessionService = sessionService;
        this.skillRegistry = skillRegistry;
        this.orderTools = orderTools;
        this.properties = properties;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        boolean configured = properties.getApiKey() != null && !properties.getApiKey().isBlank();
        return Map.of(
                "status", "UP",
                "provider", properties.getProvider(),
                "model", properties.getModelName(),
                "apiKeyConfigured", configured
        );
    }

    @PostMapping("/chat")
    public AgentResponse chat(@Valid @RequestBody ChatRequest req) {
        return sessionService.chat(req.sessionId(), req.message());
    }

    @PostMapping("/hitl/resume")
    public AgentResponse resume(@Valid @RequestBody ResumeRequest req) {
        return sessionService.resume(req);
    }

    @PostMapping("/sessions/reset")
    public Map<String, String> resetSession(@Valid @RequestBody ResetSessionRequest req) {
        sessionService.resetSession(req.sessionId());
        return Map.of("status", "RESET", "sessionId", req.sessionId());
    }

    @GetMapping("/sessions")
    public List<SessionSummary> listSessions() {
        return sessionService.listSessions();
    }

    @GetMapping("/sessions/{sessionId}/history")
    public SessionHistoryResponse getSessionHistory(@PathVariable String sessionId) {
        return sessionService.getSessionHistory(sessionId);
    }

    @GetMapping("/skills")
    public List<SkillDefinition> listSkills() {
        return skillRegistry.listSkills();
    }

    @PostMapping("/skills")
    public SkillDefinition registerSkill(@Valid @RequestBody RegisterSkillRequest req) {
        SkillDefinition created = skillRegistry.registerSkill(req.name(), req.description(), req.content());
        // 清理旧会话缓存，让后续对话立即挂载新 Skill
        sessionService.invalidateAllSessions();
        return created;
    }

    @GetMapping("/tools")
    public List<ToolMeta> listTools() {
        return orderTools.listToolMetas(properties.getSensitiveTools());
    }
}
