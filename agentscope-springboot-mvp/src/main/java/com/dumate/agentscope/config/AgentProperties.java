package com.dumate.agentscope.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
@ConfigurationProperties(prefix = "agentscope.mvp")
public class AgentProperties {

    private String provider = "openai";
    private String apiKey = "";
    private String baseUrl = "https://api.openai.com/v1";
    private String modelName = "gpt-4o-mini";
    private int maxIters = 8;
    private List<String> sensitiveTools = new ArrayList<>(List.of("submit_refund", "send_notification"));
    private String externalSkillsDir = "./custom-skills";

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getModelName() {
        return modelName;
    }

    public void setModelName(String modelName) {
        this.modelName = modelName;
    }

    public int getMaxIters() {
        return maxIters;
    }

    public void setMaxIters(int maxIters) {
        this.maxIters = maxIters;
    }

    public List<String> getSensitiveTools() {
        return sensitiveTools;
    }

    public void setSensitiveTools(List<String> sensitiveTools) {
        this.sensitiveTools = sensitiveTools;
    }

    public String getExternalSkillsDir() {
        return externalSkillsDir;
    }

    public void setExternalSkillsDir(String externalSkillsDir) {
        this.externalSkillsDir = externalSkillsDir;
    }
}
