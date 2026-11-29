package com.dumate.agentscope.agent;

import com.dumate.agentscope.api.AgentDtos.AgentResponse;
import com.dumate.agentscope.api.AgentDtos.ChatHistoryMessage;
import com.dumate.agentscope.api.AgentDtos.PendingToolCall;
import com.dumate.agentscope.api.AgentDtos.ResumeRequest;
import com.dumate.agentscope.api.AgentDtos.SessionHistoryResponse;
import com.dumate.agentscope.api.AgentDtos.SessionSummary;
import com.dumate.agentscope.config.AgentProperties;
import com.dumate.agentscope.skill.SkillRegistryService;
import com.dumate.agentscope.tool.OrderTools;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.memory.InMemoryMemory;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.DashScopeChatModel;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.OpenAIChatModel;
import io.agentscope.core.skill.SkillBox;
import io.agentscope.core.tool.Toolkit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agent 运行时与会话管理器：
 * - 双轨存储（均在本地内存）：
 *   1) 模型记忆轨：ReActAgent 内部 InMemoryMemory（供 LLM 推理）
 *   2) 前端展示轨：SessionHolder.history（供前端历史回显、会话切换、未完成 HITL 卡片恢复）
 * - 支持 HITL 挂起（NEED_CONFIRM）与携带 confirmToken 幂等恢复（resume）
 */
@Service
public class AgentSessionService {

    private static final Logger log = LoggerFactory.getLogger(AgentSessionService.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss");

    private static final String SYSTEM_PROMPT = """
            你是企业订单与售后智能助手（基于 AgentScope Java）。
            你的工作原则：
            1. 在处理特定业务请求（如退款、订单通知、或其他专项任务）前，优先查看并加载匹配的 Skill（技能规范），严格按照 Skill 中的 SOP 执行。
            2. 需要查询订单或执行操作时，请调用对应的 Tool，不要编造订单数据。
            3. 退款（submit_refund）和发送外部通知（send_notification）属于高危敏感操作，系统会在调用前自动触发人工审批（HITL），请确保传入准确、清晰的参数。
            4. 使用简洁、专业的中文回复用户。
            """;

    private final AgentProperties properties;
    private final SkillRegistryService skillRegistry;
    private final OrderTools orderTools;

    private final Map<String, SessionHolder> sessions = new ConcurrentHashMap<>();

    public AgentSessionService(
            AgentProperties properties,
            SkillRegistryService skillRegistry,
            OrderTools orderTools
    ) {
        this.properties = properties;
        this.skillRegistry = skillRegistry;
        this.orderTools = orderTools;
    }

    public AgentResponse chat(String sessionId, String userText) {
        if (properties.getApiKey() == null || properties.getApiKey().isBlank()) {
            return new AgentResponse(
                    sessionId,
                    "ERROR",
                    "未检测到模型 API Key。请先设置环境变量 OPENAI_API_KEY 或 DASHSCOPE_API_KEY 后重启服务。",
                    null,
                    List.of(),
                    List.of(TraceStep.of("CONFIG_ERROR", "Missing API Key"))
            );
        }

        SessionHolder holder = sessions.computeIfAbsent(sessionId, this::createSession);
        synchronized (holder) {
            if (holder.pendingHitl != null) {
                return new AgentResponse(
                        sessionId,
                        "NEED_CONFIRM",
                        "当前会话存在待人工审批的高危操作，请先在确认卡片中【批准】或【拒绝】后再继续对话。",
                        holder.pendingHitl.confirmToken(),
                        toPendingDtos(holder.pendingHitl.toolCalls()),
                        List.of(TraceStep.of("HITL_WAITING", "存在未处理的审批单 " + holder.pendingHitl.confirmToken()))
                );
            }

            // 记录前端展示轨的用户消息 & 会话标题
            if (holder.history.isEmpty()) {
                holder.title = buildTitle(userText);
            }
            holder.touch();
            holder.history.add(new ChatHistoryMessage(
                    "USER", userText, "COMPLETED", null, null, List.of(), List.of(), nowStr()
            ));

            holder.trace.clear();
            holder.trace.add(TraceStep.of("USER_INPUT", userText));

            try {
                Msg userMsg = Msg.builder()
                        .name("User")
                        .role(MsgRole.USER)
                        .textContent(userText)
                        .build();

                Msg response = holder.agent.call(userMsg).block();
                AgentResponse result = buildResponseFromAgentMsg(sessionId, holder, response);
                appendAssistantHistory(holder, result);
                return result;
            } catch (Exception ex) {
                log.error("Agent chat failed for session {}", sessionId, ex);
                holder.trace.add(TraceStep.of("ERROR", ex.getMessage()));
                AgentResponse err = new AgentResponse(
                        sessionId,
                        "ERROR",
                        "Agent 执行出错：" + ex.getMessage(),
                        null,
                        List.of(),
                        new ArrayList<>(holder.trace)
                );
                appendAssistantHistory(holder, err);
                return err;
            }
        }
    }

    public AgentResponse resume(ResumeRequest req) {
        SessionHolder holder = sessions.get(req.sessionId());
        if (holder == null) {
            return new AgentResponse(req.sessionId(), "ERROR", "会话不存在或已过期，请重新发起对话。", null, List.of(), List.of());
        }

        synchronized (holder) {
            PendingHitl pending = holder.pendingHitl;
            if (pending == null || !pending.confirmToken().equals(req.confirmToken())) {
                return new AgentResponse(
                        req.sessionId(),
                        "ERROR",
                        "审批令牌无效或已被处理（幂等保护已拦截重复提交）。",
                        null,
                        List.of(),
                        List.of(TraceStep.of("HITL_IDEMPOTENT", "重复或无效的 confirmToken: " + req.confirmToken()))
                );
            }

            // 一次性消费 confirmToken，并回写历史记录里对应 HITL 卡片的最终审批态
            holder.pendingHitl = null;
            holder.touch();
            markHitlDecisionInHistory(holder, req.confirmToken(), req.approved() ? "APPROVED" : "REJECTED");
            holder.trace.clear();

            try {
                List<ContentBlock> resultBlocks = new ArrayList<>();
                for (ToolUseBlock toolUse : pending.toolCalls()) {
                    String toolName = toolUse.getName();
                    Map<String, Object> finalArgs = resolveFinalArgs(toolUse, req.modifiedArgs());

                    String output;
                    if (req.approved()) {
                        holder.trace.add(TraceStep.of("HITL_APPROVED", "人工已批准 " + toolName + " | 最终参数: " + finalArgs));
                        output = orderTools.executeSensitiveTool(toolName, finalArgs);
                        holder.trace.add(TraceStep.of("TOOL_DONE", toolName + " 执行结果: " + output));
                    } else {
                        String reason = (req.comment() == null || req.comment().isBlank()) ? "管理员拒绝了该敏感操作" : req.comment();
                        holder.trace.add(TraceStep.of("HITL_REJECTED", "人工已拒绝 " + toolName + " | 原因: " + reason));
                        output = "操作已被人工审批拒绝，未执行。拒绝原因：" + reason;
                    }

                    resultBlocks.add(ToolResultBlock.of(
                            toolUse.getId(),
                            toolName,
                            TextBlock.builder().text(output).build()
                    ));
                }

                Msg toolResultMsg = Msg.builder()
                        .role(MsgRole.TOOL)
                        .content(resultBlocks)
                        .build();

                // 恢复 ReActAgent 继续推理并输出最终回复
                Msg nextResponse = holder.agent.call(toolResultMsg).block();
                AgentResponse result = buildResponseFromAgentMsg(req.sessionId(), holder, nextResponse);
                appendAssistantHistory(holder, result);
                return result;
            } catch (Exception ex) {
                log.error("Agent resume failed for session {}", req.sessionId(), ex);
                holder.trace.add(TraceStep.of("ERROR", ex.getMessage()));
                AgentResponse err = new AgentResponse(
                        req.sessionId(),
                        "ERROR",
                        "恢复执行出错：" + ex.getMessage(),
                        null,
                        List.of(),
                        new ArrayList<>(holder.trace)
                );
                appendAssistantHistory(holder, err);
                return err;
            }
        }
    }

    public List<SessionSummary> listSessions() {
        List<SessionHolder> holders = new ArrayList<>(sessions.values());
        holders.sort(Comparator.comparingLong((SessionHolder h) -> h.updatedAtEpoch).reversed());
        List<SessionSummary> result = new ArrayList<>();
        for (SessionHolder h : holders) {
            synchronized (h) {
                result.add(new SessionSummary(
                        h.sessionId,
                        h.title,
                        h.updatedAt,
                        h.pendingHitl != null,
                        h.history.size()
                ));
            }
        }
        return result;
    }

    public SessionHistoryResponse getSessionHistory(String sessionId) {
        SessionHolder holder = sessions.get(sessionId);
        if (holder == null) {
            return new SessionHistoryResponse(sessionId, "新会话", List.of());
        }
        synchronized (holder) {
            return new SessionHistoryResponse(
                    holder.sessionId,
                    holder.title,
                    new ArrayList<>(holder.history)
            );
        }
    }

    public void resetSession(String sessionId) {
        sessions.remove(sessionId);
    }

    /**
     * 当动态新增 Skill 后，可调用此方法刷新已有会话或让新会话自动生效
     */
    public void invalidateAllSessions() {
        sessions.clear();
    }

    private void appendAssistantHistory(SessionHolder holder, AgentResponse res) {
        String hitlDecision = "NEED_CONFIRM".equals(res.status()) ? "PENDING" : null;
        holder.history.add(new ChatHistoryMessage(
                "ASSISTANT",
                res.reply(),
                res.status(),
                res.confirmToken(),
                hitlDecision,
                res.pendingTools() == null ? List.of() : res.pendingTools(),
                res.trace() == null ? List.of() : res.trace(),
                nowStr()
        ));
        holder.touch();
    }

    private void markHitlDecisionInHistory(SessionHolder holder, String confirmToken, String decision) {
        for (int i = holder.history.size() - 1; i >= 0; i--) {
            ChatHistoryMessage m = holder.history.get(i);
            if (confirmToken.equals(m.confirmToken())) {
                holder.history.set(i, new ChatHistoryMessage(
                        m.role(),
                        m.content(),
                        m.status(),
                        m.confirmToken(),
                        decision,
                        m.pendingTools(),
                        m.trace(),
                        m.createdAt()
                ));
                break;
            }
        }
    }

    private AgentResponse buildResponseFromAgentMsg(String sessionId, SessionHolder holder, Msg response) {
        if (response == null) {
            return new AgentResponse(sessionId, "COMPLETED", "（无返回内容）", null, List.of(), new ArrayList<>(holder.trace));
        }

        List<ToolUseBlock> pendingToolCalls = response.getContentBlocks(ToolUseBlock.class);
        if (pendingToolCalls != null && !pendingToolCalls.isEmpty()) {
            String confirmToken = "HITL-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
            holder.pendingHitl = new PendingHitl(confirmToken, pendingToolCalls);

            String text = response.getTextContent();
            String prompt = (text != null && !text.isBlank())
                    ? text
                    : "检测到敏感操作请求，需要您进行人工审批确认后才能继续执行：";

            return new AgentResponse(
                    sessionId,
                    "NEED_CONFIRM",
                    prompt,
                    confirmToken,
                    toPendingDtos(pendingToolCalls),
                    new ArrayList<>(holder.trace)
            );
        }

        holder.trace.add(TraceStep.of("COMPLETED", "已生成最终回复"));
        String reply = response.getTextContent();
        return new AgentResponse(
                sessionId,
                "COMPLETED",
                reply == null ? "" : reply,
                null,
                List.of(),
                new ArrayList<>(holder.trace)
        );
    }

    private SessionHolder createSession(String sessionId) {
        List<TraceStep> trace = Collections.synchronizedList(new ArrayList<>());

        // 1. 装配 Toolkit 与业务工具
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(orderTools);

        // 2. 装配 SkillBox（从 SkillRegistry 加载所有 Markdown Skills）
        SkillBox skillBox = new SkillBox(toolkit);
        skillRegistry.populateSkillBox(skillBox);

        // 3. 装配 HITL 审批拦截 Hook
        Set<String> sensitiveSet = new HashSet<>(properties.getSensitiveTools());
        HitlConfirmationHook hitlHook = new HitlConfirmationHook(sensitiveSet, trace);

        // 4. 构建 ReActAgent
        ReActAgent agent = ReActAgent.builder()
                .name("OrderSupportAgent")
                .sysPrompt(SYSTEM_PROMPT)
                .model(buildModel())
                .memory(new InMemoryMemory())
                .toolkit(toolkit)
                .skillBox(skillBox)
                .hook(hitlHook)
                .maxIters(properties.getMaxIters())
                .build();

        log.info("Created new AgentScope session: {} (provider={}, model={})",
                sessionId, properties.getProvider(), properties.getModelName());
        return new SessionHolder(sessionId, agent, trace);
    }

    private Model buildModel() {
        if ("dashscope".equalsIgnoreCase(properties.getProvider())) {
            return DashScopeChatModel.builder()
                    .apiKey(properties.getApiKey())
                    .modelName(properties.getModelName())
                    .build();
        }
        OpenAIChatModel.Builder builder = OpenAIChatModel.builder()
                .apiKey(properties.getApiKey())
                .modelName(properties.getModelName())
                .stream(false);
        if (properties.getBaseUrl() != null && !properties.getBaseUrl().isBlank()) {
            builder.baseUrl(properties.getBaseUrl());
        }
        return builder.build();
    }

    private List<PendingToolCall> toPendingDtos(List<ToolUseBlock> blocks) {
        List<PendingToolCall> list = new ArrayList<>();
        for (ToolUseBlock b : blocks) {
            Map<String, Object> args = b.getInput() == null ? Map.of() : new LinkedHashMap<>(b.getInput());
            list.add(new PendingToolCall(b.getId(), b.getName(), args));
        }
        return list;
    }

    private Map<String, Object> resolveFinalArgs(ToolUseBlock toolUse, Map<String, Map<String, Object>> modifiedArgs) {
        if (modifiedArgs != null && modifiedArgs.containsKey(toolUse.getId())) {
            return modifiedArgs.get(toolUse.getId());
        }
        return toolUse.getInput() == null ? Map.of() : toolUse.getInput();
    }

    private String buildTitle(String text) {
        String trimmed = text == null ? "新会话" : text.trim().replaceAll("\\s+", " ");
        return trimmed.length() > 22 ? trimmed.substring(0, 22) + "..." : trimmed;
    }

    private static String nowStr() {
        return LocalDateTime.now().format(TIME_FMT);
    }

    private record PendingHitl(String confirmToken, List<ToolUseBlock> toolCalls) {
    }

    private static final class SessionHolder {
        final String sessionId;
        final ReActAgent agent;
        final List<TraceStep> trace;
        final List<ChatHistoryMessage> history = new ArrayList<>();
        String title = "新会话";
        long updatedAtEpoch = System.currentTimeMillis();
        String updatedAt = nowStr();
        PendingHitl pendingHitl;

        SessionHolder(String sessionId, ReActAgent agent, List<TraceStep> trace) {
            this.sessionId = sessionId;
            this.agent = agent;
            this.trace = trace;
        }

        void touch() {
            this.updatedAtEpoch = System.currentTimeMillis();
            this.updatedAt = nowStr();
        }
    }
}
