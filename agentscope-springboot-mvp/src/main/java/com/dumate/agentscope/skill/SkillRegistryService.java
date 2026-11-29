package com.dumate.agentscope.skill;

import com.dumate.agentscope.config.AgentProperties;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.SkillBox;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 动态 Skill 注册与加载中心：
 * 1. 启动时自动扫描 classpath:skills/<name>/SKILL.md 和本地 external-skills-dir
 * 2. 支持运行时通过 API 热注册新的 Markdown Skill
 * 3. 将所有已加载 Skill 注入 AgentScope 的 SkillBox（渐进式披露）
 */
@Service
public class SkillRegistryService {

    private static final Logger log = LoggerFactory.getLogger(SkillRegistryService.class);
    private static final Pattern FRONTMATTER_PATTERN =
            Pattern.compile("^---\\s*\\R(.*?)\\R---\\s*\\R?(.*)$", Pattern.DOTALL);

    private final AgentProperties properties;
    private final Map<String, SkillDefinition> skills = new ConcurrentHashMap<>();

    public SkillRegistryService(AgentProperties properties) {
        this.properties = properties;
    }

    @PostConstruct
    public void init() {
        loadClasspathSkills();
        loadExternalSkills();
        log.info("Loaded {} skills into SkillRegistry: {}", skills.size(), skills.keySet());
    }

    public List<SkillDefinition> listSkills() {
        return new ArrayList<>(skills.values());
    }

    public SkillDefinition registerSkill(String name, String description, String content) {
        String normalizedName = name.trim().toLowerCase().replaceAll("[^a-z0-9_-]", "-");
        SkillDefinition def = new SkillDefinition(
                normalizedName,
                description.trim(),
                content.trim(),
                "dynamic"
        );
        skills.put(normalizedName, def);
        persistToExternalDir(def);
        log.info("Dynamically registered skill: {}", normalizedName);
        return def;
    }

    /**
     * 将当前所有 Skill 注册到 AgentScope 的 SkillBox
     */
    public void populateSkillBox(SkillBox skillBox) {
        for (SkillDefinition def : skills.values()) {
            AgentSkill agentSkill = AgentSkill.builder()
                    .name(def.name())
                    .description(def.description())
                    .skillContent(def.content())
                    .build();
            skillBox.registerSkill(agentSkill);
        }
    }

    private void loadClasspathSkills() {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        try {
            Resource[] resources = resolver.getResources("classpath*:skills/*/SKILL.md");
            for (Resource resource : resources) {
                String raw = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                SkillDefinition def = parseSkillMarkdown(raw, "classpath");
                skills.put(def.name(), def);
            }
        } catch (IOException e) {
            log.warn("Failed to scan classpath skills: {}", e.getMessage());
        }
    }

    private void loadExternalSkills() {
        Path dir = Path.of(properties.getExternalSkillsDir());
        if (!Files.exists(dir) || !Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir, 2)) {
            paths.filter(p -> p.getFileName().toString().equalsIgnoreCase("SKILL.md"))
                    .forEach(p -> {
                        try {
                            String raw = Files.readString(p, StandardCharsets.UTF_8);
                            SkillDefinition def = parseSkillMarkdown(raw, "filesystem");
                            skills.put(def.name(), def);
                        } catch (IOException e) {
                            log.warn("Failed to read external skill {}: {}", p, e.getMessage());
                        }
                    });
        } catch (IOException e) {
            log.warn("Failed to scan external skills dir {}: {}", dir, e.getMessage());
        }
    }

    private void persistToExternalDir(SkillDefinition def) {
        try {
            Path skillDir = Path.of(properties.getExternalSkillsDir(), def.name());
            Files.createDirectories(skillDir);
            String markdown = """
                    ---
                    name: %s
                    description: %s
                    ---
                    %s
                    """.formatted(def.name(), def.description(), def.content());
            Files.writeString(skillDir.resolve("SKILL.md"), markdown, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("Could not persist dynamic skill {} to disk: {}", def.name(), e.getMessage());
        }
    }

    private SkillDefinition parseSkillMarkdown(String raw, String source) {
        Matcher matcher = FRONTMATTER_PATTERN.matcher(raw.trim());
        String name = "unnamed-skill";
        String description = "No description provided";
        String body = raw.trim();

        if (matcher.matches()) {
            String frontmatter = matcher.group(1);
            body = matcher.group(2).trim();
            for (String line : frontmatter.split("\\R")) {
                int idx = line.indexOf(':');
                if (idx > 0) {
                    String key = line.substring(0, idx).trim();
                    String val = line.substring(idx + 1).trim();
                    if ("name".equalsIgnoreCase(key)) {
                        name = val;
                    } else if ("description".equalsIgnoreCase(key)) {
                        description = val;
                    }
                }
            }
        }
        return new SkillDefinition(name, description, body, source);
    }
}
