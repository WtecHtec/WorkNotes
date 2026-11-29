package com.dumate.agentscope.api;

import com.dumate.agentscope.agent.TraceStep;
import jakarta.validation.constraints.NotBlank;

import java.util.List;
import java.util.Map;

public final class AgentDtos {

    private AgentDtos() {
    }

    public record ChatRequest(
            @NotBlank(message = "sessionId 不能为空") String sessionId,
            @NotBlank(message = "message 不能为空") String message
    ) {
    }

    public record ResumeRequest(
            @NotBlank(message = "sessionId 不能为空") String sessionId,
            @NotBlank(message = "confirmToken 不能为空") String confirmToken,
            boolean approved,
            Map<String, Map<String, Object>> modifiedArgs,
            String comment
    ) {
    }

    public record PendingToolCall(
            String toolUseId,
            String toolName,
            Map<String, Object> arguments
    ) {
    }

    public record AgentResponse(
            String sessionId,
            String status, // COMPLETED | NEED_CONFIRM | ERROR
            String reply,
            String confirmToken,
            List<PendingToolCall> pendingTools,
            List<TraceStep> trace
    ) {
    }

    public record RegisterSkillRequest(
            @NotBlank(message = "name 不能为空") String name,
            @NotBlank(message = "description 不能为空") String description,
            @NotBlank(message = "content 不能为空") String content
    ) {
    }

    public record ResetSessionRequest(
            @NotBlank(message = "sessionId 不能为空") String sessionId
    ) {
    }

    public record SessionSummary(
            String sessionId,
            String title,
            String updatedAt,
            boolean hasPendingHitl,
            int messageCount
    ) {
    }

    public record ChatHistoryMessage(
            String role, // USER | ASSISTANT
            String content,
            String status,
            String confirmToken,
            String hitlDecision, // PENDING | APPROVED | REJECTED | null
            List<PendingToolCall> pendingTools,
            List<TraceStep> trace,
            String createdAt
    ) {
    }

    public record SessionHistoryResponse(
            String sessionId,
            String title,
            List<ChatHistoryMessage> messages
    ) {
    }
}
