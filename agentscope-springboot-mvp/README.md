# AgentScope Java + Spring Boot MVP (Skill + Tool + HITL)

基于 **Spring Boot 3 + Maven + AgentScope Java (`1.0.12`)** 构建的最小可行原型（MVP），附带零依赖单页 HTML 前端，完整演示三大核心能力：

1. **可加载 Skill (`SkillBox`)**：启动时自动扫描 `classpath:skills/*/SKILL.md` 及本地 `./custom-skills`，并支持在页面中**动态热注册新 Skill**（渐进式披露）。
2. **业务工具调用 (`Toolkit` + `@Tool`)**：内置订单查询（只读放行 `ALLOW`）与退款/发通知（高危写操作 `ASK_USER`）。
3. **HITL 人工审批 (`Hook` + `PostReasoningEvent.stopAgent()`)**：命中敏感工具时自动挂起执行，前端渲染**可修改参数的审批卡片**，用户点击【批准执行】或【拒绝】后携带 `confirmToken` 幂等恢复 Agent 执行。

---

## 目录结构

```text
agentscope-springboot-mvp/
├── pom.xml
└── src/main/
    ├── java/com/dumate/agentscope/
    │   ├── AgentScopeMvpApplication.java     # Spring Boot 启动类
    │   ├── config/AgentProperties.java       # 模型 & HITL 敏感工具配置
    │   ├── skill/
    │   │   ├── SkillDefinition.java          # Skill 元数据模型
    │   │   └── SkillRegistryService.java     # 扫描 SKILL.md + 动态热加载 + 注入 SkillBox
    │   ├── tool/
    │   │   └── OrderTools.java               # @Tool / @ToolParam 业务工具集
    │   ├── agent/
    │   │   ├── TraceStep.java                # 执行轨迹记录
    │   │   ├── HitlConfirmationHook.java     # Hook 拦截 PostReasoningEvent 挂起高危工具
    │   │   └── AgentSessionService.java      # ReActAgent 装配、挂起与恢复闭环
    │   └── api/
    │       ├── AgentDtos.java                # REST 请求/响应 DTO
    │       └── AgentController.java          # /api/chat, /api/hitl/resume, /api/skills, /api/tools
    └── resources/
        ├── application.yml
        ├── skills/
        │   ├── refund-policy/SKILL.md        # 示例 Skill：退款处理 SOP
        │   └── order-support/SKILL.md        # 示例 Skill：订单查询与通知 SOP
        └── static/index.html                 # 交互式 HTML 工作台前端
```

---

## 快速启动

### 1. 环境要求
- JDK 17+
- Maven 3.8+

### 2. 配置大模型环境变量

**方式 A：使用 OpenAI 兼容接口（推荐，支持 OpenAI / DeepSeek / 硅基流动 / 通义千问兼容模式等）**
```bash
export AGENT_PROVIDER=openai
export OPENAI_API_KEY=your-api-key
export OPENAI_BASE_URL=https://api.openai.com/v1   # 或 DeepSeek / 百炼兼容端点
export AGENT_MODEL=gpt-4o-mini                     # 或 deepseek-chat / qwen-plus
```

**方式 B：使用阿里云百炼 DashScope 原生接口**
```bash
export AGENT_PROVIDER=dashscope
export DASHSCOPE_API_KEY=sk-xxxx
export AGENT_MODEL=qwen-plus
```

### 3. 启动服务
```bash
cd agentscope-springboot-mvp
mvn spring-boot:run
```

启动后打开浏览器访问：**http://localhost:8080**

---

## 演示路径建议

1. **测试只读 Tool**：点击左侧“列出所有订单”，Agent 直接调用 `list_orders` 并返回结果。
2. **测试 Skill + HITL 批准（含参数微调）**：输入 `订单 ORD-1001 收到后发现耳机破损，请帮我申请全额退款`。
   - Agent 先加载 `refund-policy` Skill -> 调用 `query_order` 核对金额 -> 准备调用 `submit_refund` 时被 `HitlConfirmationHook` 拦截挂起。
   - 前端弹出 **HITL 审批卡片**，你可以直接点击【批准执行】，或把 `amount` 从 `899` 改为 `500` 后再批准。
3. **测试 HITL 拒绝**：发送通知请求后点击【拒绝】并填写原因，Agent 会收到拒绝反馈并礼貌回复用户。
4. **测试动态新增 Skill**：点击左侧 `+ 新增 Skill`，填写 Markdown SOP，保存后即刻生效。
