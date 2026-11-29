package com.dumate.agentscope.agent;

import io.agentscope.core.hook.Hook;
import io.agentscope.core.hook.HookEvent;
import io.agentscope.core.hook.PostActingEvent;
import io.agentscope.core.hook.PostReasoningEvent;
import io.agentscope.core.hook.PreActingEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolUseBlock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Set;

/**
 * 基于 AgentScope Hook 机制的 HITL 拦截器：
 * - PostReasoningEvent：检测模型输出的 ToolUseBlock，若命中敏感工具列表，立即调用 e.stopAgent() 挂起执行
 * - PreActingEvent / PostActingEvent：记录 Skill 加载与普通工具调用轨迹，供前端可视化展示
 */
public class HitlConfirmationHook implements Hook {

    private static final Logger log = LoggerFactory.getLogger(HitlConfirmationHook.class);

    private final Set<String> sensitiveTools;
    private final List<TraceStep> traceRecorder;

    public HitlConfirmationHook(Set<String> sensitiveTools, List<TraceStep> traceRecorder) {
        this.sensitiveTools = sensitiveTools;
        this.traceRecorder = traceRecorder;
    }

    @Override
    public <T extends HookEvent> Mono<T> onEvent(T event) {
        if (event instanceof PostReasoningEvent e) {
            Msg reasoningMsg = e.getReasoningMessage();
            if (reasoningMsg != null) {
                List<ToolUseBlock> toolCalls = reasoningMsg.getContentBlocks(ToolUseBlock.class);
                if (!toolCalls.isEmpty()) {
                    boolean hasSensitive = toolCalls.stream()
                            .anyMatch(t -> sensitiveTools.contains(t.getName()));
                    if (hasSensitive) {
                        String names = toolCalls.stream().map(ToolUseBlock::getName).toList().toString();
                        log.info("[HITL] Intercepted sensitive tool call(s): {}, pausing agent.", names);
                        traceRecorder.add(TraceStep.of("HITL_PAUSE", "命中高危工具 " + names + "，已挂起等待人工审批"));
                        e.stopAgent();
                    }
                }
            }
        } else if (event instanceof PreActingEvent pre) {
            ToolUseBlock toolUse = pre.getToolUse();
            if (toolUse != null) {
                String name = toolUse.getName();
                String stage = name.toLowerCase().contains("skill") ? "SKILL_LOAD" : "TOOL_CALL";
                traceRecorder.add(TraceStep.of(stage, "调用 " + name + " | 参数: " + toolUse.getInput()));
            }
        } else if (event instanceof PostActingEvent post) {
            ToolUseBlock toolUse = post.getToolUse();
            if (toolUse != null) {
                String name = toolUse.getName();
                String stage = name.toLowerCase().contains("skill") ? "SKILL_DONE" : "TOOL_DONE";
                traceRecorder.add(TraceStep.of(stage, "完成 " + name));
            }
        }
        return Mono.just(event);
    }
}
