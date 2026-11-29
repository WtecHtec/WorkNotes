package com.dumate.agentscope.tool;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 业务工具集：演示 AgentScope @Tool / @ToolParam 注解接入。
 * - query_order / list_orders：只读工具（ALLOW，直接放行）
 * - submit_refund / send_notification：敏感写操作（受 HITL Hook 拦截，需人工审批）
 */
@Component
public class OrderTools {

    public record OrderRecord(
            String orderId,
            String customerName,
            String product,
            double amount,
            String status,
            String trackingNo
    ) {
    }

    public record ToolMeta(
            String name,
            String description,
            String policy
    ) {
    }

    private final Map<String, OrderRecord> orders = new ConcurrentHashMap<>();

    public OrderTools() {
        orders.put("ORD-1001", new OrderRecord("ORD-1001", "张三", "无线降噪耳机 Pro", 899.00, "DELIVERED", "SF1029384756"));
        orders.put("ORD-1002", new OrderRecord("ORD-1002", "李四", "机械键盘 75%", 459.00, "SHIPPED", "JD9988776655"));
        orders.put("ORD-1003", new OrderRecord("ORD-1003", "王五", "4K 显示器支架", 199.00, "REFUNDED", "YT1122334455"));
    }

    @Tool(name = "list_orders", description = "列出当前系统中的所有示例订单摘要信息（只读）")
    public String listOrders() {
        StringBuilder sb = new StringBuilder("当前订单列表：\n");
        for (OrderRecord o : orders.values()) {
            sb.append(String.format("- %s | 客户:%s | 商品:%s | 金额:¥%.2f | 状态:%s | 物流:%s%n",
                    o.orderId(), o.customerName(), o.product(), o.amount(), o.status(), o.trackingNo()));
        }
        return sb.toString();
    }

    @Tool(name = "query_order", description = "根据订单号查询订单详细信息，包括客户名、商品、实付金额、状态和物流单号（只读）")
    public String queryOrder(
            @ToolParam(name = "orderId", description = "订单号，例如 ORD-1001") String orderId
    ) {
        if (orderId == null || orderId.isBlank()) {
            return "错误：orderId 不能为空。";
        }
        OrderRecord o = orders.get(orderId.trim().toUpperCase());
        if (o == null) {
            return "未找到订单 " + orderId + "，请调用 list_orders 查看可用订单。";
        }
        return String.format(
                "订单详情：orderId=%s, 客户=%s, 商品=%s, 实付金额=¥%.2f, 状态=%s, 物流单号=%s",
                o.orderId(), o.customerName(), o.product(), o.amount(), o.status(), o.trackingNo()
        );
    }

    @Tool(name = "submit_refund", description = "提交订单退款申请（高危资金写操作，需人工审批 HITL）")
    public String submitRefund(
            @ToolParam(name = "orderId", description = "需要退款的订单号，例如 ORD-1001") String orderId,
            @ToolParam(name = "amount", description = "退款金额（人民币元），不得超过订单实付金额") double amount,
            @ToolParam(name = "reason", description = "退款原因说明") String reason
    ) {
        String key = orderId == null ? "" : orderId.trim().toUpperCase();
        OrderRecord o = orders.get(key);
        if (o == null) {
            return "退款失败：订单 " + orderId + " 不存在。";
        }
        if ("REFUNDED".equalsIgnoreCase(o.status())) {
            return "退款失败：订单 " + key + " 已退款，不能重复提交。";
        }
        if (amount <= 0 || amount > o.amount()) {
            return String.format("退款失败：退款金额 ¥%.2f 无效（订单实付金额为 ¥%.2f）。", amount, o.amount());
        }
        // 更新内存订单状态
        orders.put(key, new OrderRecord(o.orderId(), o.customerName(), o.product(), o.amount(), "REFUNDED", o.trackingNo()));
        String refundNo = "RF-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        return String.format(
                "退款已成功执行！退款单号=%s, 订单号=%s, 退款金额=¥%.2f, 原因=%s, 处理时间=%s",
                refundNo, key, amount, reason,
                LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        );
    }

    @Tool(name = "send_notification", description = "向客户发送外部通知消息（如 SMS / EMAIL / WECOM，需人工审批 HITL）")
    public String sendNotification(
            @ToolParam(name = "orderId", description = "关联的订单号，例如 ORD-1002") String orderId,
            @ToolParam(name = "channel", description = "发送渠道：SMS / EMAIL / WECOM") String channel,
            @ToolParam(name = "message", description = "发送给客户的通知正文内容") String message
    ) {
        String msgId = "MSG-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        return String.format(
                "客户通知已发送成功！消息ID=%s, 订单号=%s, 渠道=%s, 正文=%s",
                msgId, orderId, channel, message
        );
    }

    /**
     * HITL 人工批准后，携带最终参数（可能经审核人微调）执行对应敏感工具。
     */
    public String executeSensitiveTool(String toolName, Map<String, Object> args) {
        Map<String, Object> safeArgs = args == null ? Map.of() : args;
        return switch (toolName) {
            case "submit_refund" -> {
                String orderId = String.valueOf(safeArgs.getOrDefault("orderId", ""));
                double amount = parseDouble(safeArgs.get("amount"));
                String reason = String.valueOf(safeArgs.getOrDefault("reason", "客户申请退款"));
                yield submitRefund(orderId, amount, reason);
            }
            case "send_notification" -> {
                String orderId = String.valueOf(safeArgs.getOrDefault("orderId", ""));
                String channel = String.valueOf(safeArgs.getOrDefault("channel", "SMS"));
                String message = String.valueOf(safeArgs.getOrDefault("message", ""));
                yield sendNotification(orderId, channel, message);
            }
            default -> "未识别的敏感工具: " + toolName;
        };
    }

    public List<ToolMeta> listToolMetas(List<String> sensitiveTools) {
        Map<String, String> all = new LinkedHashMap<>();
        all.put("list_orders", "列出当前示例订单");
        all.put("query_order", "查询单个订单详情");
        all.put("submit_refund", "提交订单退款申请");
        all.put("send_notification", "向客户发送外部通知");

        List<ToolMeta> result = new ArrayList<>();
        all.forEach((name, desc) -> {
            String policy = sensitiveTools.contains(name) ? "ASK_USER (HITL)" : "ALLOW";
            result.add(new ToolMeta(name, desc, policy));
        });
        return result;
    }

    private double parseDouble(Object val) {
        if (val instanceof Number n) {
            return n.doubleValue();
        }
        if (val != null) {
            try {
                return Double.parseDouble(val.toString().trim());
            } catch (NumberFormatException ignored) {
                return 0.0;
            }
        }
        return 0.0;
    }
}
