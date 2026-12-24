package com.smartcampus.ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具定义(OpenAI 兼容 function schema,由 Ollama/DeepSeek 共用)
 *
 * <p>每个工具都带 {@link RevocabilityLevel}：注册表在 {@code AiToolService#getTools()}，
 * 执行入口按该级别做准入拦截（L3 直接拒绝）与快照审计（L1/L2）。
 */
public class ToolDef {

    private final String name;
    private final String description;
    private final List<Param> params;

    /** 可撤销性级别，必须显式声明 */
    private final RevocabilityLevel revocability;

    public ToolDef(String name, String description, RevocabilityLevel revocability,
                   List<Param> params) {
        this.name = name;
        this.description = description;
        this.revocability = java.util.Objects.requireNonNull(revocability, "必须登记工具级别");
        this.params = params == null ? List.of() : params;
    }

    public RevocabilityLevel getRevocability() {
        return revocability;
    }

    /** 参数定义 */
    public static class Param {
        private final String name;
        private final String type;
        private final String description;
        private final boolean required;

        public Param(String name, String type, String description, boolean required) {
            this.name = name;
            this.type = type;
            this.description = description;
            this.required = required;
        }
    }

    /** 生成 OpenAI 工具格式: {"type":"function","function":{...}} */
    public Map<String, Object> toOpenAiTool() {
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", name);
        function.put("description", description);

        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        for (Param p : params) {
            Map<String, Object> prop = new LinkedHashMap<>();
            prop.put("type", p.type);
            prop.put("description", p.description);
            properties.put(p.name, prop);
            if (p.required) {
                required.add(p.name);
            }
        }
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        if (!required.isEmpty()) {
            parameters.put("required", required);
        }
        function.put("parameters", parameters);

        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("type", "function");
        tool.put("function", function);
        return tool;
    }

    public String getName() {
        return name;
    }
}
