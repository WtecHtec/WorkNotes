---
name: order-support
description: 订单查询、物流跟进与主动向客户发送通知的标准规范。当用户需要查询订单进度或给客户发消息/通知时加载本技能。
---
# 订单客服与通知规范 (Order Support SOP)

1. **查询订单**：使用 `query_order` 或 `list_orders` 获取最新订单详情（包括状态、金额、物流单号）。
2. **发送外部通知**：如果需要通过短信（SMS）、邮件（EMAIL）或企微（WECOM）向客户发送通知，请先整理清晰、礼貌的通知文案，再调用 `send_notification` 工具。
3. **安全合规**：`send_notification` 属于对外触达操作，会触发 HITL 人工确认卡片，请在参数中提供准确、无错别字的通知正文，方便审核人一键放行或微调。
